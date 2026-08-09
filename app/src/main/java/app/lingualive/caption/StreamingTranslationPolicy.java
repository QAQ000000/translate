package app.lingualive.caption;

/** Selects partial transcripts that contain enough information for a replaceable draft. */
final class StreamingTranslationPolicy {
    private static final int MINIMUM_DRAFT_CHARACTERS = 8;
    private static final int MINIMUM_DRAFT_WORDS = 2;
    private static final int MINIMUM_CJK_CHARACTERS = 8;
    private static final int MINIMUM_CHANGED_CHARACTERS = 4;
    static final long DRAFT_COOLDOWN_MS = 800L;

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
        for (int index = 0; index < text.length(); index++) {
            char item = text.charAt(index);
            if (isCjk(item)) {
                cjk++;
            }
            boolean word = item < 128 && Character.isLetterOrDigit(item);
            if (word && !inWord) {
                words++;
            }
            inWord = word;
        }
        return (text.length() >= MINIMUM_DRAFT_CHARACTERS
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
            if (changedTail.length() < MINIMUM_CHANGED_CHARACTERS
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
        while (index < length && first.charAt(index) == second.charAt(index)) {
            index++;
        }
        return index;
    }

    private static boolean containsBoundary(String value) {
        for (int index = 0; index < value.length(); index++) {
            char item = value.charAt(index);
            if (item == ',' || item == ';' || item == ':' || item == '.'
                    || item == '!' || item == '?' || item == '\u3001'
                    || item == '\uff0c' || item == '\u3002' || item == '\uff01'
                    || item == '\uff1f' || item == '\uff1b' || item == '\uff1a') {
                return true;
            }
        }
        return false;
    }

    private static boolean isCjk(char value) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(value);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.HANGUL_SYLLABLES;
    }
}
