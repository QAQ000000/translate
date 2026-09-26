package app.lingualive.caption;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

/** Keeps a bounded recent backlog of confirmed clauses and coalesces replaceable drafts. */
final class TranslationRequestQueue {
    private static final int MAXIMUM_REQUEST_CHARACTERS = 20;
    private static final int MAXIMUM_STABLE_REQUESTS = 24;
    private static final int MAXIMUM_PENDING_CHARACTERS = 2400;
    private static final int MAXIMUM_ACCEPTED_KEYS = 512;
    static final long MAXIMUM_QUEUE_AGE_MS = 2_000L;

    static final class DroppedStableSummary {
        final int count;
        final String firstText;
        final String lastText;

        DroppedStableSummary(int count, String firstText, String lastText) {
            this.count = count;
            this.firstText = firstText;
            this.lastText = lastText;
        }
    }

    static final class Request {
        final String text;
        final boolean stable;
        final boolean endpoint;
        final long queuedAtMs;
        final String key;
        final int attemptCount;
        private final boolean mergeBarrier;

        Request(String text, boolean stable, long queuedAtMs) {
            this(text, stable, true, queuedAtMs, "", 0, false);
        }

        Request(String text, boolean stable, long queuedAtMs, String key) {
            this(text, stable, true, queuedAtMs, key, 0, false);
        }

        Request(String text, boolean stable, boolean endpoint, long queuedAtMs, String key) {
            this(text, stable, endpoint, queuedAtMs, key, 0, endpoint);
        }

        Request(String text, boolean stable, boolean endpoint, long queuedAtMs, String key,
                int attemptCount) {
            this(text, stable, endpoint, queuedAtMs, key, attemptCount, endpoint);
        }

        private Request(String text, boolean stable, boolean endpoint, long queuedAtMs, String key,
                        int attemptCount, boolean mergeBarrier) {
            this.text = text;
            this.stable = stable;
            this.endpoint = endpoint;
            this.queuedAtMs = queuedAtMs;
            this.key = key == null ? "" : key;
            this.attemptCount = Math.max(0, attemptCount);
            this.mergeBarrier = mergeBarrier;
        }
    }

    private final ArrayDeque<Request> stableRequests = new ArrayDeque<>();
    private Request latestDraft;
    private boolean overloaded;
    private int droppedStableRequests;
    private String firstDroppedStableText = "";
    private String lastDroppedStableText = "";
    private final Set<String> acceptedKeys = new LinkedHashSet<>();
    private long anonymousEventSequence;

    void offerStable(String value, long nowMs) {
        offerStableInternal(value, nowMs, MAXIMUM_REQUEST_CHARACTERS, "", true, false);
    }

    void offerStable(String value, long nowMs, int maximumCharacters, String key) {
        offerStableKey(value, nowMs, maximumCharacters, key, true, false);
    }

    void offerStable(String value, long nowMs, int maximumCharacters, String key,
                     boolean endpoint) {
        offerStableKey(value, nowMs, maximumCharacters, key, endpoint, endpoint);
    }

    private void offerStableKey(String value, long nowMs, int maximumCharacters, String key,
                                boolean endpoint, boolean mergeBarrier) {
        String eventKey = key == null ? "" : key;
        if (!eventKey.isEmpty() && acceptedKeys.contains(eventKey)) {
            return;
        }
        ArrayDeque<Request> previousRequests = eventKey.isEmpty()
                ? null : new ArrayDeque<>(stableRequests);
        Request previousDraft = eventKey.isEmpty() ? null : latestDraft;
        boolean accepted = offerStableInternal(value, nowMs, maximumCharacters, eventKey,
                endpoint, mergeBarrier);
        if (!eventKey.isEmpty()) {
            if (accepted) {
                rememberAcceptedKey(eventKey);
            } else if (previousRequests != null) {
                stableRequests.clear();
                stableRequests.addAll(previousRequests);
                latestDraft = previousDraft;
            }
        }
    }

