package app.lingualive.caption;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/** Stateful Silero VAD inference for a continuous 16 kHz mono stream. */
final class SileroVadEngine implements AutoCloseable {
    private static final String TAG = "LinguaLive.Vad";
    private static final String ASSET_PATH = "vad/silero_vad_16k_op15.onnx";
    private static final int SAMPLE_RATE = 16000;
    private static final int STATE_VALUES = 2 * 128;
    private static final int METRIC_INTERVAL_CHUNKS = 100;

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final short[] pending = new short[SileroVadAudioContext.CHUNK_SAMPLES];
    private final float[] state = new float[STATE_VALUES];
    private final SileroVadAudioContext audioContext = new SileroVadAudioContext();
    private int pendingCount;
    private int metricChunks;
    private long metricNanoseconds;
    private boolean closed;

    SileroVadEngine(Context context) throws Exception {
        environment = OrtEnvironment.getEnvironment();
        byte[] model = readAsset(context, ASSET_PATH);
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            options.setMemoryPatternOptimization(true);
            options.setCPUArenaAllocator(true);
            session = environment.createSession(model, options);
        }
    }

    synchronized float observe(short[] samples, int length) throws Exception {
        if (closed) {
            throw new IllegalStateException("Silero VAD 已关闭");
        }
        float maximumProbability = 0f;
        boolean evaluated = false;
        for (int index = 0; index < length; index++) {
            pending[pendingCount++] = samples[index];
            if (pendingCount == SileroVadAudioContext.CHUNK_SAMPLES) {
                maximumProbability = Math.max(maximumProbability, runChunk());
                pendingCount = 0;
                evaluated = true;
            }
        }
        return evaluated ? maximumProbability : 0f;
    }

    private float runChunk() throws Exception {
        FloatBuffer audio = directFloats(SileroVadAudioContext.INPUT_SAMPLES);
        audioContext.fill(audio, pending);
        FloatBuffer previousState = directFloats(STATE_VALUES);
        previousState.put(state).rewind();
        LongBuffer sampleRate = directLongs(1);
        sampleRate.put(SAMPLE_RATE).rewind();
        long started = SystemClock.elapsedRealtimeNanos();
        try (OnnxTensor inputTensor = OnnxTensor.createTensor(environment, audio,
                new long[]{1, SileroVadAudioContext.INPUT_SAMPLES});
             OnnxTensor stateTensor = OnnxTensor.createTensor(environment, previousState,
                     new long[]{2, 1, 128});
             OnnxTensor sampleRateTensor = OnnxTensor.createTensor(environment, sampleRate,
                     new long[]{})) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input", inputTensor);
            inputs.put("state", stateTensor);
            inputs.put("sr", sampleRateTensor);
            try (OrtSession.Result result = session.run(inputs)) {
                float probability = requiredTensor(result, "output").getFloatBuffer().get(0);
                FloatBuffer nextState = requiredTensor(result, "stateN").getFloatBuffer();
                nextState.rewind();
                nextState.get(state);
                recordMetric(SystemClock.elapsedRealtimeNanos() - started, probability);
                return probability;
            }
        }
    }

    private void recordMetric(long nanoseconds, float probability) {
        metricChunks++;
        metricNanoseconds += nanoseconds;
        if (metricChunks >= METRIC_INTERVAL_CHUNKS) {
            float averageMs = metricNanoseconds / 1_000_000f / metricChunks;
            Log.d(TAG, "engine=silero chunks=" + metricChunks
                    + " average_ms=" + averageMs + " probability=" + probability);
            metricChunks = 0;
            metricNanoseconds = 0L;
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            session.close();
        } catch (Exception ignored) {
        }
    }

    private static OnnxTensor requiredTensor(OrtSession.Result result, String name) {
        OnnxValue value = result.get(name).orElseThrow(
                () -> new IllegalStateException("Silero VAD 缺少输出：" + name));
        if (!(value instanceof OnnxTensor)) {
            throw new IllegalStateException("Silero VAD 输出不是张量：" + name);
        }
        return (OnnxTensor) value;
    }

    private static byte[] readAsset(Context context, String path) throws Exception {
        try (InputStream input = context.getAssets().open(path);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static FloatBuffer directFloats(int size) {
        return ByteBuffer.allocateDirect(size * Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    private static LongBuffer directLongs(int size) {
        return ByteBuffer.allocateDirect(size * Long.BYTES)
                .order(ByteOrder.nativeOrder()).asLongBuffer();
    }
}
