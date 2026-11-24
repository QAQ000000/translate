package app.lingualive.caption;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class AdaptiveEnergyVadTest {
    @Test
    public void fallbackSensitivityMovesTheVoiceThresholdInTheSameDirectionAsSilero() {
        short[] audio = constantAudio(190);
        assertFalse(new AdaptiveEnergyVad().hasVoice(
                audio, audio.length, false, VoiceActivityPolicy.Sensitivity.LOW));
        assertTrue(new AdaptiveEnergyVad().hasVoice(
                audio, audio.length, false, VoiceActivityPolicy.Sensitivity.STANDARD));
        assertTrue(new AdaptiveEnergyVad().hasVoice(
                audio, audio.length, false, VoiceActivityPolicy.Sensitivity.HIGH));
        short[] quietAudio = constantAudio(150);
        assertFalse(new AdaptiveEnergyVad().hasVoice(
                quietAudio, quietAudio.length, false, VoiceActivityPolicy.Sensitivity.STANDARD));
        assertTrue(new AdaptiveEnergyVad().hasVoice(
                quietAudio, quietAudio.length, false, VoiceActivityPolicy.Sensitivity.HIGH));
    }

    @Test
    public void standardFallbackPreservesPreviousDecisionsAcrossNoiseChanges() {
        AdaptiveEnergyVad defaults = new AdaptiveEnergyVad();
        AdaptiveEnergyVad standard = new AdaptiveEnergyVad();
        int[] amplitudes = {0, 70, 130, 150, 210, 140, 80, 20, 0};
        boolean[] expected = {false, false, false, false, true, true, false, false, false};
        boolean speechActive = false;
        for (int index = 0; index < amplitudes.length; index++) {
            short[] audio = constantAudio(amplitudes[index]);
            assertEquals(expected[index], defaults.hasVoice(audio, audio.length, speechActive));
            assertEquals(expected[index], standard.hasVoice(audio, audio.length, speechActive,
                    VoiceActivityPolicy.Sensitivity.STANDARD));
            speechActive = expected[index];
        }
    }

    @Test
    public void silenceRemainsSilentInEveryPreset() {
        short[] silence = new short[1600];
        for (VoiceActivityPolicy.Sensitivity sensitivity : VoiceActivityPolicy.Sensitivity.values()) {
            AdaptiveEnergyVad vad = new AdaptiveEnergyVad();
            assertFalse(vad.hasVoice(silence, silence.length, false, sensitivity));
            assertFalse(vad.hasVoice(silence, silence.length, true, sensitivity));
        }
    }

    private static short[] constantAudio(int amplitude) {
        short[] samples = new short[1600];
        Arrays.fill(samples, (short) amplitude);
        return samples;
    }
}
