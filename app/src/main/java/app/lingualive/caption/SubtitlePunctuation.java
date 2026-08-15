package app.lingualive.caption;

import java.util.Locale;

/** Adds a sentence terminator only after ASR has confirmed a speech endpoint. */
final class SubtitlePunctuation {
    private SubtitlePunctuation() {
    }

    static String atEndpoint(String value, String language) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            return "";
        }
        return appendTerminal(text, terminalMark(text, language));
    }

    /** Adds the complete sentence's terminal mark to only the newly committed ASR suffix. */
    static String fragmentAtEndpoint(String fragment, String completeSentence, String language) {
        String sentence = completeSentence == null ? "" : completeSentence.trim();
        if (sentence.isEmpty()) {
            return fragment == null ? "" : fragment.trim();
        }
        String text = fragment == null ? "" : fragment.trim();
        String mark = terminalMark(sentence, language);
        if (text.isEmpty()) {
            return mark;
        }
        return appendTerminal(text, mark);
    }

    private static String appendTerminal(String text, String mark) {
        int suffixStart = text.length();
        while (suffixStart > 0 && isClosingMark(text.charAt(suffixStart - 1))) {
            suffixStart--;
        }
        int contentEnd = suffixStart;
        while (contentEnd > 0 && Character.isWhitespace(text.charAt(contentEnd - 1))) {
            contentEnd--;
        }
        if (contentEnd <= 0 || isTerminalMark(text.charAt(contentEnd - 1))) {
            return text;
        }
        while (contentEnd > 0 && isSoftEnding(text.charAt(contentEnd - 1))) {
            contentEnd--;
        }
        while (contentEnd > 0 && Character.isWhitespace(text.charAt(contentEnd - 1))) {
            contentEnd--;
        }
        if (contentEnd <= 0) {
            return text;
        }
        String sentence = text.substring(0, contentEnd);
        String suffix = text.substring(suffixStart);
        return sentence + mark + suffix;
    }

    private static String terminalMark(String sentence, String language) {
        String existingMark = existingTerminalMark(sentence);
        if (!existingMark.isEmpty()) {
            return existingMark;
        }
        String normalizedLanguage = language == null ? ""
                : language.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (looksLikeQuestion(sentence, normalizedLanguage)) {
            return normalizedLanguage.startsWith("zh") || normalizedLanguage.startsWith("ja")
                    ? "？" : "?";
        }
        return normalizedLanguage.startsWith("zh") || normalizedLanguage.startsWith("ja")
                ? "。" : ".";
    }

    private static String existingTerminalMark(String sentence) {
        int end = sentence == null ? 0 : sentence.length();
        while (end > 0) {
            char value = sentence.charAt(end - 1);
            if (Character.isWhitespace(value) || isClosingMark(value)) {
                end--;
                continue;
            }
            return isTerminalMark(value) ? String.valueOf(value) : "";
        }
        return "";
    }

    private static boolean looksLikeQuestion(String sentence, String language) {
        String text = sentence.trim().toLowerCase(Locale.ROOT);
        if (language.startsWith("ja")) {
            return text.endsWith("か") || text.endsWith("かな")
                    || text.endsWith("でしょうか") || text.endsWith("だろうか")
                    || text.endsWith("んですか") || text.endsWith("のか")
                    || text.endsWith("のかな") || text.endsWith("ないの")
                    || text.endsWith("じゃないの") || text.endsWith("んじゃないの")
                    || text.endsWith("の");
        }
        if (language.startsWith("zh")) {
            return text.endsWith("吗") || text.endsWith("么") || text.endsWith("呢");
        }
        if (language.startsWith("ko")) {
            return text.endsWith("까") || text.endsWith("나요")
                    || text.endsWith("니") || text.endsWith("습니까");
        }
        return text.matches("^(who|what|when|where|why|how|is|are|am|was|were|do|does|did|can|could|would|will|have|has|had)\\b.*");
    }

    private static boolean isTerminalMark(char value) {
        return value == '.' || value == '!' || value == '?'
                || value == '。' || value == '！' || value == '？'
                || value == '…';
    }

    private static boolean isSoftEnding(char value) {
        return value == ',' || value == ';' || value == ':'
                || value == '，' || value == '、' || value == '；' || value == '：';
    }

    private static boolean isClosingMark(char value) {
        return value == ')' || value == ']' || value == '}' || value == '\"'
                || value == '\'' || value == '）' || value == '】' || value == '》'
                || value == '〉' || value == '」' || value == '』' || value == '”'
                || value == '’';
    }
}
