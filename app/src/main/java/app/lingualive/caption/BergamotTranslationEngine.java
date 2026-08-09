package app.lingualive.caption;

import java.io.File;

/** JNI wrapper for a persistent Bergamot model with an optional pivot stage. */
public final class BergamotTranslationEngine implements AutoCloseable {
    static {
        System.loadLibrary("lingualive_bergamot");
    }

    private long handle;

    public BergamotTranslationEngine(File configFile) {
        this(configFile, CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_TRANSLATION, "bergamot"));
    }

    public BergamotTranslationEngine(File configFile, long cpuMask) {
        if (configFile == null || !configFile.isFile() || configFile.length() == 0) {
            throw new IllegalArgumentException("Bergamot config.yml 文件不可用");
        }
        CpuCoreSelection.applyToCurrentThread(CpuCoreSelection.sanitize(cpuMask,
                CpuCoreSelection.defaultMask(
                        CpuCoreSelection.ROLE_TRANSLATION, "bergamot")));
        File secondaryConfig = null;
        File stageDirectory = configFile.getParentFile();
        if (stageDirectory != null && "stage1".equals(stageDirectory.getName())) {
            File bundleDirectory = stageDirectory.getParentFile();
            File candidate = bundleDirectory == null ? null
                    : new File(bundleDirectory, "stage2/config.yml");
            if (candidate != null && candidate.isFile() && candidate.length() > 0) {
                secondaryConfig = candidate;
            }
        }
        handle = nativeOpen(configFile.getAbsolutePath(), secondaryConfig == null
                ? null : secondaryConfig.getAbsolutePath());
        if (handle == 0) {
            throw new IllegalStateException("无法加载 Bergamot 翻译模型");
        }
    }

    public synchronized Result translate(String source) {
        ensureOpen();
        String normalized = source == null ? "" : source.trim();
        if (normalized.isEmpty()) {
            return new Result("", 0L, 0);
        }
        String text = nativeTranslate(handle, normalized);
        return new Result(text == null ? "" : text.trim(),
                nativeLastDurationMs(handle), nativeLastTokens(handle));
    }

    public void cancel() {
        long active = handle;
        if (active != 0) {
            nativeCancel(active);
        }
    }

    @Override
    public synchronized void close() {
        long active = handle;
        handle = 0;
        if (active != 0) {
            nativeClose(active);
        }
    }

    private void ensureOpen() {
        if (handle == 0) {
            throw new IllegalStateException("Bergamot 翻译引擎已关闭");
        }
    }

    private static native long nativeOpen(String configPath, String secondaryConfigPath);

    private static native String nativeTranslate(long handle, String source);

    private static native long nativeLastDurationMs(long handle);

    private static native int nativeLastTokens(long handle);

    private static native void nativeCancel(long handle);

    private static native void nativeClose(long handle);

    public static final class Result {
        public final String text;
        public final long totalMs;
        public final int tokens;

        private Result(String text, long totalMs, int tokens) {
            this.text = text;
            this.totalMs = totalMs;
            this.tokens = tokens;
        }
    }
}
