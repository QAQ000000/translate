package app.lingualive.caption;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class SubtitleFontSizeTest {
    @Test
    public void preservesExistingLargeSubtitleSizes() {
        for (int size = 34; size <= 42; size++) {
            assertEquals(size, AppSettings.clampSubtitleFontSize(size));
        }
    }

    @Test
    public void rejectsSizesBelowTheOverlayMinimum() {
        for (int size : new int[]{Integer.MIN_VALUE, 0, 14, 17}) {
            assertEquals(18, AppSettings.clampSubtitleFontSize(size));
        }
        assertEquals(18, AppSettings.MIN_FONT_SIZE_SP);
        assertEquals(18, AppSettings.clampSubtitleFontSize(18));
    }

    @Test
    public void keepsTheSupportedUpperBoundary() {
        assertEquals(42, AppSettings.MAX_FONT_SIZE_SP);
        assertEquals(42, AppSettings.clampSubtitleFontSize(43));
        assertEquals(42, AppSettings.clampSubtitleFontSize(Integer.MAX_VALUE));
    }
}
