package app.lingualive.caption;

import java.util.function.LongSupplier;

/** Invalidates delayed ASR/translation drain callbacks when the capture session changes. */
final class CaptureStopGuard {
    private long sequence;
    private long generation = -1L;
    private boolean stopping;

    long begin(long captureGeneration) {
        generation = captureGeneration;
        stopping = true;
        return ++sequence;
    }

    boolean isStopping() {
        return stopping;
    }

    void cancel() {
        sequence++;
        generation = -1L;
        stopping = false;
    }

    Runnable guard(long token, LongSupplier currentGeneration, Runnable action) {
        return () -> {
            if (stopping && token == sequence && generation == currentGeneration.getAsLong()) {
                action.run();
            }
        };
    }
}