    void offerStable(String value, long nowMs, int maximumCharacters) {
        offerStableInternal(value, nowMs, maximumCharacters, "", true, false);
    }

    private boolean offerStableInternal(String value, long nowMs, int maximumCharacters,
                                        String key, boolean endpoint, boolean mergeBarrier) {
        String text = normalize(value);
        if (text.isEmpty()) {
            return false;
        }
        int limit = Math.max(1, maximumCharacters);
        String eventIdentity = key == null || key.isEmpty()
                ? "anonymous:" + (++anonymousEventSequence) : key;
        boolean accepted = true;
        latestDraft = null;
        int start = 0;
        int chunkOrdinal = 0;
        while (start < text.length()) {
            int end = stableChunkEnd(text, start, limit);
            boolean chunkEndpoint = endpoint && end >= text.length();
            String requestKey = eventIdentity + "#" + chunkOrdinal++;
            accepted &= offerStableChunk(text.substring(start, end).trim(), nowMs, limit,
                    requestKey, chunkEndpoint, mergeBarrier && chunkEndpoint);
            start = end;
            while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
        }
        return accepted;
    }

    private boolean offerStableChunk(String text, long nowMs, int maximumCharacters, String key,
                                     boolean endpoint, boolean mergeBarrier) {
        if (text.isEmpty()) {
            return true;
        }
        Request last = stableRequests.peekLast();
        if (last != null && last.attemptCount == 0 && !last.mergeBarrier) {
            String combined = last.text + separator(last.text, text) + text;
            if (combined.length() <= maximumCharacters) {
                makeCharacterRoomFor(combined.length() - last.text.length());
                stableRequests.removeLast();
                stableRequests.offerLast(new Request(combined, true,
                        last.endpoint || endpoint, last.queuedAtMs,
                        last.key.isEmpty() ? key : last.key + "," + key,
                        Math.max(last.attemptCount, 0), last.mergeBarrier || mergeBarrier));
                return true;
            }
        }
        if (stableRequests.size() >= MAXIMUM_STABLE_REQUESTS
                || pendingCharacters() + text.length() > MAXIMUM_PENDING_CHARACTERS) {
            overloaded = true;
        }
        makeRoomFor(text.length());
        stableRequests.offerLast(new Request(text, true, endpoint, nowMs, key, 0, mergeBarrier));
        return true;
    }

    void offerDraft(String value, long nowMs) {
        offerDraft(value, nowMs, MAXIMUM_REQUEST_CHARACTERS);
    }

    void offerDraft(String value, long nowMs, int maximumCharacters, String key) {
        if (key != null && !key.isEmpty()) {
            if (acceptedKeys.contains(key)) {
                return;
            }
            rememberAcceptedKey(key);
        }
        offerDraft(value, nowMs, maximumCharacters);
    }

    void offerDraft(String value, long nowMs, int maximumCharacters) {
        String text = normalize(value);
        int limit = Math.max(1, maximumCharacters);
        if (text.length() > limit) {
            text = UnicodeText.safeSuffix(text, limit).trim();
        }
        latestDraft = text.isEmpty() ? null : new Request(text, false, nowMs);
    }

    Request poll() {
        Request stable = stableRequests.pollFirst();
        if (stable != null) {
            return stable;
        }
        if (latestDraft == null) {
            return null;
        }
        Request draft = latestDraft;
        latestDraft = null;
        return draft;
    }

    Request poll(long nowMs) {
        if (latestDraft != null && nowMs - latestDraft.queuedAtMs > MAXIMUM_QUEUE_AGE_MS) {
            latestDraft = null;
            overloaded = true;
        }
        return poll();
    }

