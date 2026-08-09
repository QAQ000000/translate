package app.lingualive.caption;

import android.graphics.Color;

/** Shared subtitle colors and persisted preference keys for both application processes. */
final class SubtitleColorPalette {
    static final String PREF_INDEX = "color_index";
    static final String PREF_COLOR = "subtitle_color";
    static final String PREF_IS_CUSTOM = "subtitle_color_is_custom";

    static final int[] PRESET_COLORS = {
            Color.WHITE,
            Color.rgb(214, 255, 226),
            Color.rgb(255, 238, 177),
            Color.rgb(193, 229, 255),
            Color.rgb(255, 84, 84),
            Color.rgb(255, 145, 0),
            Color.rgb(255, 214, 10),
            Color.rgb(53, 211, 106),
            Color.rgb(0, 197, 255),
            Color.rgb(54, 117, 255),
            Color.rgb(186, 104, 255),
            Color.rgb(255, 78, 176)
    };

    static final String[] PRESET_NAMES = {
            "白色", "浅绿", "暖黄", "浅蓝", "亮红", "亮橙",
            "亮黄", "亮绿", "亮青", "亮蓝", "亮紫", "玫红"
    };

    private SubtitleColorPalette() {
    }

    static int clampIndex(int index) {
        return Math.max(0, Math.min(PRESET_COLORS.length - 1, index));
    }

    static int colorForIndex(int index) {
        return PRESET_COLORS[clampIndex(index)];
    }

    static String nameForIndex(int index) {
        return PRESET_NAMES[clampIndex(index)];
    }

    static boolean isLight(int color) {
        int brightness = (Color.red(color) * 299 + Color.green(color) * 587
                + Color.blue(color) * 114) / 1000;
        return brightness >= 180;
    }
}
