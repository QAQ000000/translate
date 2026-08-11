package app.lingualive.caption;

import java.util.Locale;

/** WCAG contrast helpers used by the subtitle color preview. */
final class SubtitleContrast {
    private static final double BODY_TEXT_RATIO = 4.5d;

    private SubtitleContrast() {
    }

    static double ratio(int foreground, int background) {
        double lighter = Math.max(luminance(foreground), luminance(background));
        double darker = Math.min(luminance(foreground), luminance(background));
        return (lighter + 0.05d) / (darker + 0.05d);
    }

    static boolean passesBodyText(int foreground, int background) {
        return ratio(foreground, background) >= BODY_TEXT_RATIO;
    }

    static String formatRatio(double ratio) {
        return String.format(Locale.ROOT, "%.1f:1", ratio);
    }

    private static double luminance(int color) {
        double red = linearChannel((color >> 16) & 0xff);
        double green = linearChannel((color >> 8) & 0xff);
        double blue = linearChannel(color & 0xff);
        return red * 0.2126d + green * 0.7152d + blue * 0.0722d;
    }

    private static double linearChannel(int value) {
        double channel = value / 255d;
        return channel <= 0.04045d
                ? channel / 12.92d
                : Math.pow((channel + 0.055d) / 1.055d, 2.4d);
    }
}
