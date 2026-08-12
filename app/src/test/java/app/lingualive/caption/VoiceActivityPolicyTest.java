package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class VoiceActivityPolicyTest {
    @Test
    public void requiresHigherProbabilityToStartThanToContinue() {
        assertFalse(VoiceActivityPolicy.hasVoice(0.50f, false));
        assertTrue(VoiceActivityPolicy.hasVoice(0.50f, true));
    }

    @Test
    public void forcesAnEndpointAtTwelveSeconds() {
        assertFalse(VoiceActivityPolicy.shouldForceEndpoint(16000 * 12 - 1));
        assertTrue(VoiceActivityPolicy.shouldForceEndpoint(16000 * 12));
    }

    @Test
    public void endpointReasonNamesRemainStableForDiagnostics() {
        assertEquals("SILENCE", EndpointReason.SILENCE.name());
        assertEquals("MAX_DURATION", EndpointReason.MAX_DURATION.name());
        assertEquals("MODEL", EndpointReason.MODEL.name());
        assertEquals("STOP", EndpointReason.STOP.name());
    }

    @Test
    public void onlyNaturalEndpointsCloseASemanticSentence() {
        assertTrue(EndpointReason.SILENCE.isSemanticBoundary());
        assertTrue(EndpointReason.MODEL.isSemanticBoundary());
        assertFalse(EndpointReason.MAX_DURATION.isSemanticBoundary());
        assertFalse(EndpointReason.STOP.isSemanticBoundary());
        assertFalse(EndpointReason.NONE.isSemanticBoundary());
    }
}
