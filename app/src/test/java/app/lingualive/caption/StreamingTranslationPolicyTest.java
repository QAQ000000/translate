package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class StreamingTranslationPolicyTest {
    @Test
    public void acceptsShortEnglishDraftWithTwoWords() {
        assertTrue(StreamingTranslationPolicy.shouldTranslateDraft("hello world"));
    }

    @Test
    public void acceptsEightJapaneseCharacters() {
        assertTrue(StreamingTranslationPolicy.shouldTranslateDraft("これはリアル字幕です"));
    }

    @Test
    public void rejectsAnUninformativeFragment() {
        assertFalse(StreamingTranslationPolicy.shouldTranslateDraft("hello"));
    }

    @Test
    public void draftGateRequiresCooldownAndMeaningfulChange() {
        StreamingTranslationPolicy.DraftGate gate =
                new StreamingTranslationPolicy.DraftGate();

        assertTrue(gate.shouldSubmit("これはリアル字幕です", 100L));
        assertFalse(gate.shouldSubmit("これはリアル字幕です更新しています", 700L));
        assertFalse(gate.shouldSubmit("これはリアル字幕です更新中", 800L));
        assertTrue(gate.shouldSubmit("これはリアル字幕です更新しています", 900L));
    }

    @Test
    public void draftGateAllowsNewPunctuationAfterCooldown() {
        StreamingTranslationPolicy.DraftGate gate =
                new StreamingTranslationPolicy.DraftGate();

        assertTrue(gate.shouldSubmit("これはリアル字幕です", 0L));
        assertTrue(gate.shouldSubmit("これはリアル字幕です。", 800L));
    }

    @Test
    public void stableResetAllowsTheNextDraftImmediately() {
        StreamingTranslationPolicy.DraftGate gate =
                new StreamingTranslationPolicy.DraftGate();

        assertTrue(gate.shouldSubmit("これはリアル字幕です", 100L));
        gate.reset();

        assertTrue(gate.shouldSubmit("次のリアル字幕です", 200L));
    }
}
