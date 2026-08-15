package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class RecognitionEventTest {
    @Test
    public void endpointReasonIsPreservedInEventIdentity() {
        RecognitionEvent event = new RecognitionEvent(7L, 3, 9L,
                "forced segment", true, true, EndpointReason.MAX_DURATION);

        assertEquals(EndpointReason.MAX_DURATION, event.endpointReason);
        assertEquals("7:3:9", event.key());
    }

    @Test
    public void legacyEndpointConstructorDefaultsToSilence() {
        RecognitionEvent event = new RecognitionEvent(1L, 1, 1L,
                "natural pause", true, true);

        assertEquals(EndpointReason.SILENCE, event.endpointReason);
        assertFalse(event.draftTranslationReady);
    }

    @Test
    public void shortOfflinePartialCanBeExcludedFromDraftTranslation() {
        RecognitionEvent event = new RecognitionEvent(2L, 3, 4L,
                "千葉市", false, false, EndpointReason.NONE, false);

        assertFalse(event.draftTranslationReady);
    }

    @Test
    public void contextCorrectionCanEnableDraftTranslation() {
        RecognitionEvent event = new RecognitionEvent(2L, 3, 5L,
                "千葉市中央区にある千葉県庁です", false, false,
                EndpointReason.NONE, true);

        assertTrue(event.draftTranslationReady);
    }

    @Test
    public void stopEndpointFinalizesWithoutInventingSentencePunctuation() {
        RecognitionEvent event = new RecognitionEvent(3L, 4, 6L,
                "unfinished tail", true, true, EndpointReason.STOP);

        assertEquals(EndpointReason.STOP, event.endpointReason);
        assertTrue(event.endpoint);
        assertFalse(event.endpointReason.isSemanticBoundary());
    }
}
