package app.lingualive.caption;

/** Accumulates stable ASR deltas and composes them with full live hypotheses. */
final class StableSourceBuffer {
    private String stableText = "";

    void append(String value) {
        String text = normalize(value);
        if (text.isEmpty()) {
            return;
        }
        // The assembler already removes the previously promoted prefix from each
        // stable delta. Equal words at the boundary are separate spoken words.
        stableText = join(stableText, text);
    }

    String composeDraft(String hypothesis) {
        String draft = normalize(hypothesis);
        if (stableText.isEmpty()) {
            return draft;
        }
        if (draft.isEmpty() || stableText.startsWith(draft)) {
            return stableText;
        }
        if (draft.startsWith(stableText)) {
            return draft;
        }
        int overlap = longestOverlap(stableText, draft);
        return overlap > 0 ? stableText + draft.substring(overlap)
                : join(stableText, draft);
    }

    String mutableTail(String hypothesis) {
        String draft = normalize(hypothesis);
        if (stableText.isEmpty()) {
            return draft;
        }
        if (draft.isEmpty() || stableText.startsWith(draft)) {
            return "";
        }
        if (draft.startsWith(stableText)) {
            return draft.substring(stableText.length()).trim();
        }
        int overlap = longestOverlap(stableText, draft);
        return overlap > 0 ? draft.substring(overlap).trim() : draft;
    }

    String finish(String remaining) {
        append(remaining);
        String result = stableText;
        stableText = "";
        return result;
    }

    void clear() {
        stableText = "";
    }

    String stableText() {
        return stableText;
    }

    private static int longestOverlap(String previous, String current) {
        int maximum = Math.min(previous.length(), current.length());
        for (int length = maximum; length >= 2; length--) {
            if (previous.regionMatches(previous.length() - length, current, 0, length)) {
                return length;
            }
        }
        return 0;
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
