package app.lingualive.caption;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class TranslationPageMeasureCacheTest {
    @Test
    public void repeatedCaptionCompositionKeepsTheSamePageAndReusesMeasurements() {
        OverlayWindow.TranslationPageMeasureCache cache =
                new OverlayWindow.TranslationPageMeasureCache();
        AtomicInteger measurements = new AtomicInteger();
        StreamingTranslationHistory.Capacity cached = text ->
                cache.lineCount(text, 300, "font-14", true, () -> {
                    measurements.incrementAndGet();
                    return (text.length() + 11) / 12;
                }) <= 2;
        String previous = "这是一条已经完成的字幕。";
        String draft = "这是正在显示的新字幕，还会继续增长。";
        String expected = StreamingTranslationHistory.compose(
                previous, draft, text -> text.length() <= 24);
        assertEquals(expected, StreamingTranslationHistory.compose(previous, draft, cached));
        int firstPass = measurements.get();
        assertTrue(firstPass > 0);
        for (int repeat = 0; repeat < 100; repeat++) {
            assertEquals(expected, StreamingTranslationHistory.compose(previous, draft, cached));
        }
        assertEquals(firstPass, measurements.get());
    }

    @Test
    public void widthFontAndPaddingChangesRemeasureInsteadOfUsingStaleLineCounts() {
        OverlayWindow.TranslationPageMeasureCache cache =
                new OverlayWindow.TranslationPageMeasureCache();
        AtomicInteger measurements = new AtomicInteger();
        assertEquals(1, cache.lineCount("字幕", 300, "font-14", true, measurements::incrementAndGet));
        assertEquals(1, cache.lineCount("字幕", 300, new String("font-14"), true,
                measurements::incrementAndGet));
        assertEquals(2, cache.lineCount("字幕", 200, "font-14", true, measurements::incrementAndGet));
        assertEquals(3, cache.lineCount("字幕", 200, "font-20", true, measurements::incrementAndGet));
        assertEquals(4, cache.lineCount("字幕", 200, "font-20", false, measurements::incrementAndGet));
    }

    @Test
    public void captionCacheIsBoundedAndRetainsRecentlyUsedMeasurements() {
        OverlayWindow.TranslationPageMeasureCache cache =
                new OverlayWindow.TranslationPageMeasureCache();
        AtomicInteger measurements = new AtomicInteger();
        for (int caption = 0; caption < 32; caption++) {
            cache.lineCount("字幕" + caption, 300, "font-14", true, measurements::incrementAndGet);
        }
        assertEquals(1, cache.lineCount("字幕0", 300, "font-14", true, measurements::incrementAndGet));
        assertEquals(33, cache.lineCount("字幕32", 300, "font-14", true, measurements::incrementAndGet));
        assertEquals(1, cache.lineCount("字幕0", 300, "font-14", true, measurements::incrementAndGet));
        assertEquals(34, cache.lineCount("字幕1", 300, "font-14", true, measurements::incrementAndGet));
    }
}