    void requeueFirst(Request request) {
        if (request == null || !request.stable || request.text.trim().isEmpty()) {
            return;
        }
        Request first = stableRequests.peekFirst();
        if (first != null && sameIdentity(first, request)) {
            return;
        }
        makeRoomFor(request.text.length());
        stableRequests.offerFirst(new Request(request.text, true, request.endpoint,
                request.queuedAtMs, request.key, request.attemptCount + 1,
                request.mergeBarrier));
    }

    void clearDraft() {
        latestDraft = null;
    }

    boolean hasStable() {
        return !stableRequests.isEmpty();
    }

    boolean hasPending() {
        return hasStable() || latestDraft != null;
    }

    boolean isOverloaded() {
        return overloaded;
    }

    boolean consumeOverload() {
        boolean result = overloaded;
        overloaded = false;
        return result;
    }

    DroppedStableSummary consumeDroppedStableSummary() {
        DroppedStableSummary result = new DroppedStableSummary(droppedStableRequests,
                firstDroppedStableText, lastDroppedStableText);
        droppedStableRequests = 0;
        firstDroppedStableText = "";
        lastDroppedStableText = "";
        return result;
    }

    void clear() {
        stableRequests.clear();
        latestDraft = null;
        overloaded = false;
        droppedStableRequests = 0;
        firstDroppedStableText = "";
        lastDroppedStableText = "";
        acceptedKeys.clear();
    }

    private void makeRoomFor(int additionalCharacters) {
        int required = Math.max(0, additionalCharacters);
        while (!stableRequests.isEmpty()
                && (stableRequests.size() >= MAXIMUM_STABLE_REQUESTS
                || pendingCharacters() + required > MAXIMUM_PENDING_CHARACTERS)) {
            recordDroppedStable(stableRequests.pollFirst());
        }
    }

    private void makeCharacterRoomFor(int additionalCharacters) {
        int required = Math.max(0, additionalCharacters);
        while (stableRequests.size() > 1
                && pendingCharacters() + required > MAXIMUM_PENDING_CHARACTERS) {
            recordDroppedStable(stableRequests.pollFirst());
        }
    }

    private void recordDroppedStable(Request dropped) {
        if (dropped == null) {
            return;
        }
        if (droppedStableRequests == 0) {
            firstDroppedStableText = dropped.text;
        }
        lastDroppedStableText = dropped.text;
        droppedStableRequests++;
        overloaded = true;
    }

    private void rememberAcceptedKey(String key) {
        if (key == null || key.isEmpty() || !acceptedKeys.add(key)) {
            return;
        }
        while (acceptedKeys.size() > MAXIMUM_ACCEPTED_KEYS) {
            Iterator<String> iterator = acceptedKeys.iterator();
            if (!iterator.hasNext()) {
                return;
            }
            iterator.next();
            iterator.remove();
        }
    }

    private int pendingCharacters() {
        int total = 0;
        for (Request request : stableRequests) {
            total += request.text.length();
        }
        return total;
    }

    private static boolean sameIdentity(Request first, Request second) {
        if (!first.key.isEmpty() || !second.key.isEmpty()) {
            return first.key.equals(second.key);
        }
        return first.text.equals(second.text)
                && first.queuedAtMs == second.queuedAtMs;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private static String separator(String previous, String current) {
        char left = previous.charAt(previous.length() - 1);
        char right = current.charAt(0);
        return UnicodeText.shouldJoinWithSpace(previous, current) ? " " : "";
    }

    private static int stableChunkEnd(String text, int start, int maximumCharacters) {
        int maximum = Math.min(text.length(), start + maximumCharacters);
        if (maximum >= text.length()) {
            return text.length();
        }
        int minimum = Math.min(maximum, start + maximumCharacters / 2);
        for (int index = maximum - 1; index >= minimum; index--) {
            if (isBoundary(text.charAt(index))) {
                return index + 1;
            }
        }
        return Math.max(start + 1, UnicodeText.safeEnd(text, maximum));
    }

    private static boolean isBoundary(char value) {
        return UnicodeText.isSoftBoundary(value);
    }
}
