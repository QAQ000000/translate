package app.lingualive.caption;

import java.nio.FloatBuffer;

/** Prepends the short waveform context required by the official Silero ONNX wrapper. */
final class SileroVadAudioContext {
    static final int CHUNK_SAMPLES = 512;
    static final int CONTEXT_SAMPLES = 64;
    static final int INPUT_SAMPLES = CHUNK_SAMPLES + CONTEXT_SAMPLES;

    private final short[] previousTail = new short[CONTEXT_SAMPLES];

    void fill(FloatBuffer target, short[] chunk) {
        if (chunk == null || chunk.length != CHUNK_SAMPLES) {
            throw new IllegalArgumentException("Silero VAD 需要 512 个样本");
        }
        if (target.capacity() < INPUT_SAMPLES) {
            throw new IllegalArgumentException("Silero VAD 输入缓冲区不足");
        }
        target.clear();
        for (short sample : previousTail) {
            target.put(sample / 32768f);
        }
        for (short sample : chunk) {
            target.put(sample / 32768f);
        }
        target.flip();
        System.arraycopy(chunk, CHUNK_SAMPLES - CONTEXT_SAMPLES,
                previousTail, 0, CONTEXT_SAMPLES);
    }
}
