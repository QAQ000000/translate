package app.lingualive.caption;

import android.util.Log;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Runs one translation request at a time and keeps only the newest caption. */
public final class RealtimeTranslationController implements AutoCloseable {
    private static final String TAG = "LinguaLive.Translate";
    private static final int REMOTE_RESULT_CACHE_ENTRIES = 64;

    public enum FailurePhase {
        INIT,
        INFERENCE,
        OUTPUT
    }

    public enum FailureKind {
        CONFIGURATION,
        RUNTIME_UNAVAILABLE,
        RESOURCE_BUSY,
        CANCELLED,
        TRANSIENT_RUNTIME,
        EMPTY_OUTPUT,
        OUTPUT_TRUNCATED,
        OUT_OF_MEMORY
    }

    public static final class Failure {
        public final FailurePhase phase;
        public final FailureKind kind;
        public final boolean retryable;
        public final long requestId;
        public final String source;
        public final String message;

        Failure(FailurePhase phase, FailureKind kind, boolean retryable,
                long requestId, String source, String message) {
            this.phase = phase;
            this.kind = kind;
            this.retryable = retryable;
            this.requestId = requestId;
            this.source = source == null ? "" : source;
            this.message = message == null ? "" : message;
        }
    }

    public interface Listener {
        void onStatus(String status);

        void onTranslation(String source, String translation);

        default void onTranslation(long requestId, String source, String translation) {
            onTranslation(source, translation);
        }

        default void onTranslationPartial(long requestId, String source, String translation) {
        }

        /**
         * An in-flight draft was superseded by a stable subtitle and settled without
         * success or failure. The listener should release the attempt and advance.
         */
        default void onTranslationSuperseded(long requestId) {
        }

        void onError(String message);

        default void onFailure(Failure failure) {
            onError(failure == null ? "未知错误" : failure.message);
        }
    }

    private final File modelDirectory;
    private final File modelFile;
    private final String engineName;
    private final String targetLanguage;
    private final String modelTargetLanguage;
    private final String inputLanguage;
    private final String remoteApiUrl;
    private final String remoteModel;
    private final String remoteApiKey;
    private final RemoteApiFormat remoteApiFormat;
    private final boolean disableReasoning;
    private final long cpuMask;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean drainQueued = new AtomicBoolean(false);
    private final Object requestLock = new Object();
    private final ExactTranslationCache remoteResultCache;
    private final Supplier<RemoteTranslationEngine> remoteEngineFactory;

