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
    static final int MAXIMUM_CHUNK_CHARACTERS = 48;
    static final int MAXIMUM_DRAFT_CHARACTERS = 48;
    private static final int MINIMUM_SPLIT_CHARACTERS = 36;

    private String pending = "";

    List<String> offerStable(String value, boolean endpoint) {
        append(value);
        if (pending.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> ready = new ArrayList<>();
        drainCompleteSentences(ready);
        while (pending.length() >= MAXIMUM_CHUNK_CHARACTERS) {
            int end = preferredSplit(pending, MAXIMUM_CHUNK_CHARACTERS);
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
        String combined = join(pending, normalize(value));
        if (combined.length() <= MAXIMUM_DRAFT_CHARACTERS) {
            return combined;
        }
        int end = safeEnd(combined, MAXIMUM_DRAFT_CHARACTERS);
        return combined.substring(0, end).trim();
    }

    void clear() {
        pending = "";
    }

    String pendingText() {
        return pending;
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
            if (item == '.' || item == '!' || item == '?'
                    || item == '\u3002' || item == '\uff01' || item == '\uff1f') {
                return index + 1;
            }
        }
        return -1;
    }

    private static int preferredSplit(String value, int maximum) {
        int safeMaximum = safeEnd(value, maximum);
        for (int index = safeMaximum - 1; index >= MINIMUM_SPLIT_CHARACTERS; index--) {
            char item = value.charAt(index);
            if (Character.isWhitespace(item) || item == ',' || item == ';' || item == ':'
                    || item == '\u3001' || item == '\uff0c'
                    || item == '\uff1b' || item == '\uff1a') {
                return index + 1;
            }
        }
        return safeMaximum;
    }

    private static int safeEnd(String value, int maximum) {
        int end = Math.min(value.length(), maximum);
        if (end < value.length() && Character.isLowSurrogate(value.charAt(end))) {
            end--;
        }
        return Math.max(1, end);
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
        return left + (before < 128 && after < 128 ? " " : "") + right;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }
}
