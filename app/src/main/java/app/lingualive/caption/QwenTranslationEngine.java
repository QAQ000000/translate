package app.lingualive.caption;

import java.io.File;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Thin lifecycle wrapper around the arm64 llama.cpp GGUF translation runtime. */
public final class QwenTranslationEngine implements AutoCloseable {
    private static final int DEFAULT_CONTEXT_TOKENS = 512;
    private static final int MINIMUM_GENERATION_TOKENS = 24;
    private static final int MAXIMUM_GENERATION_TOKENS = 64;
    private static final int GENERATION_TOKEN_MARGIN = 12;
    private static final Semaphore MODEL_LEASE = new Semaphore(1, true);
    private static final String NATIVE_LOAD_ERROR;

    static {
        String error = "";
        try {
            System.loadLibrary("lingualive_llm");
        } catch (Throwable throwable) {
            String message = throwable.getMessage();
            error = message == null || message.trim().isEmpty()
                    ? throwable.getClass().getSimpleName() : message.trim();
        }
        NATIVE_LOAD_ERROR = error;
    }

    private volatile long handle;
    private volatile boolean closeRequested;
    private final boolean contextSupported;
    private boolean ownsModelLease;
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private final ReentrantLock translationLock = new ReentrantLock();

    public QwenTranslationEngine(File modelFile) {
        this(modelFile, null,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp"));
    }

    QwenTranslationEngine(File modelFile, BooleanSupplier cancellationRequested) {
        this(modelFile, cancellationRequested,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp"));
    }

    public QwenTranslationEngine(File modelFile, long cpuMask) {
        this(modelFile, null, cpuMask);
    }

    QwenTranslationEngine(File modelFile, BooleanSupplier cancellationRequested, long cpuMask) {
        if (!isNativeRuntimeAvailable()) {
            throw new IllegalStateException("Qwen 原生运行时不可用：" + NATIVE_LOAD_ERROR);
        }
        if (modelFile == null || !modelFile.isFile() || modelFile.length() <= 0) {
            throw new IllegalArgumentException("翻译模型文件不可用");
        }
        long selectedMask = CpuCoreSelection.sanitize(cpuMask,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp"));
        CpuCoreSelection.applyToCurrentThread(selectedMask);
        acquireModelLease(cancellationRequested);
        try {
            handle = nativeOpen(modelFile.getAbsolutePath(), DEFAULT_CONTEXT_TOKENS,
                    CpuCoreSelection.threadCount(selectedMask));
            if (handle == 0L) {
                throw new IllegalStateException("无法加载 GGUF 翻译模型：" + nativeLastError());
            }
            contextSupported = nativeSupportsContext(handle);
        } catch (RuntimeException | Error error) {
            releaseModelLease();
            throw error;
        }
    }

    public static boolean isNativeRuntimeAvailable() {
        return NATIVE_LOAD_ERROR.isEmpty();
    }

    public static String nativeRuntimeError() {
        return NATIVE_LOAD_ERROR;
    }

    public boolean supportsContext() {
        return contextSupported;
    }

    public String translate(String source, String targetLanguage) {
        return translateWithMetrics(source, targetLanguage).text;
    }

    public Result translateWithMetrics(String source, String targetLanguage) {
        translationLock.lock();
        lifecycleLock.readLock().lock();
        try {
            if (handle == 0L || closeRequested) {
                throw new IllegalStateException("翻译模型已关闭");
            }
            String normalizedSource = source == null ? "" : source.trim();
            if (normalizedSource.isEmpty()) {
                return new Result("", 0L, 0, 0L, 0L, 0, true);
            }
            // A caption segment is intentionally bounded so malformed ASR output cannot consume the context.
            if (normalizedSource.length() > 300) {
                int end = 300;
                if (Character.isHighSurrogate(normalizedSource.charAt(end - 1))
                        && Character.isLowSurrogate(normalizedSource.charAt(end))) {
                    end--;
                }
                normalizedSource = normalizedSource.substring(0, end);
            }
            String target = targetLanguage == null || targetLanguage.trim().isEmpty()
                    ? "zh-CN" : targetLanguage.trim();
            int generationBudget = generationTokenBudget(normalizedSource);
            String translated = nativeTranslate(handle, normalizedSource, target,
                    generationBudget);
            int nativeBudget = nativeLastGenerationBudget(handle);
            return new Result(translated == null ? "" : translated.trim(),
                    nativeLastDurationMs(handle), nativeLastTokens(handle),
                    nativeLastPromptDurationMs(handle), nativeLastDecodeDurationMs(handle),
                    nativeBudget > 0 ? nativeBudget : generationBudget,
                    nativeLastEosReached(handle));
        } finally {
            lifecycleLock.readLock().unlock();
            translationLock.unlock();
        }
    }

    static int generationTokenBudget(String source) {
        if (source == null || source.isEmpty()) {
            return MINIMUM_GENERATION_TOKENS;
        }
        int codePoints = source.codePointCount(0, source.length());
        return Math.max(MINIMUM_GENERATION_TOKENS,
                Math.min(MAXIMUM_GENERATION_TOKENS, codePoints + GENERATION_TOKEN_MARGIN));
    }

    public void cancel() {
        closeRequested = true;
        lifecycleLock.readLock().lock();
        try {
            long activeHandle = handle;
            if (activeHandle != 0L) {
                nativeCancel(activeHandle);
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    @Override
    public void close() {
        closeRequested = true;
        lifecycleLock.writeLock().lock();
        try {
            long activeHandle = handle;
            handle = 0L;
            if (activeHandle != 0L) {
                nativeCancel(activeHandle);
                nativeClose(activeHandle);
            }
            releaseModelLease();
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    private void acquireModelLease(BooleanSupplier cancellationRequested) {
        if (cancellationRequested == null) {
            if (!MODEL_LEASE.tryAcquire()) {
                throw new IllegalStateException("另一个 Qwen 翻译任务正在使用模型");
            }
            ownsModelLease = true;
            return;
        }
        try {
            while (!cancellationRequested.getAsBoolean()) {
                if (MODEL_LEASE.tryAcquire(100, TimeUnit.MILLISECONDS)) {
                    if (cancellationRequested.getAsBoolean()) {
                        MODEL_LEASE.release();
                        throw new CancellationException("翻译模型加载已取消");
                    }
                    ownsModelLease = true;
                    return;
                }
            }
            throw new CancellationException("翻译模型加载已取消");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new CancellationException("翻译模型加载已中断");
        }
    }

    private synchronized void releaseModelLease() {
        if (ownsModelLease) {
            ownsModelLease = false;
            MODEL_LEASE.release();
        }
    }

    private static native long nativeOpen(String modelPath, int contextTokens, int threads);

    private static native String nativeTranslate(long handle, String source, String targetLanguage,
                                                 int generationTokens);

    private static native long nativeLastDurationMs(long handle);

    private static native int nativeLastTokens(long handle);

    private static native int nativeLastGenerationBudget(long handle);

    private static native boolean nativeLastEosReached(long handle);

    private static native long nativeLastPromptDurationMs(long handle);

    private static native long nativeLastDecodeDurationMs(long handle);

    private static native boolean nativeSupportsContext(long handle);

    private static native void nativeCancel(long handle);

    private static native void nativeClose(long handle);

    private static native String nativeLastError();

    public static final class Result {
        public final String text;
        public final long totalMs;
        public final int tokens;
        public final long promptMs;
        public final long decodeMs;
        public final int generationBudget;
        public final boolean eosReached;
        public final boolean capHit;

        Result(String text, long totalMs, int tokens, long promptMs, long decodeMs,
               int generationBudget, boolean eosReached) {
            this.text = text;
            this.totalMs = totalMs;
            this.tokens = tokens;
            this.promptMs = promptMs;
            this.decodeMs = decodeMs;
            this.generationBudget = generationBudget;
            this.eosReached = eosReached;
            this.capHit = !eosReached && generationBudget > 0 && tokens >= generationBudget;
        }
    }

    /** The model exhausted its generation budget without an end-of-generation token. */
    public static final class OutputTruncatedException extends RuntimeException {
        OutputTruncatedException(int generationBudget) {
            super("Qwen 翻译达到生成长度上限（" + generationBudget + " token），结果不完整");
        }
    }
}
