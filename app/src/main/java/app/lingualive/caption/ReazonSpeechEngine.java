package app.lingualive.caption;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;

import java.io.File;

/** Runs the Japanese ReazonSpeech Zipformer transducer through sherpa-onnx. */
public final class ReazonSpeechEngine implements SpeechRecognitionEngine {
    private static final int SAMPLE_RATE = 16000;
    private static final String ENCODER = "encoder-epoch-99-avg-1.int8.onnx";
    private static final String DECODER = "decoder-epoch-99-avg-1.onnx";
    private static final String JOINER = "joiner-epoch-99-avg-1.int8.onnx";
    private static final String TOKENS = "tokens.txt";

    private final OfflineRecognizer recognizer;
    private volatile boolean closed;

    public ReazonSpeechEngine(File modelDirectory, File modelFile, long cpuMask) throws Exception {
        if (modelDirectory == null || !modelDirectory.isDirectory()) {
            throw new IllegalArgumentException("无效的 ReazonSpeech 模型目录");
        }
        File encoder = requireFile(modelDirectory, ENCODER);
        File decoder = requireFile(modelDirectory, DECODER);
        File joiner = requireFile(modelDirectory, JOINER);
        File tokens = requireFile(modelDirectory, TOKENS);
        if (modelFile == null || !encoder.getCanonicalFile().equals(modelFile.getCanonicalFile())) {
            throw new IllegalArgumentException("ReazonSpeech manifest entry 必须指向 " + ENCODER);
        }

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

        OfflineTransducerModelConfig transducer = new OfflineTransducerModelConfig();
        transducer.setEncoder(encoder.getAbsolutePath());
        transducer.setDecoder(decoder.getAbsolutePath());
        transducer.setJoiner(joiner.getAbsolutePath());

        OfflineModelConfig model = new OfflineModelConfig();
        model.setTransducer(transducer);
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
        return new Probe(ENCODER, "sherpa-onnx 1.13.4",
                "ReazonSpeech Transducer 解码通过");
    }

    @Override
    public void cancel() {
        // sherpa-onnx offline decode has no cancellation API. The controller closes after decode.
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
            throw new IllegalStateException("ReazonSpeech 引擎已关闭");
        }
    }

    private static File requireFile(File directory, String name) {
        File file = new File(directory, name);
        if (!file.isFile() || file.length() <= 0) {
            throw new IllegalStateException("缺少 ReazonSpeech 模型文件：" + name);
        }
        return file;
    }
}
