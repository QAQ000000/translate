package app.lingualive.caption;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class QwenTranslationEngineTest {
    @Test
    public void generationBudgetKeepsShortCaptionsCheap() {
        assertEquals(24, QwenTranslationEngine.generationTokenBudget("短句"));
    }

    @Test
    public void generationBudgetExpandsForLongCaptions() {
        assertEquals(59, QwenTranslationEngine.generationTokenBudget(
                "多くの人が行き交う通路や商業施設の床が足首ほどの深さまで浸水し店舗の中にも水が流れ込みました。"));
    }

    @Test
    public void generationBudgetCountsUnicodeCodePointsAndCapsRunawayInput() {
        assertEquals(24, QwenTranslationEngine.generationTokenBudget("a\uD83D\uDE00b"));
        assertEquals(64, QwenTranslationEngine.generationTokenBudget("x".repeat(300)));
    }
}
