package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class VoiceActivityPolicyTest {
    @Test
    public void standardSensitivityKeepsExistingThresholds() {
        assertEquals(0.58f, VoiceActivityPolicy.Sensitivity.STANDARD.startThreshold, 0f);
        assertEquals(0.42f, VoiceActivityPolicy.Sensitivity.STANDARD.continueThreshold, 0f);
        assertFalse(VoiceActivityPolicy.hasVoice(0.57f, false));
        assertTrue(VoiceActivityPolicy.hasVoice(0.58f, false));
        assertFalse(VoiceActivityPolicy.hasVoice(0.41f, true));
        assertTrue(VoiceActivityPolicy.hasVoice(0.42f, true));
    }

    @Test
    public void sensitivityChangesDetectionAndKeepsHysteresisInEachPreset() {
        assertFalse(VoiceActivityPolicy.hasVoice(0.60f, false, VoiceActivityPolicy.Sensitivity.LOW));
        assertTrue(VoiceActivityPolicy.hasVoice(0.60f, false, VoiceActivityPolicy.Sensitivity.STANDARD));
        assertTrue(VoiceActivityPolicy.hasVoice(0.50f, false, VoiceActivityPolicy.Sensitivity.HIGH));
        for (VoiceActivityPolicy.Sensitivity sensitivity : VoiceActivityPolicy.Sensitivity.values()) {
            float probability = (sensitivity.startThreshold + sensitivity.continueThreshold) / 2f;
            assertFalse(VoiceActivityPolicy.hasVoice(probability, false, sensitivity));
            assertTrue(VoiceActivityPolicy.hasVoice(probability, true, sensitivity));
            assertFalse(VoiceActivityPolicy.hasVoice(0f, false, sensitivity));
            assertTrue(VoiceActivityPolicy.hasVoice(1f, false, sensitivity));
        }
    }

    @Test
    public void sensitivityPreferenceRoundTripsAndUnknownValuesUseStandard() {
        for (VoiceActivityPolicy.Sensitivity sensitivity : VoiceActivityPolicy.Sensitivity.values()) {
            assertEquals(sensitivity, VoiceActivityPolicy.sensitivity(sensitivity.preferenceValue));
        }
        assertEquals(VoiceActivityPolicy.Sensitivity.STANDARD, VoiceActivityPolicy.sensitivity(null));
        assertEquals(VoiceActivityPolicy.Sensitivity.STANDARD, VoiceActivityPolicy.sensitivity("invalid"));
    }

    @Test
    public void requiresHigherProbabilityToStartThanToContinue() {
        assertFalse(VoiceActivityPolicy.hasVoice(0.50f, false));
        assertTrue(VoiceActivityPolicy.hasVoice(0.50f, true));
    }

    @Test
    public void forcesAnEndpointAtEightSeconds() {
        assertFalse(VoiceActivityPolicy.shouldForceEndpoint(16000 * 8 - 1));
        assertTrue(VoiceActivityPolicy.shouldForceEndpoint(16000 * 8));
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
