package app.lingualive.caption;

import android.widget.EditText;

/** Small pure formatting helpers shared by the control surface. */
final class UiFormat {

    private UiFormat() {
    }

    static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    static String conciseError(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message.trim();
    }

    static String humanBytes(long bytes) {
        if (bytes < 1024L * 1024L) {
            return Math.max(0L, bytes / 1024L) + " KB";
        }
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024d * 1024d));
    }

    static String colorHex(int color) {
        return String.format(java.util.Locale.ROOT, "#%06X", color & 0x00FFFFFF);
    }

    static String textValue(EditText input) {
        return input == null ? "" : input.getText().toString().trim();
    }

    static int parseColorChannel(EditText input) {
        int value = Integer.parseInt(input.getText().toString().trim());
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException("channel out of range");
        }
        return value;
    }
}
