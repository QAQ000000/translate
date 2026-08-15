package app.lingualive.caption;

import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.EndpointConfig;
import com.k2fsa.sherpa.onnx.EndpointRule;
import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

import java.io.File;

/** Runs a sherpa-onnx online Zipformer transducer with persistent decoder state. */
public final class OnlineZipformerEngine implements StreamingSpeechRecognitionEngine {
    private static final int SAMPLE_RATE = 16000;

    private final OnlineRecognizer recognizer;
    private OnlineStream stream;
    private final String encoderName;
    private volatile boolean closed;

    public OnlineZipformerEngine(File modelDirectory, File modelFile, long cpuMask)
            throws Exception {
        if (modelDirectory == null || !modelDirectory.isDirectory()) {
            throw new IllegalArgumentException("无效的在线 Zipformer 模型目录");
        }
        File encoder = requireEntry(modelDirectory, modelFile);
        File decoder = findModelFile(modelDirectory, "decoder");
        File joiner = findModelFile(modelDirectory, "joiner");
        File tokens = requireFile(modelDirectory, "tokens.txt");
        encoderName = encoder.getName();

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

        OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
        transducer.setEncoder(encoder.getAbsolutePath());
        transducer.setDecoder(decoder.getAbsolutePath());
        transducer.setJoiner(joiner.getAbsolutePath());

        OnlineModelConfig model = new OnlineModelConfig();
        model.setTransducer(transducer);
        model.setTokens(tokens.getAbsolutePath());
        model.setNumThreads(CpuCoreSelection.threadCount(effectiveMask));
        model.setProvider("cpu");
        model.setModelingUnit("cjkchar");
        model.setDebug(false);

        EndpointConfig endpoint = new EndpointConfig(
                new EndpointRule(false, 3.0f, 0.0f),
                new EndpointRule(true, 0.6f, 0.0f),
                new EndpointRule(false, 0.0f, 12.0f));
        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.setFeatConfig(features);
        config.setModelConfig(model);
        config.setEndpointConfig(endpoint);
        config.setEnableEndpoint(true);
        config.setDecodingMethod("greedy_search");
        config.setMaxActivePaths(4);

        recognizer = new OnlineRecognizer(null, config);
        stream = recognizer.createStream("");
    }

    @Override
    public synchronized Update acceptAudio(short[] pcm, int sampleCount) {
        ensureOpen();
        if (pcm == null || sampleCount <= 0) {
            return currentUpdate(0, 0L);
        }
        int count = Math.min(sampleCount, pcm.length);
        stream.acceptWaveform(toFloatSamples(pcm, count), SAMPLE_RATE);
        int steps = 0;
        long startedAt = SystemClock.elapsedRealtime();
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream);
            steps++;
        }
        return currentUpdate(steps, SystemClock.elapsedRealtime() - startedAt);
    }

    @Override
    public synchronized Update finishInput() {
        ensureOpen();
        stream.inputFinished();
        int steps = 0;
        long startedAt = SystemClock.elapsedRealtime();
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream);
            steps++;
        }
        String text = recognizer.getResult(stream).getText();
        return new Update(text, true, steps,
                SystemClock.elapsedRealtime() - startedAt);
    }

    @Override
    public synchronized void resetStream() {
        ensureOpen();
        recognizer.reset(stream);
    }

    @Override
    public synchronized String transcribe(short[] pcm, int sampleCount) {
        ensureOpen();
        if (pcm == null || sampleCount <= 0) {
            return "";
        }
        int count = Math.min(sampleCount, pcm.length);
        OnlineStream probeStream = recognizer.createStream("");
        try {
            probeStream.acceptWaveform(toFloatSamples(pcm, count), SAMPLE_RATE);
            probeStream.inputFinished();
            while (recognizer.isReady(probeStream)) {
                recognizer.decode(probeStream);
            }
            String text = recognizer.getResult(probeStream).getText();
            return text == null ? "" : text.trim();
        } finally {
            probeStream.release();
        }
    }

    @Override
    public synchronized Probe probe() {
        transcribe(new short[SAMPLE_RATE], SAMPLE_RATE);
        return new Probe(encoderName, "sherpa-onnx 1.13.4 online",
                "状态化 Zipformer Transducer 解码通过");
    }

    @Override
    public void cancel() {
        // sherpa-onnx online decode exposes no cancellation API.
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (stream != null) {
            stream.release();
            stream = null;
        }
        recognizer.release();
    }

    private Update currentUpdate(int steps, long decodeMs) {
        String text = recognizer.getResult(stream).getText();
        return new Update(text, recognizer.isEndpoint(stream), steps, decodeMs);
    }

    private void ensureOpen() {
        if (closed || stream == null) {
            throw new IllegalStateException("在线 Zipformer 引擎已关闭");
        }
    }

    private static float[] toFloatSamples(short[] pcm, int count) {
        float[] samples = new float[count];
        for (int index = 0; index < count; index++) {
            samples[index] = pcm[index] / 32768.0f;
        }
        return samples;
    }

    private static File requireEntry(File directory, File modelFile) throws Exception {
        if (modelFile == null || !modelFile.isFile() || modelFile.length() <= 0
                || !modelFile.getCanonicalFile().getParentFile()
                .equals(directory.getCanonicalFile())) {
            throw new IllegalArgumentException("online-transducer entry 必须指向 encoder ONNX");
        }
        if (!modelFile.getName().toLowerCase().contains("encoder")) {
            throw new IllegalArgumentException("online-transducer entry 必须是 encoder ONNX");
        }
        return modelFile;
    }

    private static File findModelFile(File directory, String role) {
        File[] files = directory.listFiles((ignored, name) -> {
            String lower = name.toLowerCase();
            return lower.contains(role) && lower.endsWith(".onnx");
        });
        if (files == null || files.length == 0) {
            throw new IllegalStateException("缺少在线 Zipformer " + role + " ONNX");
        }
        File selected = files[0];
        for (File candidate : files) {
            if (candidate.getName().contains(".int8.")) {
                selected = candidate;
                break;
            }
        }
        return selected;
    }

    private static File requireFile(File directory, String name) {
        File file = new File(directory, name);
        if (!file.isFile() || file.length() <= 0) {
            throw new IllegalStateException("缺少在线 Zipformer 模型文件：" + name);
        }
        return file;
    }
}
