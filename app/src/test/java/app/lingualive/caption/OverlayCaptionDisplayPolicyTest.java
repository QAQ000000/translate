package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class OverlayCaptionDisplayPolicyTest {
    @Test
    public void editorKeepsFullTextForStartEllipsisToShowNewestTail() {
        assertEquals("旧内容以及刚刚识别出的最新内容",
                OverlayCaptionDisplayPolicy.recognitionText(
                        "旧内容以及刚刚识别出的最新内容", value -> {
                            throw new AssertionError("Editor text must keep its full newest tail");
                        }, true));
    }

    @Test
    public void collapsedCaptionStillKeepsNewestSuffixWithinBudget() {
        assertEquals("…出的最新内容",
                OverlayCaptionDisplayPolicy.recognitionText(
                        "旧内容以及刚刚识别出的最新内容", value -> value.length() <= 7, false));
    }

    @Test
    public void normalizesLineBreaksWithoutDroppingNewContent() {
        assertEquals("旧内容 最新内容",
                OverlayCaptionDisplayPolicy.recognitionText(
                        "旧内容\n最新内容", value -> value.length() <= 20, true));
    }

    @Test
    public void narrowCaptionUsesMeasuredCapacityInsteadOfASixteenCharacterMinimum() {
        StreamingTranslationHistory.Capacity oneNarrowLine = value -> value.length() <= 3;
        String display = OverlayCaptionDisplayPolicy.recognitionText(
                "一二三四五六七八九十甲乙丙丁戊己", oneNarrowLine, false);

        assertEquals("…戊己", display);
        assertTrue(oneNarrowLine.fits(display));
    }

    @Test
    public void mixedWidthGlyphsAreClippedByTheMeasurementCallback() {
        StreamingTranslationHistory.Capacity measuredWidth = value -> {
            int width = value.codePoints().map(point -> point == 'i' || point == '…' ? 1 : 3).sum();
            return width <= 6;
        };
        String display = OverlayCaptionDisplayPolicy.recognitionText(
                "iiiiWW尾", measuredWidth, false);

        assertEquals("…尾", display);
        assertTrue(measuredWidth.fits(display));
    }

    @Test
    public void fewerVisibleLinesRemeasureTheOriginalTextAndKeepTheLatestTail() {
        String source = "一二三四五六七八九十甲乙丙丁戊己";
        assertEquals("…乙丙丁戊己", OverlayCaptionDisplayPolicy.recognitionText(
                source, value -> (value.length() + 2) / 3 <= 2, false));
        assertEquals("…戊己", OverlayCaptionDisplayPolicy.recognitionText(
                source, value -> (value.length() + 2) / 3 <= 1, false));
    }

    @Test
    public void shortTextStaysWholeAndEmojiTailStaysIntact() {
        assertEquals("最新内容", OverlayCaptionDisplayPolicy.recognitionText(
                "最新内容", value -> value.length() <= 10, false));
        assertEquals("😀", OverlayCaptionDisplayPolicy.recognitionText(
                "旧内容😀", value -> value.codePointCount(0, value.length()) <= 1, false));
    }

    @Test
    public void firstStableUsesFutureNonEmptyCapacityInsteadOfTheOldEmptyOneLine() {
        int futureLines = OverlayCaptionDisplayPolicy.translationLineCapacity(240, 30, 20);
        String firstStable = "第一行第二行第三行";
        StreamingTranslationHistory.Capacity oldEmptyCapacity =
                value -> (value.length() + 3) / 4 <= 1;
        StreamingTranslationHistory.Capacity futureCapacity =
                value -> (value.length() + 3) / 4 <= futureLines;

        assertEquals(6, futureLines);
        assertFalse(oldEmptyCapacity.fits(firstStable));
        assertEquals(firstStable, StreamingTranslationHistory.appendCommitted(
                "", firstStable, futureCapacity));
    }

    @Test
    public void fixedHeightLineAllocationMatchesTheCapacityUsedForPaging() {
        assertEquals(8, OverlayCaptionDisplayPolicy.recognitionLineCapacity(240, 30, false));
        assertEquals(4, OverlayCaptionDisplayPolicy.recognitionLineCapacity(240, 30, true));
        assertEquals(3, OverlayCaptionDisplayPolicy.translationLineCapacity(120, 30, 20));
        assertEquals(6, OverlayCaptionDisplayPolicy.translationLineCapacity(240, 30, 20));
        assertEquals(1, OverlayCaptionDisplayPolicy.translationLineCapacity(36, 50, 40));
    }
}
