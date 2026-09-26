package app.lingualive.caption;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class TranslationResultGateTest {
    @Test
    public void acceptsFullSourceWhenOverlayDisplaysOnlyTail() {
        String source = "This is a long rolling recognition result whose translated output must not be discarded.";
        String displayedTail = "…translated output must not be discarded.";

        assertFalse(source.equals(displayedTail));
        assertTrue(TranslationResultGate.matches(source, source));
    }

    @Test
    public void rejectsResultFromAnOlderRecognitionRequest() {
        assertFalse(TranslationResultGate.matches("new caption", "old caption"));
    }

    @Test
    public void rejectsSameTextFromAnOlderControllerGeneration() {
        assertFalse(TranslationResultGate.matches(4L, 5L, "same caption", "same caption"));
        assertTrue(TranslationResultGate.matches(5L, 5L, "same caption", "same caption"));
        assertFalse(TranslationResultGate.isCurrentGeneration(4L, 5L));
    }

    @Test
    public void supersededDraftPartialCannotReappearBeforeStableRequestStarts() {
        long draftRequestId = 7L;
        assertTrue(TranslationResultGate.acceptsPartial(draftRequestId, draftRequestId, -1L));

        long supersededDraftRequestId = draftRequestId;
        assertFalse(TranslationResultGate.acceptsPartial(draftRequestId, draftRequestId,
                supersededDraftRequestId));

        long stableRequestId = 8L;
        assertFalse(TranslationResultGate.acceptsPartial(draftRequestId, stableRequestId, -1L));
        assertTrue(TranslationResultGate.acceptsPartial(stableRequestId, stableRequestId, -1L));
    }
}
