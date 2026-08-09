package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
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
}
