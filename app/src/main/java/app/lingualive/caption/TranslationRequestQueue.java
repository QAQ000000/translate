package app.lingualive.caption;

import java.util.ArrayDeque;

/** Keeps confirmed clauses lossless while coalescing replaceable live drafts. */
final class TranslationRequestQueue {
    private static final int MAXIMUM_REQUEST_CHARACTERS = 20;

    static final class Request {
        final String text;
        final boolean stable;
        final long queuedAtMs;

        Request(String text, boolean stable, long queuedAtMs) {
            this.text = text;
            this.stable = stable;
            this.queuedAtMs = queuedAtMs;
        }
    }

    private final ArrayDeque<Request> stableRequests = new ArrayDeque<>();
    private Request latestDraft;

    void offerStable(String value, long nowMs) {
        offerStable(value, nowMs, MAXIMUM_REQUEST_CHARACTERS);
    }

    void offerStable(String value, long nowMs, int maximumCharacters) {
        String text = normalize(value);
        if (text.isEmpty()) {
            return;
        }
        int limit = Math.max(1, maximumCharacters);
        latestDraft = null;
        int start = 0;
        while (start < text.length()) {
            int end = stableChunkEnd(text, start, limit);
            offerStableChunk(text.substring(start, end).trim(), nowMs, limit);
            start = end;
            while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
        }
    }

    private void offerStableChunk(String text, long nowMs, int maximumCharacters) {
        if (text.isEmpty()) {
            return;
        }
        Request last = stableRequests.peekLast();
        if (last != null && text.equals(last.text)) {
            return;
        }
        if (last != null) {
            String combined = last.text + separator(last.text, text) + text;
            if (combined.length() <= maximumCharacters) {
                stableRequests.removeLast();
                stableRequests.offerLast(new Request(combined, true, last.queuedAtMs));
                return;
            }
        }
        stableRequests.offerLast(new Request(text, true, nowMs));
    }

    void offerDraft(String value, long nowMs) {
        offerDraft(value, nowMs, MAXIMUM_REQUEST_CHARACTERS);
    }

    void offerDraft(String value, long nowMs, int maximumCharacters) {
        String text = normalize(value);
        int limit = Math.max(1, maximumCharacters);
        if (text.length() > limit) {
            int start = text.length() - limit;
            if (Character.isLowSurrogate(text.charAt(start))) {
                start++;
            }
            text = text.substring(start).trim();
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

    boolean hasStable() {
        return !stableRequests.isEmpty();
    }

    boolean hasPending() {
        return hasStable() || latestDraft != null;
    }

    void clear() {
        stableRequests.clear();
        latestDraft = null;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private static String separator(String previous, String current) {
        char left = previous.charAt(previous.length() - 1);
        char right = current.charAt(0);
        return left < 128 && right < 128 ? " " : "";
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
        if (maximum < text.length() && Character.isLowSurrogate(text.charAt(maximum))) {
            maximum--;
        }
        return Math.max(start + 1, maximum);
    }

    private static boolean isBoundary(char value) {
        return Character.isWhitespace(value) || value == ',' || value == ';' || value == ':'
                || value == '.' || value == '!' || value == '?'
                || value == '\u3001' || value == '\uff0c' || value == '\u3002'
                || value == '\uff01' || value == '\uff1f'
                || value == '\uff1b' || value == '\uff1a';
    }
}
