package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    @Test
    public void capHitRequiresExhaustedBudgetWithoutEos() {
        QwenTranslationEngine.Result truncated = new QwenTranslationEngine.Result(
                "半截", 10L, 64, 5L, 5L, 64, false);
        assertTrue(truncated.capHit);
        assertFalse(truncated.eosReached);

        QwenTranslationEngine.Result complete = new QwenTranslationEngine.Result(
                "完整", 10L, 64, 5L, 5L, 64, true);
        assertFalse("EOS at the budget boundary is still complete", complete.capHit);

        QwenTranslationEngine.Result underBudget = new QwenTranslationEngine.Result(
                "意外", 10L, 20, 5L, 5L, 64, false);
        assertFalse(underBudget.capHit);
    }

    @Test
    public void emptyInputResultNeverCapHits() {
        QwenTranslationEngine.Result empty = new QwenTranslationEngine.Result(
                "", 0L, 0, 0L, 0L, 0, true);
        assertFalse(empty.capHit);
    }
}
