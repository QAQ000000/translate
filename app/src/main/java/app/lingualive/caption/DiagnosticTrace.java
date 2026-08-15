package app.lingualive.caption;

import android.util.Log;

/** Opt-in text traces. Unlike timing logs, subtitle text is never logged while disabled. */
final class DiagnosticTrace {
    static final String ASR_TEXT_TAG = "LinguaLive.ASR.Text";
    static final String TRANSLATION_TEXT_TAG = "LinguaLive.Translation.Text";
    private static final int MAXIMUM_TEXT_LENGTH = 3_000;

    private static volatile boolean enabled;

    private DiagnosticTrace() {
    }

    static void setEnabled(boolean value) {
        enabled = value;
    }

    static void asrEvent(RecognitionEvent event) {
        if (!enabled || event == null) {
            return;
        }
        String state = event.stable ? (event.endpoint ? "final" : "stable") : "partial";
        Log.d(ASR_TEXT_TAG, "session=" + event.sessionId
                + " segment=" + event.segmentId
                + " sequence=" + event.sequence
                + " state=" + state
                + " endpoint=" + event.endpoint
                + " endpoint_reason=" + event.endpointReason
                + " draft_translation_ready=" + event.draftTranslationReady
                + " text=\"" + escaped(event.text) + "\"");
    }

    static void asrResolved(String eventKey, EndpointReason reason, String text) {
        if (!enabled) {
            return;
        }
        Log.d(ASR_TEXT_TAG, "event=resolved_final"
                + " key=" + escaped(eventKey)
                + " endpoint_reason=" + reason
                + " text=\"" + escaped(text) + "\"");
    }

    static void translationRequest(long requestId, String source, String prompt) {
        if (!enabled) {
            return;
        }
        Log.d(TRANSLATION_TEXT_TAG, "request_id=" + requestId
                + " event=request"
                + " source=\"" + escaped(source) + "\""
                + " prompt=\"" + escaped(prompt) + "\"");
    }

    static void translationResult(long requestId, String source, String translation) {
        if (!enabled) {
            return;
        }
        Log.d(TRANSLATION_TEXT_TAG, "request_id=" + requestId
                + " event=result"
                + " source=\"" + escaped(source) + "\""
                + " translation=\"" + escaped(translation) + "\"");
    }

    static void translationApplied(long requestId, boolean stable, boolean superseded,
                                   String translation) {
        if (!enabled) {
            return;
        }
        Log.d(TRANSLATION_TEXT_TAG, "request_id=" + requestId
                + " event=applied"
                + " stable=" + stable
                + " superseded=" + superseded
                + " translation=\"" + escaped(translation) + "\"");
    }

    static void translationFailure(RealtimeTranslationController.Failure failure) {
        if (!enabled || failure == null) {
            return;
        }
        Log.e(TRANSLATION_TEXT_TAG, "request_id=" + failure.requestId
                + " event=error"
                + " phase=" + failure.phase
                + " kind=" + failure.kind
                + " retryable=" + failure.retryable
                + " source=\"" + escaped(failure.source) + "\""
                + " message=\"" + escaped(failure.message) + "\"");
    }

    static String escaped(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String normalized = value.replace("\\", "\\\\")
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\t", "\\t")
                .replace("\"", "\\\"");
        if (normalized.length() <= MAXIMUM_TEXT_LENGTH) {
            return normalized;
        }
        int end = UnicodeText.safeEnd(normalized, MAXIMUM_TEXT_LENGTH);
        return normalized.substring(0, end) + "...[truncated]";
    }
}
