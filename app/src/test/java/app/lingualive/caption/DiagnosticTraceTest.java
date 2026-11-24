package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class DiagnosticTraceTest {
    @Test
    public void escapesTextIntoOneLogcatLine() {
        assertEquals("a\\n\\\"b\\\"\\\\c\\t",
                DiagnosticTrace.escaped("a\n\"b\"\\c\t"));
    }

    @Test
    public void truncationDoesNotSplitSurrogatePair() {
        String value = "a".repeat(2_999) + "\uD83D\uDE00" + "tail";
        String escaped = DiagnosticTrace.escaped(value);

        assertTrue(escaped.endsWith("...[truncated]"));
        String body = escaped.substring(0, escaped.length() - "...[truncated]".length());
        assertFalse(Character.isHighSurrogate(body.charAt(body.length() - 1)));
    }

    @Test
    public void translationFailureRedactsHeadersWhileRetainingSafeContext() {
        RealtimeTranslationController.Failure failure = new RealtimeTranslationController.Failure(
                RealtimeTranslationController.FailurePhase.INFERENCE,
                RealtimeTranslationController.FailureKind.CONFIGURATION,
                false, 42L, "字幕\n文本",
                "Request rejected\nAuthorization: Bearer synthetic-auth-value\n"
                        + "x-api-key: synthetic-header-value\nserver response body");

        String summary = DiagnosticTrace.translationFailureSummary(failure);

        assertTrue(summary.contains("request_id=42"));
        assertTrue(summary.contains("phase=INFERENCE kind=CONFIGURATION retryable=false"));
        assertTrue(summary.contains("source=\"字幕\\n文本\""));
        assertTrue(summary.contains("Request rejected"));
        assertTrue(summary.contains("server response body"));
        assertFalse(summary.contains("synthetic-auth-value"));
        assertFalse(summary.contains("synthetic-header-value"));
        assertFalse(summary.contains("\n"));
    }

    @Test
    public void translationFailureRedactsStandaloneBearerWithoutExplicitSecret() {
        RealtimeTranslationController.Failure failure = new RealtimeTranslationController.Failure(
                RealtimeTranslationController.FailurePhase.INFERENCE,
                RealtimeTranslationController.FailureKind.TRANSIENT_RUNTIME,
                true, 43L, "", "Upstream rejected Bearer synthetic-bearer-value");

        String summary = DiagnosticTrace.translationFailureSummary(failure);

        assertTrue(summary.contains("request_id=43"));
        assertTrue(summary.contains("Upstream rejected"));
        assertFalse(summary.contains("synthetic-bearer-value"));
    }

    @Test
    public void translationFailureRetainsOrdinaryErrorExplanation() {
        RealtimeTranslationController.Failure failure = new RealtimeTranslationController.Failure(
                RealtimeTranslationController.FailurePhase.INFERENCE,
                RealtimeTranslationController.FailureKind.TRANSIENT_RUNTIME,
                true, 44L, "", "HTTP 503: temporarily unavailable");

        assertTrue(DiagnosticTrace.translationFailureSummary(failure)
                .contains("message=\"HTTP 503: temporarily unavailable\""));
    }
}
