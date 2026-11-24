package app.lingualive.caption;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class OfflineAudioSegmentTest {
    @Test
    public void quietContinuationCrossesEightSecondsInEveryVadPresetAndKeepsTheStopTail() {
        for (VoiceActivityPolicy.Sensitivity sensitivity : VoiceActivityPolicy.Sensitivity.values()) {
            RealtimeRecognitionController.OfflineAudioSegment segment = startedSegment();
            float quietProbability =
                    (sensitivity.startThreshold + sensitivity.continueThreshold) / 2f;
            assertFalse(VoiceActivityPolicy.hasVoice(quietProbability, false, sensitivity));
            short[] frame = audio(1600, 21);
            for (int index = 0; index < 79; index++) {
                assertTrue(VoiceActivityPolicy.hasVoice(
                        quietProbability, segment.speechActive, sensitivity));
                segment.append(frame, frame.length);
            }
            assertEquals(16000 * 8, segment.sampleCount);
            assertEquals(EndpointReason.MAX_DURATION, segment.endpointReason(0));
            assertEquals(16000 * 8, segment.snapshotAll().length);
            segment.finish(segment.endpointReason(0));
            assertTrue(segment.speechActive);
            assertTrue(segment.hasAudio());
            assertEquals(0, segment.sampleCount);
            assertFalse(RealtimeRecognitionController.shouldSubmitStopEndpoint(
                    true, true, segment.speechActive, segment.hasAudio(), segment.sampleCount));

            assertTrue(VoiceActivityPolicy.hasVoice(
                    quietProbability, segment.speechActive, sensitivity));
            short[] tail = audio(233, 42);
            segment.append(tail, tail.length);
            assertTrue(RealtimeRecognitionController.shouldSubmitStopEndpoint(
                    true, true, segment.speechActive, segment.hasAudio(), segment.sampleCount));
            assertEquals(233, segment.sampleCount);
            assertArrayEquals(tail, segment.snapshotAll());
        }
    }

    @Test
    public void energyFallbackAlsoKeepsItsLowerContinuationThresholdAfterRollover() {
        int[] quietAmplitudes = {160, 150, 120};
        VoiceActivityPolicy.Sensitivity[] sensitivities = VoiceActivityPolicy.Sensitivity.values();
        for (int index = 0; index < sensitivities.length; index++) {
            VoiceActivityPolicy.Sensitivity sensitivity = sensitivities[index];
            RealtimeRecognitionController.OfflineAudioSegment segment = startedSegment();
            segment.append(audio(16000 * 8 - 1600, 21), 16000 * 8 - 1600);
            segment.finish(segment.endpointReason(0));
            short[] quiet = audio(1600, quietAmplitudes[index]);
            assertFalse(new AdaptiveEnergyVad().hasVoice(
                    quiet, quiet.length, false, sensitivity));
            assertTrue(new AdaptiveEnergyVad().hasVoice(
                    quiet, quiet.length, segment.speechActive, sensitivity));
        }
    }

    @Test
    public void pendingNaturalPauseSurvivesTechnicalRolloverAndThenEndsSpeech() {
        RealtimeRecognitionController.OfflineAudioSegment segment = startedSegment();
        segment.append(audio(16000 * 8 - 1600, 21), 16000 * 8 - 1600);
        assertEquals(EndpointReason.MAX_DURATION, segment.endpointReason(4));
        segment.finish(segment.endpointReason(4));
        segment.append(new short[1600], 1600);
        assertEquals(EndpointReason.SILENCE, segment.endpointReason(5));
        segment.finish(segment.endpointReason(5));
        assertFalse(segment.speechActive);
        assertFalse(segment.hasAudio());
    }

    @Test
    public void aShortContinuationFollowedBySilenceIsNotDroppedByTheInitialSpeechMinimum() {
        RealtimeRecognitionController.OfflineAudioSegment segment = startedSegment();
        assertFalse(segment.shouldSubmitEndpoint());
        segment.append(audio(16000 * 8 - 1600, 21), 16000 * 8 - 1600);
        segment.finish(segment.endpointReason(0));
        assertFalse(segment.shouldSubmitEndpoint());
        short[] suffix = audio(1600, 42);
        segment.append(suffix, suffix.length);
        segment.append(new short[1600 * 5], 1600 * 5);
        assertEquals(EndpointReason.SILENCE, segment.endpointReason(5));
        assertTrue(segment.sampleCount < 16000 * 4 / 5);
        assertTrue(segment.shouldSubmitEndpoint());
        assertArrayEquals(suffix, Arrays.copyOf(segment.snapshotAll(), suffix.length));
    }

    @Test
    public void naturalPauseWinsWhenItCoincidesWithEightSecondsAndRequiresANewSpeechStart() {
        RealtimeRecognitionController.OfflineAudioSegment segment = startedSegment();
        segment.append(audio(16000 * 8 - 1600, 21), 16000 * 8 - 1600);
        assertEquals(EndpointReason.SILENCE, segment.endpointReason(5));
        segment.finish(segment.endpointReason(5));
        assertFalse(segment.speechActive);
        assertEquals(0, segment.sampleCount);
        assertFalse(segment.hasAudio());
        assertFalse(VoiceActivityPolicy.hasVoice(0.50f, segment.speechActive));
    }

    @Test
    public void consecutiveTechnicalSegmentsKeepSeparatePcmAndTheirOwnDurationBudget() {
        RealtimeRecognitionController.OfflineAudioSegment segment = startedSegment();
        segment.append(audio(16000 * 8 - 1600, 21), 16000 * 8 - 1600);
        for (int rollover = 0; rollover < 3; rollover++) {
            assertEquals(EndpointReason.MAX_DURATION, segment.endpointReason(0));
            segment.finish(segment.endpointReason(0));
            short[] next = audio(16000 * 8 - 1, rollover + 100);
            segment.append(next, next.length);
            assertEquals(EndpointReason.NONE, segment.endpointReason(0));
            assertArrayEquals(next, segment.snapshotAll());
            segment.append(audio(1, 200), 1);
            assertEquals(EndpointReason.MAX_DURATION, segment.endpointReason(0));
        }
    }

    private static RealtimeRecognitionController.OfflineAudioSegment startedSegment() {
        RealtimeRecognitionController.OfflineAudioSegment segment =
                new RealtimeRecognitionController.OfflineAudioSegment();
        segment.start(audio(1600, 21));
        return segment;
    }

    private static short[] audio(int count, int amplitude) {
        short[] samples = new short[count];
        Arrays.fill(samples, (short) amplitude);
        return samples;
    }
}
