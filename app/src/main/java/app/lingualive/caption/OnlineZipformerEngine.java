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
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Runs a sherpa-onnx online Zipformer transducer with persistent decoder state. */
public final class OnlineZipformerEngine implements StreamingSpeechRecognitionEngine {
    private static final int SAMPLE_RATE = 16000;
    // sherpa-onnx's online file-decoding example uses 660 ms of right context.
    static final int TAIL_PADDING_SAMPLES = SAMPLE_RATE * 66 / 100;
    static final int MAXIMUM_STREAM_SAMPLES = SAMPLE_RATE * 12;

    private final Supplier<DecoderStream> streamFactory;
    private final Runnable releaseRecognizer;
    private final LongSupplier elapsedRealtime;
    private DecoderStream stream;
    private final String encoderName;
    private long streamSamples;
    private boolean inputFinished;
    private EndpointReason finishedReason = EndpointReason.NONE;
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
                // JNI only reports a boolean. Keep native endpoints silence-only so
                // the explicit sample-count limit below has an unambiguous reason.
                new EndpointRule(false, 0.0f, Float.MAX_VALUE));
        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.setFeatConfig(features);
        config.setModelConfig(model);
        config.setEndpointConfig(endpoint);
        config.setEnableEndpoint(true);
        config.setDecodingMethod("greedy_search");
        config.setMaxActivePaths(4);

        OnlineRecognizer recognizer = new OnlineRecognizer(null, config);
        streamFactory = () -> new SherpaStream(recognizer, recognizer.createStream(""));
        releaseRecognizer = recognizer::release;
        elapsedRealtime = SystemClock::elapsedRealtime;
        stream = streamFactory.get();
    }

    OnlineZipformerEngine(Supplier<DecoderStream> streamFactory, Runnable releaseRecognizer,
                          LongSupplier elapsedRealtime) {
        this.streamFactory = streamFactory;
        this.releaseRecognizer = releaseRecognizer;
        this.elapsedRealtime = elapsedRealtime;
        encoderName = "test";
        stream = streamFactory.get();
    }

    @Override
    public synchronized Update acceptAudio(short[] pcm, int sampleCount) {
        ensureOpen();
        if (pcm == null || sampleCount <= 0) {
            return currentUpdate(0, 0L);
        }
        if (inputFinished) {
            throw new IllegalStateException("在线音频输入已结束");
        }
        int count = Math.min(sampleCount, pcm.length);
        stream.acceptWaveform(toFloatSamples(pcm, count));
        streamSamples += count;
        long startedAt = elapsedRealtime.getAsLong();
        int steps = drain(stream);
        if (stream.isEndpoint()) {
            return new Update(stream.text(), EndpointReason.MODEL, steps,
                    elapsedRealtime.getAsLong() - startedAt);
        }
        if (streamSamples >= MAXIMUM_STREAM_SAMPLES) {
            // Flush the last real samples before the controller resets this technical segment.
            steps += finishStream(stream);
            inputFinished = true;
            finishedReason = EndpointReason.MAX_DURATION;
            return new Update(stream.text(), EndpointReason.MAX_DURATION, steps,
                    elapsedRealtime.getAsLong() - startedAt);
        }
        return new Update(stream.text(), EndpointReason.NONE, steps,
                elapsedRealtime.getAsLong() - startedAt);
    }

    @Override
    public synchronized Update finishInput() {
        ensureOpen();
        long startedAt = elapsedRealtime.getAsLong();
        int steps = 0;
        if (!inputFinished) {
            steps = finishStream(stream);
            inputFinished = true;
        }
        finishedReason = EndpointReason.STOP;
        return new Update(stream.text(), EndpointReason.STOP, steps,
                elapsedRealtime.getAsLong() - startedAt);
    }

    @Override
    public synchronized void resetStream() {
        ensureOpen();
        if (inputFinished) {
            // sherpa reset keeps the feature extractor; an input-finished stream
            // must be replaced before it can accept real audio again.
            DecoderStream finishedStream = stream;
            stream = null;
            finishedStream.close();
            stream = streamFactory.get();
        } else {
            stream.reset();
        }
        streamSamples = 0L;
        inputFinished = false;
        finishedReason = EndpointReason.NONE;
    }

    @Override
    public synchronized String transcribe(short[] pcm, int sampleCount) {
        ensureOpen();
        if (pcm == null || sampleCount <= 0) {
            return "";
        }
        int count = Math.min(sampleCount, pcm.length);
        DecoderStream probeStream = streamFactory.get();
        try {
            probeStream.acceptWaveform(toFloatSamples(pcm, count));
            finishStream(probeStream);
            String text = probeStream.text();
            return text == null ? "" : text.trim();
        } finally {
            probeStream.close();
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
            stream.close();
            stream = null;
        }
        releaseRecognizer.run();
    }

    private Update currentUpdate(int steps, long decodeMs) {
        EndpointReason reason = inputFinished ? finishedReason
                : stream.isEndpoint() ? EndpointReason.MODEL : EndpointReason.NONE;
        return new Update(stream.text(), reason, steps, decodeMs);
    }

    private static int finishStream(DecoderStream stream) {
        stream.acceptWaveform(new float[TAIL_PADDING_SAMPLES]);
        stream.inputFinished();
        return drain(stream);
    }

    private static int drain(DecoderStream stream) {
        int steps = 0;
        while (stream.isReady()) {
            stream.decode();
            steps++;
        }
        return steps;
    }

    /** The called JNI surface, also used by deterministic JVM regression tests. */
    interface DecoderStream {
        void acceptWaveform(float[] samples);
        void inputFinished();
        boolean isReady();
        void decode();
        String text();
        boolean isEndpoint();
        void reset();
        void close();
    }

    private static final class SherpaStream implements DecoderStream {
        private final OnlineRecognizer recognizer;
        private final OnlineStream stream;

        SherpaStream(OnlineRecognizer recognizer, OnlineStream stream) {
            this.recognizer = recognizer;
            this.stream = stream;
        }

        public void acceptWaveform(float[] samples) {
            stream.acceptWaveform(samples, SAMPLE_RATE);
        }

        public void inputFinished() {
            stream.inputFinished();
        }

        public boolean isReady() {
            return recognizer.isReady(stream);
        }

        public void decode() {
            recognizer.decode(stream);
        }

        public String text() {
            return recognizer.getResult(stream).getText();
        }

        public boolean isEndpoint() {
            return recognizer.isEndpoint(stream);
        }

        public void reset() {
            recognizer.reset(stream);
        }

        public void close() {
            stream.release();
        }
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
