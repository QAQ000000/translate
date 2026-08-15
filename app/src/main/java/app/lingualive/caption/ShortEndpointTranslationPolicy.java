package app.lingualive.caption;

/** Defers short or clearly incomplete Japanese endpoints for following context. */
final class ShortEndpointTranslationPolicy {
    static final int MAXIMUM_CODE_POINTS = 3;
    static final long HOLD_MS = 450L;
    static final long CONTINUATION_HOLD_MS = 1_200L;

    private ShortEndpointTranslationPolicy() {
    }

    static boolean shouldHold(String sentence, String language, EndpointReason reason) {
        String text = UnicodeText.normalize(sentence);
        if (text.isEmpty() || reason == null || !reason.isSemanticBoundary()
                || !UnicodeText.normalizeLanguage(language).startsWith("ja")) {
            return false;
        }
        String content = contentWithoutEnding(text);
        int count = UnicodeText.codePointCount(content);
        return count > 0 && (count <= MAXIMUM_CODE_POINTS
                || hasIncompleteVerbEnding(content));
    }

    static String deferredFragment(String stableDelta, String completeSentence,
                                   String language) {
        String fragment = UnicodeText.normalize(stableDelta);
        if (UnicodeText.normalizeLanguage(language).startsWith("ja")
                && hasIncompleteVerbEnding(contentWithoutEnding(completeSentence))) {
            return contentWithoutEnding(fragment);
        }
        if (fragment.isEmpty() && !UnicodeText.normalize(completeSentence).isEmpty()) {
            return "、";
        }
        int end = fragment.length();
        while (end > 0) {
            int codePoint = fragment.codePointBefore(end);
            if (!UnicodeText.isSoftBoundary(codePoint)) {
                break;
            }
            end -= Character.charCount(codePoint);
        }
        String content = fragment.substring(0, end).trim();
        return content.isEmpty() ? "" : content + "、";
    }

    static long holdDurationMs(String sentence, String language) {
        if (!UnicodeText.normalizeLanguage(language).startsWith("ja")) {
            return HOLD_MS;
        }
        String content = contentWithoutEnding(sentence);
        return content.equals("し") || content.equals("が") || content.equals("けど")
                || content.equals("から") || content.equals("ので") || content.equals("のに")
                || hasIncompleteVerbEnding(content)
                ? CONTINUATION_HOLD_MS : HOLD_MS;
    }

    private static boolean hasIncompleteVerbEnding(String content) {
        // These endings are not valid sentence finals and commonly precede た/て/ます.
        return content.endsWith("まし") || content.endsWith("でし")
                || content.endsWith("てい");
    }

    private static String contentWithoutEnding(String value) {
        String text = UnicodeText.normalize(value);
        int end = text.length();
        while (end > 0) {
            int codePoint = text.codePointBefore(end);
            if (!UnicodeText.isSoftBoundary(codePoint)) {
                break;
            }
            end -= Character.charCount(codePoint);
        }
        return text.substring(0, end).trim();
    }
}
