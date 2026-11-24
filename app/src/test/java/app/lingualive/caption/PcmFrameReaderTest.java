package app.lingualive.caption;

import org.junit.Test;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public final class PcmFrameReaderTest {
    @Test
    public void fixedAndRandomShortReadsProduceIdenticalFramesAndKeepStopTail() {
        short[] audio = new short[1600 * 7 + 233];
        for (int index = 0; index < audio.length; index++) {
            audio[index] = (short) (index * 17);
        }
        for (int chunkSize : new int[]{160, 320, 1600, -1}) {
            AtomicInteger position = new AtomicInteger();
            AtomicBoolean accepting = new AtomicBoolean(true);
            Random random = new Random(47L);
            RealtimeRecognitionController.PcmFrameReader frames =
                    new RealtimeRecognitionController.PcmFrameReader(
                            (samples, offset, length) -> {
                                int chunk = chunkSize < 0 ? 1 + random.nextInt(1600) : chunkSize;
                                int count = Math.min(Math.min(length, chunk),
                                        audio.length - position.get());
                                System.arraycopy(audio, position.get(), samples, offset, count);
                                if (position.addAndGet(count) == audio.length) {
                                    accepting.set(false);
                                }
                                return count;
                            }, accepting::get, () -> fail("No idle reads expected"));
            int consumed = 0;
            while (consumed < audio.length) {
                int count = frames.readFrame();
                assertEquals(Math.min(1600, audio.length - consumed), count);
                assertArrayEquals(Arrays.copyOfRange(audio, consumed, consumed + count),
                        Arrays.copyOf(frames.samples, count));
                consumed += count;
            }
            assertEquals(0, frames.readFrame());
        }
    }

    @Test
    public void zeroReadWaitsAndCancellationReturnsOnlyFilledSamples() {
        AtomicBoolean accepting = new AtomicBoolean(true);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger waits = new AtomicInteger();
        RealtimeRecognitionController.PcmFrameReader frames =
                new RealtimeRecognitionController.PcmFrameReader(
                        (samples, offset, length) -> {
                            if (calls.getAndIncrement() == 0) {
                                Arrays.fill(samples, offset, offset + 160, (short) 7);
                                return 160;
                            }
                            return 0;
                        }, accepting::get, () -> {
                            waits.incrementAndGet();
                            accepting.set(false);
                        });
        assertEquals(160, frames.readFrame());
        assertEquals(1, waits.get());
        assertArrayEquals(new short[]{7, 7, 7}, Arrays.copyOf(frames.samples, 3));
        assertEquals(0, frames.readFrame());
    }

    @Test
    public void activeReadErrorIsReported() {
        RealtimeRecognitionController.PcmFrameReader frames =
                new RealtimeRecognitionController.PcmFrameReader(
                        (samples, offset, length) -> -3, () -> true, () -> { });
        try {
            frames.readFrame();
            fail("Expected a capture error");
        } catch (IllegalStateException expected) {
            assertEquals("音频采集已中断（错误码 -3）", expected.getMessage());
        }
    }

    @Test
    public void readErrorDuringStopDoesNotTurnStopIntoFailure() {
        AtomicBoolean accepting = new AtomicBoolean(true);
        RealtimeRecognitionController.PcmFrameReader frames =
                new RealtimeRecognitionController.PcmFrameReader(
                        (samples, offset, length) -> {
                            accepting.set(false);
                            return -3;
                        }, accepting::get, () -> { });
        assertEquals(0, frames.readFrame());
    }
}
