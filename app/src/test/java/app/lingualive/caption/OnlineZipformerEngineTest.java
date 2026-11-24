package app.lingualive.caption;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class OnlineZipformerEngineTest {
    @Test
    public void stopFlushesTheTailAtDifferentModelBlockAndPcmFrameOffsets() {
        for (int sampleCount : new int[]{1, 233, 1599, 1600, 5119, 5120, 5121, 19233}) {
            Fixture fixture = new Fixture();
            try (OnlineZipformerEngine engine = fixture.engine()) {
                FakeStream stream = fixture.streams.get(0);
                StreamingSpeechRecognitionEngine.Update partial =
                        engine.acceptAudio(audio(sampleCount), sampleCount);
                assertEquals(EndpointReason.NONE, partial.endpointReason);
                assertTrue(stream.decodedSamples < sampleCount);

                StreamingSpeechRecognitionEngine.Update finished = engine.finishInput();
                assertEquals("head tail", finished.text);
                assertTrue(finished.endpoint);
                assertEquals(EndpointReason.STOP, finished.endpointReason);
                assertTrue(finished.decodeSteps > 0);
                assertTrue(stream.decodedSamples >= sampleCount);
                assertEquals(sampleCount, stream.realSamples);
                assertEquals(OnlineZipformerEngine.TAIL_PADDING_SAMPLES, stream.paddingSamples);
                assertEquals(1, stream.finishCalls);

                assertEquals(0, engine.finishInput().decodeSteps);
                assertEquals(1, stream.finishCalls);
                assertEquals(OnlineZipformerEngine.TAIL_PADDING_SAMPLES, stream.paddingSamples);
                assertEquals(EndpointReason.STOP, engine.acceptAudio(null, 0).endpointReason);
            }
            assertEquals(1, fixture.released.get());
        }
    }

    @Test
    public void transcribeUsesTheSameTailFlushWithoutTouchingTheLiveStream() {
        Fixture fixture = new Fixture();
        try (OnlineZipformerEngine engine = fixture.engine()) {
            short[] pcm = audio(1700);
            assertEquals("head tail", engine.transcribe(pcm, 233));
            FakeStream live = fixture.streams.get(0);
            FakeStream probe = fixture.streams.get(1);
            assertEquals(0, live.receivedSamples);
            assertEquals(0, live.finishCalls);
            assertFalse(live.closed);
            assertEquals(233, probe.realSamples);
            assertEquals(OnlineZipformerEngine.TAIL_PADDING_SAMPLES, probe.paddingSamples);
            assertEquals(1, probe.finishCalls);
            assertTrue(probe.closed);
        }
    }

    @Test
    public void twelveSecondTechnicalEndpointUsesAudioSamplesAndFlushesBeforeReset() {
        Fixture fixture = new Fixture();
        try (OnlineZipformerEngine engine = fixture.engine()) {
            short[] frame = audio(1600);
            for (int frameIndex = 0; frameIndex < 119; frameIndex++) {
                assertFalse(engine.acceptAudio(frame, frame.length).endpoint);
            }
            StreamingSpeechRecognitionEngine.Update update =
                    engine.acceptAudio(frame, frame.length);
            assertTrue(update.endpoint);
            assertEquals(EndpointReason.MAX_DURATION, update.endpointReason);
            assertFalse(update.endpointReason.isSemanticBoundary());
            assertEquals("head tail", update.text);
            assertEquals(EndpointReason.MAX_DURATION,
                    engine.acceptAudio(new short[0], 0).endpointReason);
            FakeStream old = fixture.streams.get(0);
            assertEquals(16000 * 12, old.realSamples);
            assertTrue(old.decodedSamples >= old.realSamples);
            assertEquals(1, old.finishCalls);

            engine.resetStream();
            assertTrue(old.closed);
            assertEquals(0, old.resetCalls);
            assertEquals(2, fixture.streams.size());
            assertFalse(engine.acceptAudio(frame, frame.length).endpoint);
            assertEquals(1600, fixture.streams.get(1).realSamples);
        }
    }

    @Test
    public void nativeSilenceEndpointRemainsModelEvenNearTheDurationLimit() {
        Fixture fixture = new Fixture();
        try (OnlineZipformerEngine engine = fixture.engine()) {
            FakeStream stream = fixture.streams.get(0);
            stream.naturalEndpoint = true;
            StreamingSpeechRecognitionEngine.Update update = engine.acceptAudio(
                    audio(OnlineZipformerEngine.MAXIMUM_STREAM_SAMPLES),
                    OnlineZipformerEngine.MAXIMUM_STREAM_SAMPLES);
            assertEquals(EndpointReason.MODEL, update.endpointReason);
            assertTrue(update.endpointReason.isSemanticBoundary());
            assertEquals(0, stream.finishCalls);
            assertEquals(0, stream.paddingSamples);
            engine.resetStream();
            assertEquals(1, stream.resetCalls);
            assertEquals(1, fixture.streams.size());
            assertFalse(engine.acceptAudio(audio(1600), 1600).endpoint);
        }
    }

    @Test
    public void acceptedSampleCountIsClampedToTheActualPcmAndResetRestartsTheLimit() {
        Fixture fixture = new Fixture();
        try (OnlineZipformerEngine engine = fixture.engine()) {
            assertFalse(engine.acceptAudio(audio(233), Integer.MAX_VALUE).endpoint);
            assertEquals(233, fixture.streams.get(0).realSamples);
            engine.finishInput();
            engine.resetStream();
            assertFalse(engine.acceptAudio(
                    audio(OnlineZipformerEngine.MAXIMUM_STREAM_SAMPLES - 1),
                    OnlineZipformerEngine.MAXIMUM_STREAM_SAMPLES - 1).endpoint);
            assertEquals(EndpointReason.MAX_DURATION,
                    engine.acceptAudio(audio(1), 1).endpointReason);
        }
    }

    @Test
    public void legacyUpdatesKeepTheirEndpointDefaultAndExplicitReasonsRemainDistinct() {
        assertEquals(EndpointReason.MODEL,
                new StreamingSpeechRecognitionEngine.Update(" text ", true, 1, 2).endpointReason);
        assertEquals(EndpointReason.NONE,
                new StreamingSpeechRecognitionEngine.Update("", false, 0, 0).endpointReason);
        StreamingSpeechRecognitionEngine.Update forced = new StreamingSpeechRecognitionEngine.Update(
                " text ", EndpointReason.MAX_DURATION, 3, 4);
        assertEquals("text", forced.text);
        assertTrue(forced.endpoint);
        assertEquals(EndpointReason.MAX_DURATION, forced.endpointReason);
        assertEquals(3, forced.decodeSteps);
        assertEquals(4L, forced.decodeMs);
    }

    private static short[] audio(int samples) {
        short[] pcm = new short[samples];
        Arrays.fill(pcm, (short) 1234);
        return pcm;
    }

    private static final class Fixture {
        final List<FakeStream> streams = new ArrayList<>();
        final AtomicInteger released = new AtomicInteger();

        OnlineZipformerEngine engine() {
            return new OnlineZipformerEngine(() -> {
                FakeStream stream = new FakeStream();
                streams.add(stream);
                return stream;
            }, released::incrementAndGet, () -> 0L);
        }
    }

    /** Requires a complete model block plus lookahead, even after inputFinished. */
    private static final class FakeStream implements OnlineZipformerEngine.DecoderStream {
        private static final int BLOCK = 5120;
        private static final int LOOKAHEAD = 3520;
        int receivedSamples;
        int realSamples;
        int decodedSamples;
        int paddingSamples;
        int finishCalls;
        int resetCalls;
        boolean naturalEndpoint;
        boolean finished;
        boolean closed;

        public void acceptWaveform(float[] samples) {
            assertFalse(closed);
            assertFalse("Finished feature extractors cannot accept more PCM", finished);
            boolean silence = true;
            for (float sample : samples) {
                if (sample != 0f) {
                    silence = false;
                    assertEquals(1234 / 32768f, sample, 0f);
                }
            }
            if (silence) {
                paddingSamples += samples.length;
            } else {
                realSamples += samples.length;
            }
            receivedSamples += samples.length;
        }

        public void inputFinished() {
            assertEquals("Padding must precede inputFinished", 0, finishCalls);
            assertTrue(paddingSamples > 0);
            finishCalls++;
            finished = true;
        }

        public boolean isReady() {
            return decodedSamples + BLOCK + LOOKAHEAD < receivedSamples;
        }

        public void decode() {
            assertTrue(isReady());
            decodedSamples += BLOCK;
        }

        public String text() {
            return realSamples == 0 ? "" : decodedSamples >= realSamples ? "head tail" : "head";
        }

        public boolean isEndpoint() {
            return naturalEndpoint;
        }

        public void reset() {
            assertFalse(finished);
            resetCalls++;
            receivedSamples = 0;
            realSamples = 0;
            decodedSamples = 0;
            naturalEndpoint = false;
        }

        public void close() {
            assertFalse(closed);
            closed = true;
        }
    }
}
