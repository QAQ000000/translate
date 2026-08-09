package app.lingualive.caption;

import java.io.File;

/** JNI lifecycle wrapper for the official SentencePiece runtime. */
final class SentencePieceTokenizer implements AutoCloseable {
    static {
        System.loadLibrary("lingualive_llm");
    }

    private long handle;

    SentencePieceTokenizer(File modelFile) {
        if (modelFile == null || !modelFile.isFile() || modelFile.length() <= 0) {
            throw new IllegalArgumentException("SentencePiece 模型文件不可用");
        }
        handle = nativeOpen(modelFile.getAbsolutePath());
        if (handle == 0L) {
            throw new IllegalStateException("无法加载 SentencePiece tokenizer");
        }
    }

    synchronized String[] encodePieces(String text) {
        ensureOpen();
        String[] result = nativeEncodePieces(handle, text == null ? "" : text);
        return result == null ? new String[0] : result;
    }

    synchronized String decodePieces(String[] pieces) {
        ensureOpen();
        String result = nativeDecode(handle, pieces == null ? new String[0] : pieces);
        return result == null ? "" : result;
    }

    private void ensureOpen() {
        if (handle == 0L) {
            throw new IllegalStateException("SentencePiece tokenizer 已关闭");
        }
    }

    @Override
    public synchronized void close() {
        long active = handle;
        handle = 0L;
        if (active != 0L) {
            nativeClose(active);
        }
    }

    private static native long nativeOpen(String modelPath);

    private static native String[] nativeEncodePieces(long handle, String text);

    private static native String nativeDecode(long handle, String[] pieces);

    private static native void nativeClose(long handle);
}
