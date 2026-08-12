package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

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
    }
}
