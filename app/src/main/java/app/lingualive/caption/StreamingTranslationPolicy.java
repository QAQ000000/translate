package app.lingualive.caption;

/** Selects partial transcripts that contain enough information for a replaceable draft. */
final class StreamingTranslationPolicy {
    private static final int MINIMUM_DRAFT_CHARACTERS = 8;
    private static final int MINIMUM_DRAFT_WORDS = 2;
    private static final int MINIMUM_CJK_CHARACTERS = 5;
    private static final int MINIMUM_CHANGED_CHARACTERS = 4;
    static final long DRAFT_COOLDOWN_MS = 1_200L;

    private StreamingTranslationPolicy() {
    }

    static boolean shouldTranslateDraft(String value) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            return false;
        }
        int words = 0;
        int cjk = 0;
        boolean inWord = false;
        for (int index = 0; index < text.length();) {
            int item = text.codePointAt(index);
            index += Character.charCount(item);
            if (UnicodeText.isCjkCodePoint(item)) {
                cjk++;
            }
            boolean word = UnicodeText.isWordCodePoint(item);
            if (word && !inWord) {
                words++;
            }
            inWord = word;
        }
        return (UnicodeText.codePointCount(text) >= MINIMUM_DRAFT_CHARACTERS
                && words >= MINIMUM_DRAFT_WORDS)
                || cjk >= MINIMUM_CJK_CHARACTERS;
    }

    static final class DraftGate {
        private String lastSubmittedText = "";
        private long lastSubmittedAt;

        boolean shouldSubmit(String value, long nowMs) {
            String text = value == null ? "" : value.trim();
            if (!shouldTranslateDraft(text)) {
                return false;
            }
            if (lastSubmittedText.isEmpty()) {
                remember(text, nowMs);
                return true;
            }
            if (text.equals(lastSubmittedText)
                    || nowMs - lastSubmittedAt < DRAFT_COOLDOWN_MS) {
                return false;
            }
            int commonPrefix = commonPrefixLength(lastSubmittedText, text);
            String changedTail = text.substring(Math.min(commonPrefix, text.length()));
            if (UnicodeText.codePointCount(changedTail) < MINIMUM_CHANGED_CHARACTERS
                    && !containsBoundary(changedTail)) {
                return false;
            }
            remember(text, nowMs);
            return true;
        }

        void reset() {
            lastSubmittedText = "";
            lastSubmittedAt = 0L;
        }

        private void remember(String text, long nowMs) {
            lastSubmittedText = text;
            lastSubmittedAt = nowMs;
        }
    }

    private static int commonPrefixLength(String first, String second) {
        int length = Math.min(first.length(), second.length());
        int index = 0;
        while (index < length) {
            int firstPoint = first.codePointAt(index);
            int secondPoint = second.codePointAt(index);
            if (firstPoint != secondPoint) {
                break;
            }
            index += Character.charCount(firstPoint);
        }
        return index;
    }

    private static boolean containsBoundary(String value) {
        for (int index = 0; index < value.length();) {
            int item = value.codePointAt(index);
            index += Character.charCount(item);
            if (UnicodeText.isSoftBoundary(item)) {
                return true;
            }
        }
        return false;
    }

}
