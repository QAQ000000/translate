package app.lingualive.caption;

import android.util.Log;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs one local text-generation request at a time and keeps only the newest caption. */
public final class RealtimeTranslationController implements AutoCloseable {
    private static final String TAG = "LinguaLive.Translate";

    public interface Listener {
        void onStatus(String status);

        void onTranslation(String source, String translation);

        void onError(String message);
    }

    private final File modelDirectory;
    private final File modelFile;
    private final String engineName;
    private final String targetLanguage;
    private final String modelTargetLanguage;
    private final long cpuMask;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean drainQueued = new AtomicBoolean(false);
    private final Object requestLock = new Object();

    private volatile QwenTranslationEngine engine;
    private volatile MarianTranslationEngine marianEngine;
    private volatile BergamotTranslationEngine bergamotEngine;
    private long latestRequestId;
    private long completedRequestId;
    private String latestSource = "";
    private String latestPrompt = "";

    public RealtimeTranslationController(File modelDirectory, File modelFile, String engineName,
                                         String targetLanguage, String modelTargetLanguage,
                                         Listener listener) {
        this(modelDirectory, modelFile, engineName, targetLanguage, modelTargetLanguage,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, engineName),
                listener);
    }

    public RealtimeTranslationController(File modelDirectory, File modelFile, String engineName,
                                         String targetLanguage, String modelTargetLanguage,
                                         long cpuMask, Listener listener) {
        this.modelDirectory = modelDirectory;
        this.modelFile = modelFile;
        this.engineName = engineName == null ? "" : engineName;
        this.targetLanguage = targetLanguage;
        this.modelTargetLanguage = modelTargetLanguage == null ? "" : modelTargetLanguage;
        this.cpuMask = CpuCoreSelection.sanitize(cpuMask,
                CpuCoreSelection.defaultMask(
                        CpuCoreSelection.ROLE_TRANSLATION, this.engineName));
        this.listener = listener;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        worker.execute(() -> {
            try {
                Log.d(TAG, "cpu_cores=" + CpuCoreSelection.coreList(cpuMask)
                        + " threads=" + CpuCoreSelection.threadCount(cpuMask));
                if (isQwen()) {
                    listener.onStatus("正在加载 GGUF 翻译模型…");
                    QwenTranslationEngine opened = new QwenTranslationEngine(
                            modelFile, () -> !running.get(), cpuMask);
                    if (!running.get()) {
                        opened.close();
                        return;
                    }
                    engine = opened;
                } else if (isBergamot()) {
                    if (!TranslationModelCompatibility.matches(
                            targetLanguage, modelTargetLanguage)) {
                        throw new IllegalArgumentException("该模型仅支持目标语言 "
                                + modelTargetLanguage);
                    }
                    listener.onStatus("正在加载 Bergamot 翻译模型…");
                    BergamotTranslationEngine opened =
                            new BergamotTranslationEngine(modelFile, cpuMask);
                    if (!running.get()) {
                        opened.close();
                        return;
                    }
                    bergamotEngine = opened;
                } else {
                    if (!"onnxruntime-marian".equalsIgnoreCase(engineName)) {
                        throw new IllegalArgumentException("不支持的翻译引擎：" + engineName);
                    }
                    if (!TranslationModelCompatibility.matches(
                            targetLanguage, modelTargetLanguage)) {
                        throw new IllegalArgumentException("该模型仅支持目标语言 "
                                + modelTargetLanguage);
                    }
                    listener.onStatus("正在加载 Marian 翻译模型…");
                    MarianTranslationEngine opened = new MarianTranslationEngine(
                            modelDirectory, cpuMask);
                    if (!running.get()) {
                        opened.close();
                        return;
                    }
                    marianEngine = opened;
                }
                listener.onStatus("翻译就绪");
                scheduleDrain();
            } catch (Exception error) {
                if (running.get()) {
                    listener.onError(conciseError(error));
                }
                running.set(false);
                closeEngine();
                worker.shutdown();
            }
        });
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean uses(File directory, File file, String engine, String language,
                        long requestedCpuMask) {
        return modelDirectory.equals(directory) && modelFile.equals(file)
                && engineName.equalsIgnoreCase(engine) && targetLanguage.equals(language)
                && cpuMask == CpuCoreSelection.sanitize(requestedCpuMask,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, engineName));
    }

    public void submit(String source) {
        submit(source, source);
    }

    public void submit(String displaySource, String prompt) {
        if (!running.get() || displaySource == null || displaySource.trim().isEmpty()
                || prompt == null || prompt.trim().isEmpty()) {
            return;
        }
        synchronized (requestLock) {
            latestSource = displaySource.trim();
            latestPrompt = prompt.trim();
            latestRequestId++;
        }
        scheduleDrain();
    }

    public boolean supportsContext() {
        QwenTranslationEngine active = engine;
        return active != null && active.supportsContext();
    }

    private void scheduleDrain() {
        if (!running.get() || (engine == null && marianEngine == null
                && bergamotEngine == null)
                || !drainQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            worker.execute(() -> {
                try {
                    while (running.get()) {
                        final long requestId;
                        final String source;
                        final String prompt;
                        synchronized (requestLock) {
                            if (latestRequestId <= completedRequestId) {
                                break;
                            }
                            requestId = latestRequestId;
                            source = latestSource;
                            prompt = latestPrompt;
                        }
                        listener.onStatus("正在翻译…");
                        String translation;
                        if (engine != null) {
                            QwenTranslationEngine.Result result =
                                    engine.translateWithMetrics(prompt, targetLanguage);
                            translation = result.text;
                            float tokensPerSecond = result.totalMs <= 0 ? 0f
                                    : result.tokens * 1000f / result.totalMs;
                            float decodeTokensPerSecond = result.decodeMs <= 0 ? 0f
                                    : result.tokens * 1000f / result.decodeMs;
                            Log.d(TAG, "gguf total_ms=" + result.totalMs
                                    + " prompt_ms=" + result.promptMs
                                    + " decode_ms=" + result.decodeMs
                                    + " tokens=" + result.tokens
                                    + " output_tps=" + tokensPerSecond
                                    + " decode_tps=" + decodeTokensPerSecond);
                        } else if (bergamotEngine != null) {
                            BergamotTranslationEngine.Result result =
                                    bergamotEngine.translate(prompt);
                            translation = result.text;
                            float tokensPerSecond = result.totalMs <= 0 ? 0f
                                    : result.tokens * 1000f / result.totalMs;
                            Log.d(TAG, "bergamot total_ms=" + result.totalMs
                                    + " tokens=" + result.tokens
                                    + " output_tps=" + tokensPerSecond);
                        } else {
                            MarianTranslationEngine.Result result = marianEngine.translate(prompt);
                            translation = result.text;
                            float tokensPerSecond = result.totalMs <= 0 ? 0f
                                    : result.tokens * 1000f / result.totalMs;
                            float decoderTokensPerSecond = result.decoderMs <= 0 ? 0f
                                    : result.tokens * 1000f / result.decoderMs;
                            Log.d(TAG, "marian encoder_ms=" + result.encoderMs
                                    + " first_token_ms=" + result.firstDecoderMs
                                    + " decoder_ms=" + result.decoderMs
                                    + " total_ms=" + result.totalMs
                                    + " tokens=" + result.tokens
                                    + " output_tps=" + tokensPerSecond
                                    + " decoder_tps=" + decoderTokensPerSecond);
                        }
                        boolean isLatest;
                        synchronized (requestLock) {
                            completedRequestId = Math.max(completedRequestId, requestId);
                            isLatest = requestId == latestRequestId;
                        }
                        if (isLatest && running.get()) {
                            if (translation.isEmpty()) {
                                listener.onError("翻译模型返回了空结果");
                            } else {
                                listener.onTranslation(source, translation);
                                listener.onStatus("翻译就绪");
                            }
                        }
                    }
                } catch (Exception error) {
                    if (running.get()) {
                        listener.onError(conciseError(error));
                    }
                    running.set(false);
                    closeEngine();
                    worker.shutdown();
                } finally {
                    drainQueued.set(false);
                    if (running.get() && hasPendingRequest()) {
                        scheduleDrain();
                    }
                }
            });
        } catch (RejectedExecutionException ignored) {
            drainQueued.set(false);
        }
    }

    private boolean hasPendingRequest() {
        synchronized (requestLock) {
            return latestRequestId > completedRequestId;
        }
    }

    @Override
    public void close() {
        if (!running.getAndSet(false)) {
            return;
        }
        QwenTranslationEngine active = engine;
        if (active != null) {
            active.cancel();
        }
        MarianTranslationEngine marian = marianEngine;
        if (marian != null) {
            marian.cancel();
        }
        BergamotTranslationEngine bergamot = bergamotEngine;
        if (bergamot != null) {
            bergamot.cancel();
        }
        try {
            // Closing is queued after any in-flight native call, so native state is never freed concurrently.
            worker.execute(() -> {
                closeEngine();
                worker.shutdown();
            });
        } catch (RejectedExecutionException ignored) {
            closeEngine();
        }
    }

    private void closeEngine() {
        QwenTranslationEngine active = engine;
        engine = null;
        if (active != null) {
            active.close();
        }
        MarianTranslationEngine marian = marianEngine;
        marianEngine = null;
        if (marian != null) {
            marian.close();
        }
        BergamotTranslationEngine bergamot = bergamotEngine;
        bergamotEngine = null;
        if (bergamot != null) {
            bergamot.close();
        }
    }

    private boolean isQwen() {
        return "llama.cpp".equalsIgnoreCase(engineName)
                && modelFile.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".gguf");
    }

    private boolean isBergamot() {
        return "bergamot".equalsIgnoreCase(engineName)
                && modelFile.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".yml");
    }

    private static String conciseError(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message.trim();
    }
}
