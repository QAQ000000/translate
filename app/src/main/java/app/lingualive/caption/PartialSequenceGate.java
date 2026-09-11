package app.lingualive.caption;

/**
 * Orders main-thread partial renders against the stable events that already reached the main
 * thread for the current recognition session.
 *
 * <p>A partial that was produced before an accepted stable must not repaint the subtitle after
 * that stable. The comparison is the composite {@code (sessionId, sequence)} pair emitted by
 * {@link RealtimeRecognitionController}, so a partial from a newer session is always accepted and
 * a late partial from an older session is always rejected.</p>
 */
final class PartialSequenceGate {
    private static final long NO_IDENTITY = Long.MIN_VALUE;

    private long sessionId = NO_IDENTITY;
    private long sequence = NO_IDENTITY;

    /** Records the newest stable that the main thread accepted, even when it repainted nothing. */
    void noteStable(long session, long seq) {
        if (isNewer(session, seq)) {
            sessionId = session;
            sequence = seq;
        }
    }

    /** Whether a partial produced at {@code (session, seq)} is newer than the accepted stable. */
    boolean accepts(long session, long seq) {
        return isNewer(session, seq);
    }

    /** Forgets the watermark; the next session starts without a stable history. */
    void reset() {
        sessionId = NO_IDENTITY;
        sequence = NO_IDENTITY;
    }

    private boolean isNewer(long session, long seq) {
        return session > sessionId || (session == sessionId && seq > sequence);
    }
}
