package app.lingualive.caption;

/** Immutable identity carried with every streaming ASR update. */
final class RecognitionEvent {
    final long sessionId;
    final int segmentId;
    final long sequence;
    final String text;
    final boolean stable;
    final boolean endpoint;

    RecognitionEvent(long sessionId, int segmentId, long sequence, String text,
                     boolean stable, boolean endpoint) {
        this.sessionId = sessionId;
        this.segmentId = segmentId;
        this.sequence = sequence;
        this.text = text == null ? "" : text;
        this.stable = stable;
        this.endpoint = endpoint;
    }

    String key() {
        return sessionId + ":" + segmentId + ":" + sequence;
    }
}
