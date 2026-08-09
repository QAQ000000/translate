package app.lingualive.caption;

import org.junit.Test;

import java.nio.FloatBuffer;

import static org.junit.Assert.assertEquals;

public final class SileroVadAudioContextTest {
    @Test
    public void prependsZerosThenCarriesThePreviousTail() {
        SileroVadAudioContext context = new SileroVadAudioContext();
        FloatBuffer input = FloatBuffer.allocate(SileroVadAudioContext.INPUT_SAMPLES);
        short[] first = new short[SileroVadAudioContext.CHUNK_SAMPLES];
        short[] second = new short[SileroVadAudioContext.CHUNK_SAMPLES];
        for (int index = 0; index < first.length; index++) {
            first[index] = (short) index;
            second[index] = (short) (1000 + index);
        }

        context.fill(input, first);
        assertEquals(0f, input.get(0), 0f);
        assertEquals(first[0] / 32768f, input.get(64), 0.000001f);

        context.fill(input, second);
        assertEquals(first[448] / 32768f, input.get(0), 0.000001f);
        assertEquals(first[511] / 32768f, input.get(63), 0.000001f);
        assertEquals(second[0] / 32768f, input.get(64), 0.000001f);
    }
}
