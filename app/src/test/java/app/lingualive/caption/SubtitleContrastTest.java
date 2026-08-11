package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class SubtitleContrastTest {
    @Test
    public void blackAndWhiteHaveMaximumContrast() {
        assertEquals(21d, SubtitleContrast.ratio(0xff000000, 0xffffffff), 0.01d);
        assertTrue(SubtitleContrast.passesBodyText(0xff000000, 0xffffffff));
    }

    @Test
    public void similarColorsFailBodyTextThreshold() {
        assertFalse(SubtitleContrast.passesBodyText(0xffeeeeee, 0xffffffff));
        assertEquals("1.2:1", SubtitleContrast.formatRatio(
                SubtitleContrast.ratio(0xffeeeeee, 0xffffffff)));
    }
}
