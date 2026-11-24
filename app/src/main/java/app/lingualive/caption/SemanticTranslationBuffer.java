package app.lingualive.caption;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Builds sentence-sized NMT inputs from confirmed streaming-ASR fragments. */
final class SemanticTranslationBuffer {
    // Keep normal film/dialogue clauses in one request. Long monologues still split
    // at punctuation or whitespace so the translation model context stays bounded.
    // Keep stable requests below the device's single-thread translation knee.
    // A 72-character request caused multi-second queueing in the on-device run.
    static final int MAXIMUM_CHUNK_CHARACTERS = 100;
    static final int MAXIMUM_DRAFT_CHARACTERS = 64;
    static final int MINIMUM_DRAIN_CODE_POINTS = 14;
    static final int MINIMUM_DRAIN_WORDS = 5;
    private static final int MINIMUM_SPLIT_CHARACTERS = 60;

    private String pending = "";

    List<String> offerStable(String value, boolean endpoint) {
        return offerStable(value, endpoint, MAXIMUM_CHUNK_CHARACTERS);
    }

    List<String> offerStable(String value, boolean endpoint, int maximumCharacters) {
        int limit = Math.max(1, maximumCharacters);
        append(value);
        if (pending.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> ready = new ArrayList<>();
        drainCompleteSentences(ready);
        while (pending.length() >= limit) {
            int end = preferredSplit(pending, limit);
            ready.add(pending.substring(0, end).trim());
            pending = pending.substring(end).trim();
            drainCompleteSentences(ready);
        }
        if (endpoint && !pending.isEmpty()) {
            ready.add(pending);
            pending = "";
        }
        return ready;
    }

    String composeDraft(String value) {
        return composeDraft(value, MAXIMUM_DRAFT_CHARACTERS);
    }

    String composeDraft(String value, int maximumCharacters) {
        String combined = join(pending, normalize(value));
        int limit = Math.max(1, maximumCharacters);
        if (combined.length() <= limit) {
            return combined;
        }
        int end = safeEnd(combined, limit);
        return combined.substring(0, end).trim();
    }

    void clear() {
        pending = "";
    }

    String pendingText() {
        return pending;
    }

    boolean canDrainPending() {
        if (pending.isEmpty()) {
            return false;
        }
        boolean hasWhitespace = false;
        for (int index = 0; index < pending.length();) {
            int codePoint = pending.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint)) {
                hasWhitespace = true;
                break;
            }
        }
        return hasWhitespace
                ? UnicodeText.wordCount(pending) >= MINIMUM_DRAIN_WORDS
                : UnicodeText.codePointCount(pending) >= MINIMUM_DRAIN_CODE_POINTS;
    }

    String drainPending() {
        String result = pending;
        pending = "";
        return result;
    }

    private void append(String value) {
        String text = normalize(value);
        if (!text.isEmpty()) {
            pending = join(pending, text);
        }
    }

    private void drainCompleteSentences(List<String> ready) {
        int end;
        while ((end = firstSentenceBoundary(pending)) > 0) {
            ready.add(pending.substring(0, end).trim());
            pending = pending.substring(end).trim();
        }
    }

    private static int firstSentenceBoundary(String value) {
        for (int index = 0; index < value.length(); index++) {
            char item = value.charAt(index);
            if (UnicodeText.isTerminal(item)) {
                return index + 1;
            }
        }
        return -1;
    }

    private static int preferredSplit(String value, int maximum) {
        int safeMaximum = safeEnd(value, maximum);
        for (int index = safeMaximum - 1; index >= MINIMUM_SPLIT_CHARACTERS; index--) {
            char item = value.charAt(index);
            if (UnicodeText.isSoftBoundary(item)) {
                return index + 1;
            }
        }
        return safeMaximum;
    }

    private static int safeEnd(String value, int maximum) {
        int end = Math.min(value.length(), maximum);
        return UnicodeText.safeEnd(value, maximum);
    }

    private static String join(String left, String right) {
        if (left.isEmpty()) {
            return right;
        }
        if (right.isEmpty()) {
            return left;
        }
        char before = left.charAt(left.length() - 1);
        char after = right.charAt(0);
        return left + (UnicodeText.shouldJoinWithSpace(left, right) ? " " : "") + right;
    }

    private static String normalize(String value) {
        return UnicodeText.normalize(value);
    }
}
