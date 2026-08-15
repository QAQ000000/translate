package app.lingualive.caption;

/** Immutable identity carried with every streaming ASR update. */
final class RecognitionEvent {
    final long sessionId;
    final int segmentId;
    final long sequence;
    final String text;
    final boolean stable;
    final boolean endpoint;
    final EndpointReason endpointReason;
    final boolean draftTranslationReady;

    RecognitionEvent(long sessionId, int segmentId, long sequence, String text,
                     boolean stable, boolean endpoint) {
        this(sessionId, segmentId, sequence, text, stable, endpoint,
                endpoint ? EndpointReason.SILENCE : EndpointReason.NONE, !stable);
    }

    RecognitionEvent(long sessionId, int segmentId, long sequence, String text,
                     boolean stable, boolean endpoint, EndpointReason endpointReason) {
        this(sessionId, segmentId, sequence, text, stable, endpoint, endpointReason, !stable);
    }

    RecognitionEvent(long sessionId, int segmentId, long sequence, String text,
                     boolean stable, boolean endpoint, EndpointReason endpointReason,
                     boolean draftTranslationReady) {
        this.sessionId = sessionId;
        this.segmentId = segmentId;
        this.sequence = sequence;
        this.text = text == null ? "" : text;
        this.stable = stable;
        this.endpoint = endpoint;
        this.endpointReason = endpointReason == null ? EndpointReason.NONE : endpointReason;
        this.draftTranslationReady = !stable && draftTranslationReady;
    }

    String key() {
        return sessionId + ":" + segmentId + ":" + sequence;
    }
}
