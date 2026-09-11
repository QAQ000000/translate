package app.lingualive.caption;

import java.util.Locale;

/** Small Unicode helpers shared by the translation buffering path. */
final class UnicodeText {
    private UnicodeText() {
    }

    static int codePointCount(String value) {
        return value == null ? 0 : value.codePointCount(0, value.length());
    }

    static int safeEnd(String value, int maximum) {
        int end = Math.min(value.length(), Math.max(1, maximum));
        if (end < value.length() && Character.isLowSurrogate(value.charAt(end))) {
            end--;
        }
        return Math.max(1, end);
    }

    /**
     * Returns the leading part of {@code value} that fits in {@code maximumCodeUnits} UTF-16
     * units without splitting a surrogate pair. A pair that does not fit completely is dropped,
     * so the result can be one code unit shorter than the requested maximum.
     */
    static String safePrefix(String value, int maximumCodeUnits) {
        if (value == null || value.isEmpty() || maximumCodeUnits <= 0) {
            return "";
        }
        if (value.length() <= maximumCodeUnits) {
            return value;
        }
        int end = maximumCodeUnits;
        if (Character.isLowSurrogate(value.charAt(end))) {
            end--;
        }
        return end <= 0 ? "" : value.substring(0, end);
    }

    /**
     * Returns the trailing part of {@code value} that fits in {@code maximumCodeUnits} UTF-16
     * units without starting on an orphaned low surrogate. A pair that does not fit completely
     * is dropped, so the result can be one code unit shorter than the requested maximum.
     */
    static String safeSuffix(String value, int maximumCodeUnits) {
        if (value == null || value.isEmpty() || maximumCodeUnits <= 0) {
            return "";
        }
        if (value.length() <= maximumCodeUnits) {
            return value;
        }
        int start = value.length() - maximumCodeUnits;
        if (Character.isLowSurrogate(value.charAt(start))) {
            start++;
        }
        return start >= value.length() ? "" : value.substring(start);
    }

    static int wordCount(String value) {
        int words = 0;
        boolean inWord = false;
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint)) {
                inWord = false;
                continue;
            }
            boolean word = isWordCodePoint(codePoint);
            if (word && !inWord) {
                words++;
            }
            inWord = word;
        }
        return words;
    }

    static boolean isWordCodePoint(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetterOrDigit(codePoint)
                || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    static boolean hasWordContent(String value) {
        if (value == null) {
            return false;
        }
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isLetterOrDigit(codePoint)) {
                return true;
            }
        }
        return false;
    }

    static boolean isCjkCodePoint(int codePoint) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(codePoint);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_C
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_D
                || block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.HANGUL_SYLLABLES
                || block == Character.UnicodeBlock.HANGUL_JAMO
                || block == Character.UnicodeBlock.HANGUL_COMPATIBILITY_JAMO;
    }

    static boolean isTerminal(int codePoint) {
        return codePoint == '.' || codePoint == '!' || codePoint == '?'
                || codePoint == '\u3002' || codePoint == '\uff01' || codePoint == '\uff1f'
                || codePoint == '\u061f' || codePoint == '\u0964' || codePoint == '\u0965'
                || codePoint == '\u2026';
    }

    static boolean isSoftBoundary(int codePoint) {
        return Character.isWhitespace(codePoint) || codePoint == ',' || codePoint == ';'
                || codePoint == ':' || codePoint == '.' || codePoint == '!' || codePoint == '?'
                || codePoint == '\u3001' || codePoint == '\uff0c' || codePoint == '\uff1b'
                || codePoint == '\uff1a' || isTerminal(codePoint);
    }

    static boolean shouldJoinWithSpace(String left, String right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) {
            return false;
        }
        int before = left.codePointBefore(left.length());
        int after = right.codePointAt(0);
        return isWordCodePoint(before) && isWordCodePoint(after)
                && !isCjkCodePoint(before) && !isCjkCodePoint(after);
    }

    static String normalize(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder(value.length());
        boolean pendingSpace = false;
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint)) {
                pendingSpace = result.length() > 0;
                continue;
            }
            if (pendingSpace) {
                result.append(' ');
                pendingSpace = false;
            }
            result.appendCodePoint(codePoint);
        }
        return result.toString().trim();
    }

    static String normalizeLanguage(String value) {
        return value == null ? "" : value.trim().replace('_', '-').toLowerCase(Locale.ROOT);
    }
}
