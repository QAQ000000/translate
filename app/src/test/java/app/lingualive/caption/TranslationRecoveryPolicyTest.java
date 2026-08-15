package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

public final class TranslationRecoveryPolicyTest {
    @Test
    public void controllerBackoffIsBounded() {
        assertEquals(1_000L, TranslationRecoveryPolicy.backoffMs(1));
        assertEquals(2_000L, TranslationRecoveryPolicy.backoffMs(2));
        assertEquals(4_000L, TranslationRecoveryPolicy.backoffMs(3));
        assertEquals(8_000L, TranslationRecoveryPolicy.backoffMs(4));
        assertEquals(30_000L, TranslationRecoveryPolicy.backoffMs(5));
        assertEquals(30_000L, TranslationRecoveryPolicy.backoffMs(20));
    }

    @Test
    public void onlyStableRequestsWithinBudgetAreRetried() {
        TranslationRequestQueue.Request stable = new TranslationRequestQueue.Request(
                "stable", true, true, 10L, "key", 0);
        TranslationRequestQueue.Request exhausted = new TranslationRequestQueue.Request(
                "stable", true, true, 10L, "key", 3);
        TranslationRequestQueue.Request draft = new TranslationRequestQueue.Request(
                "draft", false, false, 10L, "", 0);
        RealtimeTranslationController.Failure transientFailure =
                new RealtimeTranslationController.Failure(
                        RealtimeTranslationController.FailurePhase.INFERENCE,
                        RealtimeTranslationController.FailureKind.TRANSIENT_RUNTIME,
                        true, 1L, "source", "runtime");

        assertTrue(TranslationRecoveryPolicy.shouldRetryRequest(stable, transientFailure));
        assertFalse(TranslationRecoveryPolicy.shouldRetryRequest(exhausted, transientFailure));
        assertFalse(TranslationRecoveryPolicy.shouldRetryRequest(draft, transientFailure));
    }

    @Test
    public void permanentFailureAndOomOpenCircuitImmediately() {
        RealtimeTranslationController.Failure permanent =
                new RealtimeTranslationController.Failure(
                        RealtimeTranslationController.FailurePhase.INIT,
                        RealtimeTranslationController.FailureKind.CONFIGURATION,
                        false, 0L, "", "bad model");
        RealtimeTranslationController.Failure transientFailure =
                new RealtimeTranslationController.Failure(
                        RealtimeTranslationController.FailurePhase.INFERENCE,
                        RealtimeTranslationController.FailureKind.TRANSIENT_RUNTIME,
                        true, 1L, "source", "runtime");

        assertTrue(TranslationRecoveryPolicy.shouldOpenCircuit(1, permanent));
        assertFalse(TranslationRecoveryPolicy.shouldOpenCircuit(1, transientFailure));
        assertTrue(TranslationRecoveryPolicy.shouldOpenCircuit(5, transientFailure));
    }

    @Test
    public void truncatedOutputIsNotRetriedOrTreatedAsPermanentConfigurationFailure() {
        TranslationRequestQueue.Request stable = new TranslationRequestQueue.Request(
                "stable", true, true, 10L, "key", 0);
        RealtimeTranslationController.Failure failure =
                RealtimeTranslationController.failure(
                        RealtimeTranslationController.FailurePhase.INFERENCE,
                        new MarianTranslationEngine.OutputTruncatedException(96),
                        7L, "stable");

        assertEquals(RealtimeTranslationController.FailurePhase.OUTPUT, failure.phase);
        assertEquals(RealtimeTranslationController.FailureKind.OUTPUT_TRUNCATED, failure.kind);
        assertFalse(failure.retryable);
        assertFalse(TranslationRecoveryPolicy.shouldRetryRequest(stable, failure));
        assertFalse(TranslationRecoveryPolicy.shouldOpenCircuit(1, failure));
    }

    @Test
    public void nativeLinkageFailureIsPermanentRuntimeUnavailable() {
        RealtimeTranslationController.Failure failure =
                RealtimeTranslationController.failure(
                        RealtimeTranslationController.FailurePhase.INIT,
                        new UnsatisfiedLinkError("missing native symbol"), 0L, "");

        assertEquals(RealtimeTranslationController.FailureKind.RUNTIME_UNAVAILABLE,
                failure.kind);
        assertFalse(failure.retryable);
        assertTrue(TranslationRecoveryPolicy.shouldOpenCircuit(1, failure));
    }
}
