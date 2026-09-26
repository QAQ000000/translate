package app.lingualive.caption;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Iterator;


/** Quantized Marian/OPUS-MT encoder-decoder runtime for device probes and translation. */
public final class MarianTranslationEngine implements AutoCloseable {
    static final int MAXIMUM_GENERATION_TOKENS = 96;

    private final OrtEnvironment environment;
    private final OrtSession encoder;
    private final OrtSession decoder;
    private final SentencePieceTokenizer sourceTokenizer;
    private final SentencePieceTokenizer targetTokenizer;
    private final int layers;
    private final int attentionHeads;
    private final int headDimension;
    private final int decoderStartTokenId;
    private final int eosTokenId;
    private final Map<String, Integer> pieceToId = new HashMap<>();
    private final String[] idToPiece;
    private final RunGuard runGuard = new RunGuard();
    private volatile boolean closed;

    public MarianTranslationEngine(File modelDirectory) throws Exception {
        this(modelDirectory, CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_TRANSLATION, "onnxruntime-marian"));
    }

    public MarianTranslationEngine(File modelDirectory, long cpuMask) throws Exception {
        if (modelDirectory == null || !modelDirectory.isDirectory()) {
            throw new IllegalArgumentException("无效的 OPUS-MT 模型目录");
        }
        JSONObject config = new JSONObject(readUtf8(new File(modelDirectory, "config.json")));
        layers = config.getInt("decoder_layers");
        attentionHeads = config.getInt("decoder_attention_heads");
        headDimension = config.getInt("d_model") / attentionHeads;
        decoderStartTokenId = config.getInt("decoder_start_token_id");
        eosTokenId = config.getInt("eos_token_id");
        JSONObject vocabulary = new JSONObject(readUtf8(new File(modelDirectory, "vocab.json")));
        idToPiece = new String[config.getInt("vocab_size")];
        Iterator<String> vocabularyKeys = vocabulary.keys();
        while (vocabularyKeys.hasNext()) {
            String piece = vocabularyKeys.next();
            int id = vocabulary.getInt(piece);
            if (id >= 0 && id < idToPiece.length) {
                pieceToId.put(piece, id);
                idToPiece[id] = piece;
            }
        }

        File onnxDirectory = new File(modelDirectory, "onnx");
        File encoderFile = new File(onnxDirectory, "encoder_model_quantized.onnx");
        File decoderFile = new File(onnxDirectory, "decoder_model_merged_quantized.onnx");
        File sourceModel = new File(modelDirectory, "source.spm");
        File targetModel = new File(modelDirectory, "target.spm");
        requireFile(encoderFile, "OPUS-MT encoder");
        requireFile(decoderFile, "OPUS-MT decoder");
        requireFile(sourceModel, "source.spm");
        requireFile(targetModel, "target.spm");

        long selectedMask = CpuCoreSelection.sanitize(cpuMask,
                CpuCoreSelection.defaultMask(
                        CpuCoreSelection.ROLE_TRANSLATION, "onnxruntime-marian"));
        CpuCoreSelection.applyToCurrentThread(selectedMask);
        environment = OrtEnvironment.getEnvironment();
        OrtSession openedEncoder = null;
        OrtSession openedDecoder = null;
        SentencePieceTokenizer openedSource = null;
        SentencePieceTokenizer openedTarget = null;
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            options.setIntraOpNumThreads(CpuCoreSelection.threadCount(selectedMask));
            options.setInterOpNumThreads(1);
            options.setMemoryPatternOptimization(true);
            options.setCPUArenaAllocator(true);
            openedEncoder = environment.createSession(encoderFile.getAbsolutePath(), options);
            openedDecoder = environment.createSession(decoderFile.getAbsolutePath(), options);
            openedSource = new SentencePieceTokenizer(sourceModel);
            openedTarget = new SentencePieceTokenizer(targetModel);
        } catch (Exception error) {
            closeQuietly(openedTarget);
            closeQuietly(openedSource);
            closeQuietly(openedDecoder);
            closeQuietly(openedEncoder);
            throw error;
        }
        encoder = openedEncoder;
        decoder = openedDecoder;
        sourceTokenizer = openedSource;
        targetTokenizer = openedTarget;
    }

    public synchronized Result translate(String source) throws Exception {
        return translate(source, () -> false);
    }

    synchronized Result translate(String source, java.util.function.BooleanSupplier cancelled)
            throws Exception {
        ensureOpen();
        checkCancelled(cancelled);
        String normalized = source == null ? "" : source.trim();
        if (normalized.isEmpty()) {
            return new Result("", 0L, 0L, 0L, 0L, 0,
                    MAXIMUM_GENERATION_TOKENS, true);
        }
        long started = android.os.SystemClock.elapsedRealtimeNanos();
        String[] sourcePieces = sourceTokenizer.encodePieces(normalized);
        long[] inputIds = new long[sourcePieces.length + 1];
        long[] attentionMask = new long[inputIds.length];
        for (int index = 0; index < sourcePieces.length; index++) {
            inputIds[index] = pieceToId.containsKey(sourcePieces[index])
                    ? pieceToId.get(sourcePieces[index]) : 1;
            attentionMask[index] = 1L;
        }
        inputIds[inputIds.length - 1] = eosTokenId;
        attentionMask[attentionMask.length - 1] = 1L;

        OrtSession.RunOptions runOptions = new OrtSession.RunOptions();
        runGuard.publish(() -> {
            try {
                runOptions.setTerminate(true);
            } catch (Exception ignored) {
                // Cancellation is best effort; the worker still owns cleanup.
            }
        });
        List<OnnxValue> persistentCaches = new ArrayList<>();
        try {
            // Covers supersession during tokenization or before RunOptions was published.
            checkCancelled(cancelled);
            try (OnnxTensor inputTensor = longTensor(inputIds, new long[]{1, inputIds.length});
                 OnnxTensor attentionTensor = longTensor(attentionMask,
                         new long[]{1, attentionMask.length});
                 OrtSession.Result encoded = encoder.run(inputs(
                         "input_ids", inputTensor, "attention_mask", attentionTensor), runOptions)) {
                OnnxTensor hiddenStates = requiredTensor(encoded, "last_hidden_state");
                long encodedAt = android.os.SystemClock.elapsedRealtimeNanos();
                List<Integer> generated = new ArrayList<>();
                long firstDecoderNanoseconds = 0L;
                long decoderNanoseconds = 0L;
                boolean firstStep = true;
                boolean eosReached = false;
                Map<String, OnnxTensor> cacheInputs = new HashMap<>();

                for (int step = 0; step < MAXIMUM_GENERATION_TOKENS; step++) {
                    checkCancelled(cancelled);
                    long decoderToken = firstStep ? decoderStartTokenId : generated.get(generated.size() - 1);
                    try (OnnxTensor decoderInput = longTensor(new long[]{decoderToken}, new long[]{1, 1});
                         OnnxTensor cacheBranch = boolTensor(!firstStep)) {
                        Map<String, OnnxTensor> decoderInputs = new HashMap<>();
                        decoderInputs.put("encoder_attention_mask", attentionTensor);
                        decoderInputs.put("input_ids", decoderInput);
                        decoderInputs.put("encoder_hidden_states", hiddenStates);
                        decoderInputs.put("use_cache_branch", cacheBranch);
                        for (int layer = 0; layer < layers; layer++) {
                            for (String attention : new String[]{"decoder", "encoder"}) {
                                for (String kind : new String[]{"key", "value"}) {
                                    String name = "past_key_values." + layer + "." + attention + "." + kind;
                                    OnnxTensor cache = cacheInputs.get(name);
                                    if (cache == null) {
                                        cache = emptyCache();
                                        persistentCaches.add(cache);
                                        cacheInputs.put(name, cache);
                                    }
                                    decoderInputs.put(name, cache);
                                }
                            }
                        }

                        long decoderStarted = android.os.SystemClock.elapsedRealtimeNanos();
                        try (OrtSession.Result decoded = decoder.run(decoderInputs, runOptions)) {
                            long duration = android.os.SystemClock.elapsedRealtimeNanos() - decoderStarted;
                            decoderNanoseconds += duration;
                            if (step == 0) {
                                firstDecoderNanoseconds = duration;
                            }
                            int token = argmax(requiredTensor(decoded, "logits").getFloatBuffer());
                            for (int layer = 0; layer < layers; layer++) {
                                replaceCache(decoded, persistentCaches, cacheInputs, layer, "decoder", "key");
                                replaceCache(decoded, persistentCaches, cacheInputs, layer, "decoder", "value");
                                if (firstStep) {
                                    replaceCache(decoded, persistentCaches, cacheInputs, layer, "encoder", "key");
                                    replaceCache(decoded, persistentCaches, cacheInputs, layer, "encoder", "value");
                                }
                            }
                            firstStep = false;
                            if (token == eosTokenId) {
                                eosReached = true;
                                break;
                            }
                            generated.add(token);
                        }
                    }
                }
                String[] outputPieces = new String[generated.size()];
                for (int index = 0; index < generated.size(); index++) {
                    int id = generated.get(index);
                    outputPieces[index] = id >= 0 && id < idToPiece.length && idToPiece[id] != null
                            ? idToPiece[id] : "<unk>";
                }
                String translated = targetTokenizer.decodePieces(outputPieces).trim();
                long finished = android.os.SystemClock.elapsedRealtimeNanos();
                return new Result(translated, toMilliseconds(encodedAt - started),
                        toMilliseconds(firstDecoderNanoseconds), toMilliseconds(decoderNanoseconds),
                        toMilliseconds(finished - started), generated.size(),
                        MAXIMUM_GENERATION_TOKENS, eosReached);
            }
        } finally {
            runGuard.release(runOptions::close);
            for (OnnxValue cache : persistentCaches) {
                closeQuietly(cache);
            }
        }
    }

    public void cancel() {
        runGuard.cancel();
    }

    private static void checkCancelled(java.util.function.BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) {
            throw new java.util.concurrent.CancellationException("Translation superseded");
        }
    }

    /** A short lock covers native cancellation and release, never model inference. */
    static final class RunGuard {
        private Runnable cancelAction;

        synchronized void publish(Runnable action) {
            cancelAction = action;
        }

        synchronized void cancel() {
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
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        cancel();
        closeQuietly(targetTokenizer);
        closeQuietly(sourceTokenizer);
        closeQuietly(decoder);
        closeQuietly(encoder);
    }

    private void replaceCache(OrtSession.Result result, List<OnnxValue> persistentCaches,
                              Map<String, OnnxTensor> cacheInputs, int layer,
                              String attention, String kind) {
        String presentName = "present." + layer + "." + attention + "." + kind;
        OnnxTensor copied = copyTensor(requiredTensor(result, presentName));
        String pastName = "past_key_values." + layer + "." + attention + "." + kind;
        OnnxTensor previous = cacheInputs.put(pastName, copied);
        if (previous != null) {
            persistentCaches.remove(previous);
            closeQuietly(previous);
        }
        persistentCaches.add(copied);
    }

    private OnnxTensor copyTensor(OnnxTensor source) {
        long[] shape = source.getInfo().getShape();
        FloatBuffer values = source.getFloatBuffer().duplicate();
        FloatBuffer copy = directFloats(values.remaining());
        copy.put(values).rewind();
        try {
            return OnnxTensor.createTensor(environment, copy, shape);
        } catch (Exception error) {
            throw new IllegalStateException("无法保存 OPUS-MT KV cache", error);
        }
    }

    private OnnxTensor emptyCache() throws Exception {
        return OnnxTensor.createTensor(environment, directFloats(0),
                new long[]{1, attentionHeads, 0, headDimension});
    }

    private OnnxTensor longTensor(long[] values, long[] shape) throws Exception {
        LongBuffer buffer = ByteBuffer.allocateDirect(values.length * Long.BYTES)
                .order(ByteOrder.nativeOrder()).asLongBuffer();
        buffer.put(values).rewind();
        return OnnxTensor.createTensor(environment, buffer, shape);
    }

    private OnnxTensor boolTensor(boolean value) throws Exception {
        ByteBuffer buffer = ByteBuffer.allocateDirect(1).order(ByteOrder.nativeOrder());
        buffer.put(value ? (byte) 1 : (byte) 0).rewind();
        return OnnxTensor.createTensor(environment, buffer, new long[]{1}, OnnxJavaType.BOOL);
    }

    private static int argmax(FloatBuffer values) {
        int bestIndex = 0;
        float bestValue = -Float.MAX_VALUE;
        for (int index = 0; index < values.limit(); index++) {
            float value = values.get(index);
            if (value > bestValue) {
                bestValue = value;
                bestIndex = index;
            }
        }
        return bestIndex;
    }

    private static Map<String, OnnxTensor> inputs(String firstName, OnnxTensor first,
                                                   String secondName, OnnxTensor second) {
        Map<String, OnnxTensor> result = new HashMap<>();
        result.put(firstName, first);
        result.put(secondName, second);
        return result;
    }

    private static OnnxTensor requiredTensor(OrtSession.Result result, String name) {
        Optional<OnnxValue> value = result.get(name);
        if (!value.isPresent() || !(value.get() instanceof OnnxTensor)) {
            throw new IllegalStateException("缺少 ONNX 输出：" + name);
        }
        return (OnnxTensor) value.get();
    }

    private static FloatBuffer directFloats(int count) {
        return ByteBuffer.allocateDirect(count * Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    private static long toMilliseconds(long nanoseconds) {
        return Math.round(nanoseconds / 1_000_000.0);
    }

    private static void ensureFile(File file, String name) {
        if (!file.isFile() || file.length() <= 0) {
            throw new IllegalArgumentException(name + " 文件不可用");
        }
    }

    private static void requireFile(File file, String name) {
        ensureFile(file, name);
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("OPUS-MT 翻译引擎已关闭");
        }
    }

    private static String readUtf8(File file) throws Exception {
        requireFile(file, "config.json");
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8");
        }
    }

    private static void closeQuietly(AutoCloseable value) {
        if (value != null) {
            try {
                value.close();
            } catch (Exception ignored) {
            }
        }
    }

    public static final class Result {
        public final String text;
        public final long encoderMs;
        public final long firstDecoderMs;
        public final long decoderMs;
        public final long totalMs;
        public final int tokens;
        public final int generationBudget;
        public final boolean eosReached;
        public final boolean capHit;

        private Result(String text, long encoderMs, long firstDecoderMs, long decoderMs,
                       long totalMs, int tokens, int generationBudget, boolean eosReached) {
            this.text = text;
            this.encoderMs = encoderMs;
            this.firstDecoderMs = firstDecoderMs;
            this.decoderMs = decoderMs;
            this.totalMs = totalMs;
            this.tokens = tokens;
            this.generationBudget = generationBudget;
            this.eosReached = eosReached;
            this.capHit = !eosReached && tokens >= generationBudget;
        }
    }

    static final class OutputTruncatedException extends Exception {
        final int generationBudget;

        OutputTruncatedException(int generationBudget) {
            super("OPUS-MT 输出达到 " + generationBudget + " token 上限且未生成 EOS");
            this.generationBudget = generationBudget;
        }
    }
}