    private volatile QwenTranslationEngine engine;
    private volatile MarianTranslationEngine marianEngine;
    private volatile BergamotTranslationEngine bergamotEngine;
    private volatile RemoteTranslationEngine remoteEngine;
    private long latestRequestId;
    private long completedRequestId;
    private String latestSource = "";
    private String latestPrompt = "";
    private boolean latestStable;
    private long inFlightRequestId;
    private boolean inFlightStable;
    private long supersededDraftRequestId = -1L;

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
        this.inputLanguage = "auto";
        this.remoteApiUrl = "";
        this.remoteModel = "";
        this.remoteApiKey = "";
        this.remoteApiFormat = RemoteApiFormat.ANTHROPIC_MESSAGES;
        this.disableReasoning = true;
        this.cpuMask = CpuCoreSelection.sanitize(cpuMask,
                CpuCoreSelection.defaultMask(
                        CpuCoreSelection.ROLE_TRANSLATION, this.engineName));
        this.listener = listener;
        this.remoteResultCache = new ExactTranslationCache(REMOTE_RESULT_CACHE_ENTRIES);
        this.remoteEngineFactory = null;
    }

    public RealtimeTranslationController(String apiUrl, String model, String apiKey,
                                          RemoteApiFormat apiFormat,
                                          String inputLanguage, String targetLanguage,
                                          Listener listener) {
        this(apiUrl, model, apiKey, apiFormat, true, inputLanguage, targetLanguage, listener,
                new ExactTranslationCache(REMOTE_RESULT_CACHE_ENTRIES));
    }

    public RealtimeTranslationController(String apiUrl, String model, String apiKey,
                                         RemoteApiFormat apiFormat, boolean disableReasoning,
                                         String inputLanguage, String targetLanguage,
                                         Listener listener) {
        this(apiUrl, model, apiKey, apiFormat, disableReasoning, inputLanguage,
                targetLanguage, listener, new ExactTranslationCache(REMOTE_RESULT_CACHE_ENTRIES));
    }

    RealtimeTranslationController(String apiUrl, String model, String apiKey,
                                  RemoteApiFormat apiFormat,
                                  String inputLanguage, String targetLanguage,
                                  Listener listener, ExactTranslationCache remoteResultCache) {
        this(apiUrl, model, apiKey, apiFormat, true, inputLanguage, targetLanguage,
                listener, remoteResultCache);
    }

    RealtimeTranslationController(String apiUrl, String model, String apiKey,
                                  RemoteApiFormat apiFormat, boolean disableReasoning,
                                  String inputLanguage, String targetLanguage,
                                  Listener listener, ExactTranslationCache remoteResultCache) {
        this(apiUrl, model, apiKey, apiFormat, disableReasoning, inputLanguage,
                targetLanguage, listener, remoteResultCache, null);
    }

    RealtimeTranslationController(String apiUrl, String model, String apiKey,
                                  RemoteApiFormat apiFormat, boolean disableReasoning,
                                  String inputLanguage, String targetLanguage,
                                  Listener listener, ExactTranslationCache remoteResultCache,
                                  Supplier<RemoteTranslationEngine> remoteEngineFactory) {
        this.modelDirectory = null;
        this.modelFile = null;
        this.engineName = "anthropic-remote";
        this.targetLanguage = targetLanguage == null ? "" : targetLanguage;
        this.modelTargetLanguage = "";
        this.inputLanguage = inputLanguage == null ? "auto" : inputLanguage;
        this.remoteApiUrl = apiUrl == null ? "" : apiUrl.trim();
        this.remoteModel = model == null ? "" : model.trim();
        this.remoteApiKey = apiKey == null ? "" : apiKey.trim();
        this.remoteApiFormat = apiFormat == null
                ? RemoteApiFormat.ANTHROPIC_MESSAGES : apiFormat;
        this.disableReasoning = disableReasoning;
        this.cpuMask = 0L;
        this.listener = listener;
        this.remoteResultCache = remoteResultCache == null
                ? new ExactTranslationCache(REMOTE_RESULT_CACHE_ENTRIES) : remoteResultCache;
        this.remoteEngineFactory = remoteEngineFactory == null
                ? () -> new RemoteTranslationEngine(remoteApiUrl, remoteModel, remoteApiKey,
                        remoteApiFormat, disableReasoning) : remoteEngineFactory;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        worker.execute(() -> {
            try {
                if (isRemote()) {
                    listener.onStatus("正在连接远程翻译…");
                    RemoteTranslationEngine opened = remoteEngineFactory.get();
                    synchronized (requestLock) {
                        if (!running.get()) {
                            opened.close();
                            return;
                        }
                        remoteEngine = opened;
                    }
                } else if (isQwen()) {
                    Log.d(TAG, "cpu_cores=" + CpuCoreSelection.coreList(cpuMask)
                            + " threads=" + CpuCoreSelection.threadCount(cpuMask));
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
            } catch (OutOfMemoryError error) {
                failAndStop(FailurePhase.INIT, error);
            } catch (LinkageError error) {
                failAndStop(FailurePhase.INIT, error);
            } catch (Exception error) {
                failAndStop(FailurePhase.INIT, error);
            }
        });
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean uses(File directory, File file, String engine, String language,
                        long requestedCpuMask) {
        return !isRemote() && modelDirectory.equals(directory) && modelFile.equals(file)
                && engineName.equalsIgnoreCase(engine) && targetLanguage.equals(language)
                && cpuMask == CpuCoreSelection.sanitize(requestedCpuMask,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, engineName));
    }

    public boolean usesRemote(String apiUrl, String model, String apiKey,
                              RemoteApiFormat apiFormat,
                              String sourceLanguage, String language) {
        return usesRemote(apiUrl, model, apiKey, apiFormat, true, sourceLanguage, language);
    }

    public boolean usesRemote(String apiUrl, String model, String apiKey,
                              RemoteApiFormat apiFormat, boolean disableReasoning,
                              String sourceLanguage, String language) {
        return isRemote()
                && remoteApiUrl.equals(apiUrl == null ? "" : apiUrl.trim())
                && remoteModel.equals(model == null ? "" : model.trim())
                && remoteApiKey.equals(apiKey == null ? "" : apiKey.trim())
                && remoteApiFormat == (apiFormat == null
                ? RemoteApiFormat.ANTHROPIC_MESSAGES : apiFormat)
                && this.disableReasoning == disableReasoning
                && inputLanguage.equals(sourceLanguage == null ? "auto" : sourceLanguage)
                && targetLanguage.equals(language == null ? "" : language);
    }

    public long submit(String source) {
        return submit(source, source, false);
    }

    public long submit(String displaySource, String prompt) {
        return submit(displaySource, prompt, false);
    }

    public long submit(String displaySource, String prompt, boolean stable) {
        if (!running.get() || displaySource == null || displaySource.trim().isEmpty()
                || prompt == null || prompt.trim().isEmpty()) {
            return -1L;
        }
        long requestId;
        String normalizedSource = displaySource.trim();
        String normalizedPrompt = prompt.trim();
        synchronized (requestLock) {
            if (!running.get()) {
                return -1L;
            }
            latestSource = normalizedSource;
            latestPrompt = normalizedPrompt;
            latestStable = stable;
            requestId = ++latestRequestId;
        }
        DiagnosticTrace.translationRequest(requestId, normalizedSource, normalizedPrompt);
        scheduleDrain();
        return requestId;
    }

    /**
     * A stable subtitle arrived while a draft is in flight: mark the draft superseded
     * and abort it if possible. The draft then settles via onTranslationSuperseded
     * without touching failure counters, the circuit, or the UI's committed text.
     */
    public void supersedeInFlightDraft() {
        RemoteTranslationEngine remoteToCancel = null;
        MarianTranslationEngine marianToCancel = null;
        synchronized (requestLock) {
            long candidate = inFlightRequestId > 0L ? inFlightRequestId : latestRequestId;
            if (candidate <= 0L || candidate <= completedRequestId) {
                return;
            }
            boolean candidateStable = inFlightRequestId > 0L ? inFlightStable : latestStable;
            if (candidateStable) {
                return;
            }
            supersededDraftRequestId = candidate;
            if (inFlightRequestId > 0L) {
                remoteToCancel = remoteEngine;
                marianToCancel = marianEngine;
            }
        }
        if (remoteToCancel != null) {
            remoteToCancel.cancelActiveRequest();
        }
        if (marianToCancel != null) {
            marianToCancel.cancel();
        }
    }

    public boolean supportsContext() {
        if (isRemote()) {
            return true;
        }
        QwenTranslationEngine active = engine;
        return active != null && active.supportsContext();
    }

    public boolean allowsDraftSubmissions() {
        return isRemote() || marianEngine != null;
    }

    private void scheduleDrain() {
        if (!running.get() || (engine == null && marianEngine == null
                && bergamotEngine == null && remoteEngine == null)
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
                        final boolean stable;
                        final boolean supersededAtPickup;
                        synchronized (requestLock) {
                            if (latestRequestId <= completedRequestId) {
                                break;
                            }
                            requestId = latestRequestId;
                            source = latestSource;
                            prompt = latestPrompt;
                            stable = latestStable;
                            supersededAtPickup = requestId == supersededDraftRequestId;
                            if (supersededAtPickup) {
                                // Superseded before it started: settle without executing.
                                completedRequestId = Math.max(completedRequestId, requestId);
                                inFlightRequestId = 0L;
                            } else {
                                inFlightRequestId = requestId;
                                inFlightStable = stable;
                            }
                        }
                        if (supersededAtPickup) {
                            Log.d(TAG, "skip superseded draft request=" + requestId);
                            listener.onTranslationSuperseded(requestId);
                            continue;
                        }
                        listener.onStatus("正在翻译…");
                        String translation;
                        if (remoteEngine != null) {
                            String cached = remoteResultCache.get(prompt);
                            if (cached != null) {
                                translation = cached;
                                Log.d(TAG, "remote result_cache=hit hits="
                                        + remoteResultCache.hitCount() + " misses="
                                        + remoteResultCache.missCount() + " entries="
                                        + remoteResultCache.size());
                            } else {
                                RemoteTranslationEngine activeRemote = remoteEngine;
                                RemoteTranslationEngine.Result result =
                                        activeRemote.translateWithMetrics(prompt, inputLanguage,
                                        targetLanguage, partial -> {
                                            boolean isLatestPartial;
                                            synchronized (requestLock) {
                                                isLatestPartial = requestId == latestRequestId
                                                        && requestId != supersededDraftRequestId;
                                            }
                                            if (isLatestPartial && running.get()) {
                                                listener.onTranslationPartial(
                                                        requestId, source, partial);
                                            }
                                        }, () -> {
                                            synchronized (requestLock) {
                                                return !running.get()
                                                        || requestId == supersededDraftRequestId;
                                            }
                                        });
                                translation = result.text;
                                remoteResultCache.put(prompt, translation);
                                Log.d(TAG, "remote result_cache=miss hits="
                                        + remoteResultCache.hitCount() + " misses="
                                        + remoteResultCache.missCount() + " entries="
                                        + remoteResultCache.size()
                                        + " provider_input_tokens=" + result.inputTokens
                                        + " provider_cached_input_tokens="
                                        + result.cachedInputTokens
                                        + " provider_output_tokens=" + result.outputTokens
                                        + " headers_ms=" + result.headersMs
                                        + " first_delta_ms=" + result.firstDeltaMs
                                        + " stream_ms=" + result.streamMs
                                        + " total_ms=" + result.totalMs
                                        + " delta_count=" + result.deltaCount
                                        + " input_chars=" + result.inputCharacters
                                        + " output_chars=" + result.outputCharacters);
                            }
                        } else if (engine != null) {
                            QwenTranslationEngine.Result result =
                                    engine.translateWithMetrics(prompt, targetLanguage);
                            if (result.capHit) {
                                throw new QwenTranslationEngine.OutputTruncatedException(
                                        result.generationBudget);
                            }
                            translation = result.text;
                            float tokensPerSecond = result.totalMs <= 0 ? 0f
                                    : result.tokens * 1000f / result.totalMs;
                            float decodeTokensPerSecond = result.decodeMs <= 0 ? 0f
                                    : result.tokens * 1000f / result.decodeMs;
                            Log.d(TAG, "gguf total_ms=" + result.totalMs
                                    + " prompt_ms=" + result.promptMs
                                    + " decode_ms=" + result.decodeMs
                                    + " tokens=" + result.tokens
                                    + " budget=" + result.generationBudget
                                    + " eos=" + result.eosReached
                                    + " cap_hit=" + result.capHit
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
                            MarianTranslationEngine.Result result = marianEngine.translate(prompt,
                                    () -> {
                                        synchronized (requestLock) {
                                            return !running.get()
                                                    || requestId == supersededDraftRequestId;
                                        }
                                    });
                            if (result.capHit) {
                                throw new MarianTranslationEngine.OutputTruncatedException(
                                        result.generationBudget);
                            }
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
                                    + " budget=" + result.generationBudget
                                    + " eos=" + result.eosReached
                                    + " cap_hit=" + result.capHit
                                    + " output_tps=" + tokensPerSecond
                                    + " decoder_tps=" + decoderTokensPerSecond);
                        }
                        boolean isLatest;
                        boolean superseded;
                        synchronized (requestLock) {
                            completedRequestId = Math.max(completedRequestId, requestId);
                            isLatest = requestId == latestRequestId;
                            superseded = requestId == supersededDraftRequestId;
                            inFlightRequestId = 0L;
                        }
                        if (superseded) {
                            Log.d(TAG, "discard superseded draft result request=" + requestId);
                            listener.onTranslationSuperseded(requestId);
                        } else if (isLatest && running.get()) {
                            if (translation.isEmpty()) {
                                listener.onFailure(new Failure(FailurePhase.OUTPUT,
                                        FailureKind.EMPTY_OUTPUT, true, requestId, source,
                                        "翻译模型返回了空结果"));
                            } else if (!UnicodeText.hasWordContent(translation)) {
                                // Punctuation/symbol-only output is never a usable caption;
                                // bounded retry, then a visible error instead of a silent drop.
                                listener.onFailure(new Failure(FailurePhase.OUTPUT,
                                        FailureKind.EMPTY_OUTPUT, true, requestId, source,
                                        "翻译模型返回了无效结果"));
                            } else {
                                DiagnosticTrace.translationResult(
                                        requestId, source, translation);
                                listener.onTranslation(requestId, source, translation);
                                listener.onStatus("翻译就绪");
                            }
                        }
                    }
                } catch (OutOfMemoryError error) {
                    failAndStop(FailurePhase.INFERENCE, error);
                } catch (LinkageError error) {
                    failAndStop(FailurePhase.INFERENCE, error);
                } catch (Exception error) {
                    long requestId;
                    boolean superseded;
                    synchronized (requestLock) {
                        requestId = inFlightRequestId > 0L ? inFlightRequestId : latestRequestId;
                        superseded = requestId == supersededDraftRequestId;
                        if (superseded) {
                            completedRequestId = Math.max(completedRequestId, requestId);
                        }
                        inFlightRequestId = 0L;
                    }
                    if (superseded) {
                        // A superseded draft was aborted on purpose; it is neither a
                        // failure nor a reason to tear the controller down.
                        Log.d(TAG, "superseded draft aborted request=" + requestId);
                        listener.onTranslationSuperseded(requestId);
                    } else {
                        failAndStop(FailurePhase.INFERENCE, error);
                    }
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

    private void failAndStop(FailurePhase phase, Throwable error) {
        final long requestId;
        final String source;
        synchronized (requestLock) {
            if (!running.getAndSet(false)) {
                return;
            }
            // Terminating the controller also terminates its newest accepted request.
            // Stop accepting submissions before taking this snapshot so none can be stranded.
            requestId = latestRequestId;
            source = latestSource;
            completedRequestId = Math.max(completedRequestId, requestId);
            inFlightRequestId = 0L;
        }
        try {
            listener.onFailure(failure(phase, error, requestId, source, remoteApiKey));
        } finally {
            closeEngine();
            worker.shutdown();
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
        RemoteTranslationEngine remote;
        synchronized (requestLock) {
            remote = remoteEngine;
            remoteEngine = null;
        }
        if (remote != null) {
            remote.close();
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
        RemoteTranslationEngine remote = remoteEngine;
        remoteEngine = null;
        if (remote != null) {
            remote.close();
        }
    }

    private boolean isRemote() {
        return "anthropic-remote".equalsIgnoreCase(engineName);
    }

    private boolean isQwen() {
        return "llama.cpp".equalsIgnoreCase(engineName)
                && modelFile.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".gguf");
    }

    private boolean isBergamot() {
        return "bergamot".equalsIgnoreCase(engineName)
                && modelFile.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".yml");
    }

    static Failure failure(FailurePhase phase, Throwable error,
                           long requestId, String source, String... secrets) {
        String message = RemoteErrorSanitizer.redact(conciseError(error), secrets);
        FailureKind kind;
        boolean retryable;
        FailurePhase resolvedPhase = phase;
        if (error instanceof MarianTranslationEngine.OutputTruncatedException
                || error instanceof QwenTranslationEngine.OutputTruncatedException
                || error instanceof RemoteTranslationEngine.OutputTruncatedException) {
            resolvedPhase = FailurePhase.OUTPUT;
            kind = FailureKind.OUTPUT_TRUNCATED;
            retryable = false;
        } else if (error instanceof OutOfMemoryError) {
            kind = FailureKind.OUT_OF_MEMORY;
            retryable = false;
        } else if (error instanceof LinkageError) {
            kind = FailureKind.RUNTIME_UNAVAILABLE;
            retryable = false;
        } else if (error instanceof RemoteTranslationEngine.RemoteApiException
                && ((RemoteTranslationEngine.RemoteApiException) error).statusCode >= 400
                && ((RemoteTranslationEngine.RemoteApiException) error).statusCode < 500
                && ((RemoteTranslationEngine.RemoteApiException) error).statusCode != 408
                && ((RemoteTranslationEngine.RemoteApiException) error).statusCode != 429) {
            kind = FailureKind.CONFIGURATION;
            retryable = false;
        } else if (error instanceof java.util.concurrent.CancellationException
                || error instanceof InterruptedException
                || message.contains("取消") || message.contains("中断")) {
            kind = FailureKind.CANCELLED;
            retryable = false;
        } else if (message.contains("另一个 Qwen") || message.contains("正在使用模型")) {
            kind = FailureKind.RESOURCE_BUSY;
            retryable = true;
        } else if (error instanceof IllegalArgumentException
                || message.contains("不可用") || message.contains("不支持")
                || message.contains("仅支持") || message.contains("缺少 ONNX 输出")) {
            kind = phase == FailurePhase.INIT
                    ? FailureKind.CONFIGURATION : FailureKind.RUNTIME_UNAVAILABLE;
            retryable = false;
        } else {
            kind = FailureKind.TRANSIENT_RUNTIME;
            retryable = true;
        }
        return new Failure(resolvedPhase, kind, retryable, requestId, source, message);
    }

    private static String conciseError(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message.trim();
    }
}
