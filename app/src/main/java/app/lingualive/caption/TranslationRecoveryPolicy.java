package app.lingualive.caption;

/** Bounded retry decisions for the local translation controller. */
final class TranslationRecoveryPolicy {
    static final int MAXIMUM_REQUEST_ATTEMPTS = 3;
    static final int MAXIMUM_CONTROLLER_FAILURES = 5;
    static final long CIRCUIT_OPEN_MS = 60_000L;
    private static final long[] BACKOFF_MS = {1_000L, 2_000L, 4_000L, 8_000L, 30_000L};

    private TranslationRecoveryPolicy() {
    }

    static long backoffMs(int consecutiveFailures) {
        int index = Math.max(0, Math.min(BACKOFF_MS.length - 1,
                consecutiveFailures - 1));
        return BACKOFF_MS[index];
    }

    static boolean shouldRetryRequest(TranslationRequestQueue.Request request,
                                      RealtimeTranslationController.Failure failure) {
        return request != null && request.stable
                && failure != null && failure.retryable
                && request.attemptCount < MAXIMUM_REQUEST_ATTEMPTS;
    }

    static boolean shouldOpenCircuit(int consecutiveFailures,
                                     RealtimeTranslationController.Failure failure) {
        if (failure != null
                && failure.kind == RealtimeTranslationController.FailureKind.OUTPUT_TRUNCATED) {
            return false;
        }
        return failure == null || !failure.retryable
                || failure.kind == RealtimeTranslationController.FailureKind.OUT_OF_MEMORY
                || consecutiveFailures >= MAXIMUM_CONTROLLER_FAILURES;
    }
}
