package app.lingualive.caption;

import android.util.Log;

/** Opt-in text traces. Unlike timing logs, subtitle text is never logged while disabled. */
final class DiagnosticTrace {
    static final String ASR_TEXT_TAG = "LinguaLive.ASR.Text";
    static final String TRANSLATION_TEXT_TAG = "LinguaLive.Translation.Text";
    static final String PARTIAL_SLOT_TAG = "LinguaLive.PartialSlot";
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
        Log.e(TRANSLATION_TEXT_TAG, translationFailureSummary(failure));
    }

    static String translationFailureSummary(RealtimeTranslationController.Failure failure) {
        // Redact before escaping/truncating so raw header values never reach diagnostic logs.
        return "request_id=" + failure.requestId
                + " event=error"
                + " phase=" + failure.phase
                + " kind=" + failure.kind
                + " retryable=" + failure.retryable
                + " source=\"" + escaped(failure.source) + "\""
                + " message=\"" + escaped(RemoteErrorSanitizer.redact(failure.message)) + "\"";
    }

    static void droppedStableTranslations(TranslationRequestQueue.DroppedStableSummary summary) {
        if (!enabled || summary == null || summary.count == 0) {
            return;
        }
        Log.w(TRANSLATION_TEXT_TAG, "event=drop_stable reason=bounded_backlog"
                + " count=" + summary.count
                + " first=\"" + escaped(summary.firstText) + "\""
                + " last=\"" + escaped(summary.lastText) + "\"");
    }

    /**
     * Coalescing counters for one recognition session. {@code coalesced} counts partials that were
     * replaced before rendering, {@code staleRejected} counts partials dropped because a newer
     * stable had already been accepted, and {@code pending}/{@code drainScheduled} expose any
     * leftover state so a stop can be checked for a clean slot.
     */
    static void partialSlotSummary(String scope, long offered, long coalesced, long applied,
                                   long staleRejected, boolean pending, boolean drainScheduled) {
        if (!enabled) {
            return;
        }
        Log.d(PARTIAL_SLOT_TAG, "scope=" + scope
                + " event=summary"
                + " offered=" + offered
                + " coalesced=" + coalesced
                + " applied=" + applied
                + " stale_rejected=" + staleRejected
                + " pending=" + pending
                + " drain_scheduled=" + drainScheduled);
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
