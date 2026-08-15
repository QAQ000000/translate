package app.lingualive.caption;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;

import java.io.File;

/** Runs an INT8 NeMo CTC model through sherpa-onnx. */
public final class NemoCtcSpeechEngine implements SpeechRecognitionEngine {
    private static final int SAMPLE_RATE = 16000;
    private static final String TOKENS = "tokens.txt";

    private final OfflineRecognizer recognizer;
    private final String modelName;
    private volatile boolean closed;

    public NemoCtcSpeechEngine(File modelDirectory, File modelFile, long cpuMask)
            throws Exception {
        if (modelDirectory == null || !modelDirectory.isDirectory()) {
            throw new IllegalArgumentException("无效的 NeMo CTC 模型目录");
        }
        if (modelFile == null || !modelFile.isFile() || modelFile.length() <= 0L
                || !modelFile.getCanonicalFile().getParentFile()
                .equals(modelDirectory.getCanonicalFile())) {
            throw new IllegalArgumentException("NeMo CTC manifest entry 必须指向模型 ONNX");
        }
        File tokens = requireFile(modelDirectory, TOKENS);
        modelName = modelFile.getName();

        long fallbackMask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_ASR, "sherpa-onnx");
        long selectedMask = CpuCoreSelection.sanitize(cpuMask, fallbackMask);
        long effectiveMask = CpuCoreSelection.effectiveMaskForCurrentThread(
                selectedMask, fallbackMask);
        CpuCoreSelection.applyToCurrentThread(effectiveMask);

        FeatureConfig features = new FeatureConfig();
        features.setSampleRate(SAMPLE_RATE);
        features.setFeatureDim(80);
        features.setDither(0.0f);

        OfflineNemoEncDecCtcModelConfig nemo = new OfflineNemoEncDecCtcModelConfig();
        nemo.setModel(modelFile.getAbsolutePath());

        OfflineModelConfig model = new OfflineModelConfig();
        model.setNemo(nemo);
        model.setTokens(tokens.getAbsolutePath());
        model.setNumThreads(CpuCoreSelection.threadCount(effectiveMask));
        model.setProvider("cpu");
        model.setModelingUnit("cjkchar");
        model.setDebug(false);

        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setFeatConfig(features);
        config.setModelConfig(model);
        config.setDecodingMethod("greedy_search");
        config.setMaxActivePaths(4);
        recognizer = new OfflineRecognizer(null, config);
    }

    @Override
    public synchronized String transcribe(short[] pcm, int sampleCount) {
        ensureOpen();
        if (pcm == null || sampleCount <= 0) {
            return "";
        }
        int count = Math.min(sampleCount, pcm.length);
        float[] samples = new float[count];
        for (int index = 0; index < count; index++) {
            samples[index] = pcm[index] / 32768.0f;
        }
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE);
            recognizer.decode(stream);
            String text = recognizer.getResult(stream).getText();
            return text == null ? "" : text.trim();
        } finally {
            stream.release();
        }
    }

    @Override
    public Probe probe() {
        transcribe(new short[SAMPLE_RATE], SAMPLE_RATE);
        return new Probe(modelName, "sherpa-onnx 1.13.4",
                "NeMo CTC 解码通过");
    }

    @Override
    public void cancel() {
        // sherpa-onnx offline decode exposes no cancellation API.
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            recognizer.release();
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("NeMo CTC 引擎已关闭");
        }
    }

    private static File requireFile(File directory, String name) {
        File file = new File(directory, name);
        if (!file.isFile() || file.length() <= 0L) {
            throw new IllegalStateException("缺少 NeMo CTC 模型文件：" + name);
        }
        return file;
    }
}
