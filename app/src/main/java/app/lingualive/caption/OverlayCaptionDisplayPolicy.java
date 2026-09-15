package app.lingualive.caption;

/** Text preparation policy for the live caption surface. */
final class OverlayCaptionDisplayPolicy {
    private OverlayCaptionDisplayPolicy() {
    }

    static String recognitionText(String value, int maximumCharacters,
                                  boolean editorVisible) {
        String display = value == null ? ""
                : value.replace('\n', ' ').replace('\r', ' ').trim();
        if (editorVisible || display.length() <= maximumCharacters) {
            return display;
        }
        int safeMaximum = Math.max(2, maximumCharacters);
        return "…" + UnicodeText.safeSuffix(display, safeMaximum - 1);
    }
}
