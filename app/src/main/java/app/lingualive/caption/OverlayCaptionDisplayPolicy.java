package app.lingualive.caption;

/** Text preparation and line allocation for the live caption surface. */
final class OverlayCaptionDisplayPolicy {
    private OverlayCaptionDisplayPolicy() {
    }

    static String recognitionText(String value, StreamingTranslationHistory.Capacity capacity,
                                  boolean editorVisible) {
        String display = value == null ? ""
                : value.replace('\n', ' ').replace('\r', ' ').trim();
        return editorVisible ? display : StreamingTranslationHistory.latestPage(display, capacity);
    }

    static int recognitionLineCapacity(int availableHeight, int lineHeight,
                                       boolean translationVisible) {
        int budget = translationVisible ? Math.round(availableHeight * 0.56f) : availableHeight;
        return Math.max(1, Math.min(translationVisible ? 10 : 12,
                budget / Math.max(1, lineHeight)));
    }

    /** Capacity after a non-empty translation arrives, independent of the old visible text. */
    static int translationLineCapacity(int availableHeight, int recognitionLineHeight,
                                       int translationLineHeight) {
        int sourceHeight = Math.max(1, recognitionLineHeight);
        int targetHeight = Math.max(1, translationLineHeight);
        int sourceLines = recognitionLineCapacity(availableHeight, sourceHeight, true);
        int budget = Math.max(targetHeight, availableHeight - sourceLines * sourceHeight);
        return Math.max(1, Math.min(8, budget / targetHeight));
    }
}
