package app.lingualive.caption;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.regex.Pattern;

/** Runs the FunASR SenseVoice ONNX export from a complete local model folder. */
public final class SenseVoiceEngine implements SpeechRecognitionEngine {
    private static final int VOCABULARY_SIZE = 25055;
    private static final int WITHOUT_ITN = 15;
    private static final Pattern CONTROL_TOKEN = Pattern.compile("<\\|[^>]+\\|>");
    private static final Pattern EXCESS_SPACE = Pattern.compile("\\s+");
    private static final Pattern SPACE_BEFORE_PUNCTUATION =
            Pattern.compile("\\s+([,.;:!?，。！？；：])");

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final FbankExtractor frontend;
    private final List<String> tokens;
    private final String modelName;
    private final int languageId;
    private final RunGuard runGuard = new RunGuard();
    private boolean closed;

    public SenseVoiceEngine(File modelDirectory, File modelFile) throws Exception {
        this(modelDirectory, modelFile, "auto",
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, "onnxruntime"));
    }

    public SenseVoiceEngine(File modelDirectory, File modelFile, String inputLanguage) throws Exception {
        this(modelDirectory, modelFile, inputLanguage,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, "onnxruntime"));
    }

    public SenseVoiceEngine(File modelDirectory, File modelFile, String inputLanguage,
                            long cpuMask) throws Exception {
        if (modelDirectory == null || !modelDirectory.isDirectory()) {
            throw new IllegalArgumentException("无效的 SenseVoice 模型目录");
        }
        if (modelFile == null || !modelFile.isFile()) {
            throw new IllegalArgumentException("未找到 SenseVoice ONNX 文件");
        }
        languageId = languageId(inputLanguage);
        File cmvn = new File(modelDirectory, "am.mvn");
        File tokenFile = new File(modelDirectory, "tokens.json");
        frontend = new FbankExtractor(cmvn);
        tokens = loadTokens(tokenFile);
        if (tokens.size() < VOCABULARY_SIZE) {
            throw new IllegalStateException("tokens.json 词表不足：" + tokens.size());
        }
        long selectedMask = CpuCoreSelection.sanitize(cpuMask,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, "onnxruntime"));
        long effectiveMask = CpuCoreSelection.effectiveMaskForCurrentThread(selectedMask,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, "onnxruntime"));
        CpuCoreSelection.applyToCurrentThread(effectiveMask);
        environment = OrtEnvironment.getEnvironment();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(CpuCoreSelection.threadCount(effectiveMask));
            options.setInterOpNumThreads(1);
            session = environment.createSession(modelFile.getAbsolutePath(), options);
        }
        if (!session.getInputNames().containsAll(Arrays.asList(
                "speech", "speech_lengths", "language", "textnorm"))) {
            close();
            throw new IllegalStateException("SenseVoice ONNX 输入不匹配：" + session.getInputNames());
        }
        modelName = modelFile.getName();
    }

    public synchronized String transcribe(short[] pcm, int sampleCount) throws Exception {
        runGuard.checkCancelled();
        FbankExtractor.Features features = frontend.extract(pcm, sampleCount);
        runGuard.checkCancelled();
        if (features.frameCount == 0) {
            return "";
        }
        FloatBuffer speechData = directFloats(features.values.length);
        speechData.put(features.values).rewind();
        IntBuffer lengthData = directInts(1);
        lengthData.put(features.frameCount).rewind();
        IntBuffer languageData = directInts(1);
        languageData.put(languageId).rewind();
        IntBuffer textNormData = directInts(1);
        textNormData.put(WITHOUT_ITN).rewind();

        OrtSession.RunOptions runOptions = new OrtSession.RunOptions();
        try {
            runGuard.publish(() -> {
                try {
                    runOptions.setTerminate(true);
                } catch (Exception ignored) {
                    // The inference worker still owns native cleanup.
                }
            });
            try (OnnxTensor speech = OnnxTensor.createTensor(environment, speechData,
                    new long[]{1, features.frameCount, FbankExtractor.FEATURE_DIMENSION});
                 OnnxTensor speechLengths = OnnxTensor.createTensor(
                         environment, lengthData, new long[]{1});
                 OnnxTensor language = OnnxTensor.createTensor(
                         environment, languageData, new long[]{1});
                 OnnxTensor textNorm = OnnxTensor.createTensor(
                         environment, textNormData, new long[]{1})) {
                Map<String, OnnxTensor> inputs = new HashMap<>();
                inputs.put("speech", speech);
                inputs.put("speech_lengths", speechLengths);
                inputs.put("language", language);
                inputs.put("textnorm", textNorm);
                runGuard.checkCancelled();
                try (OrtSession.Result result = session.run(inputs, runOptions)) {
                    OnnxTensor logits = requiredTensor(result, "ctc_logits");
                    OnnxTensor outputLengths = requiredTensor(result, "encoder_out_lens");
                    long[] shape = ((TensorInfo) logits.getInfo()).getShape();
                    if (shape.length != 3 || shape[0] != 1 || shape[2] != VOCABULARY_SIZE) {
                        throw new IllegalStateException("意外的 CTC 输出：" + Arrays.toString(shape));
                    }
                    int allocatedFrames = Math.toIntExact(shape[1]);
                    IntBuffer lengths = outputLengths.getIntBuffer();
                    int validFrames = lengths.get(0);
                    if (validFrames < 0 || validFrames > allocatedFrames) {
                        throw new IllegalStateException("无效的 CTC 输出长度：" + validFrames);
                    }
                    return decode(logits.getFloatBuffer(), validFrames);
                }
            }
        } finally {
            runGuard.release(runOptions::close);
        }
    }

    public void cancel() {
        runGuard.cancel();
    }

    /** Cancellation lasts for this engine's session; inference never holds this short lock. */
    static final class RunGuard {
        private Runnable cancelAction;
        private boolean cancelled;

        synchronized void checkCancelled() {
            if (cancelled) {
                throw new CancellationException("SenseVoice session cancelled");
            }
        }

        synchronized void publish(Runnable action) {
            checkCancelled();
            cancelAction = action;
        }

        synchronized void cancel() {
            if (cancelled) {
                return;
            }
            cancelled = true;
            if (cancelAction != null) {
                cancelAction.run();
            }
        }

        synchronized void release(Runnable cleanup) {
            cancelAction = null;
            cleanup.run();
        }
    }

    @Override
    public synchronized SpeechRecognitionEngine.Probe probe() throws Exception {
        runGuard.checkCancelled();
        short[] oneFrame = new short[FbankExtractor.FRAME_SAMPLES];
        FbankExtractor.Features features = frontend.extract(oneFrame, oneFrame.length);
        FloatBuffer speechData = directFloats(features.values.length);
        speechData.put(features.values).rewind();
        IntBuffer lengthData = directInts(1);
        lengthData.put(features.frameCount).rewind();
        IntBuffer languageData = directInts(1);
        languageData.put(languageId).rewind();
        IntBuffer textNormData = directInts(1);
        textNormData.put(WITHOUT_ITN).rewind();
        try (OnnxTensor speech = OnnxTensor.createTensor(environment, speechData,
                new long[]{1, features.frameCount, FbankExtractor.FEATURE_DIMENSION});
             OnnxTensor speechLengths = OnnxTensor.createTensor(environment, lengthData, new long[]{1});
             OnnxTensor language = OnnxTensor.createTensor(environment, languageData, new long[]{1});
             OnnxTensor textNorm = OnnxTensor.createTensor(environment, textNormData, new long[]{1})) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("speech", speech);
            inputs.put("speech_lengths", speechLengths);
            inputs.put("language", language);
            inputs.put("textnorm", textNorm);
            try (OrtSession.Result result = session.run(inputs)) {
                OnnxTensor logits = requiredTensor(result, "ctc_logits");
                OnnxTensor outputLengths = requiredTensor(result, "encoder_out_lens");
                long[] shape = ((TensorInfo) logits.getInfo()).getShape();
                int outputFrames = outputLengths.getIntBuffer().get(0);
                return new SpeechRecognitionEngine.Probe(modelName,
                        "ONNX Runtime " + environment.getVersion(),
                        "logits " + Arrays.toString(shape) + " · 有效帧 " + outputFrames);
            }
        }
    }

    private String decode(FloatBuffer logits, int frames) {
        List<Integer> tokenIds = new ArrayList<>();
        int previousId = -1;
        for (int frame = 0; frame < frames; frame++) {
            int offset = frame * VOCABULARY_SIZE;
            int bestId = 0;
            float bestValue = -Float.MAX_VALUE;
            for (int id = 0; id < VOCABULARY_SIZE; id++) {
                float value = logits.get(offset + id);
                if (value > bestValue) {
                    bestValue = value;
                    bestId = id;
                }
            }
            if (bestId != 0 && bestId != previousId) {
                tokenIds.add(bestId);
            }
            previousId = bestId;
        }
        int firstTextToken = Math.min(4, tokenIds.size());
        StringBuilder text = new StringBuilder();
        for (int index = firstTextToken; index < tokenIds.size(); index++) {
            int tokenId = tokenIds.get(index);
            if (tokenId >= 0 && tokenId < tokens.size()) {
                text.append(tokens.get(tokenId));
            }
        }
        String result = CONTROL_TOKEN.matcher(text.toString()).replaceAll("")
                .replace('\u2581', ' ');
        result = SPACE_BEFORE_PUNCTUATION.matcher(result).replaceAll("$1");
        return EXCESS_SPACE.matcher(result).replaceAll(" ").trim();
    }

    private static OnnxTensor requiredTensor(OrtSession.Result result, String name) {
        Optional<OnnxValue> value = result.get(name);
        if (!value.isPresent() || !(value.get() instanceof OnnxTensor)) {
            throw new IllegalStateException("缺少 ONNX 输出：" + name);
        }
        return (OnnxTensor) value.get();
    }

    private static int languageId(String language) {
        String code = language == null ? "auto" : language.trim();
        switch (code) {
            case "zh":
                return 3;
            case "en":
                return 4;
            case "yue":
                return 7;
            case "ja":
                return 11;
            case "ko":
                return 12;
            case "auto":
            default:
                return 0;
        }
    }

    private static List<String> loadTokens(File tokenFile) throws Exception {
        if (!tokenFile.isFile()) {
            throw new IllegalStateException("缺少 tokens.json");
        }
        JSONArray source = new JSONArray(readUtf8(tokenFile));
        List<String> result = new ArrayList<>(source.length());
        for (int index = 0; index < source.length(); index++) {
            result.add(source.optString(index, ""));
        }
        return result;
    }

    private static String readUtf8(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8");
        }
    }

    private static FloatBuffer directFloats(int count) {
        return ByteBuffer.allocateDirect(count * Float.BYTES)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
    }

    private static IntBuffer directInts(int count) {
        return ByteBuffer.allocateDirect(count * Integer.BYTES)
                .order(ByteOrder.nativeOrder())
                .asIntBuffer();
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        runGuard.cancel();
        try {
            session.close();
        } catch (Exception ignored) {
        }
    }

}
