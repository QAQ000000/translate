package app.lingualive.caption;

/** Explains why a streaming recognition segment became final. */
enum EndpointReason {
    NONE,
    SILENCE,
    MAX_DURATION,
    MODEL,
    STOP;

    boolean isSemanticBoundary() {
        return this == SILENCE || this == MODEL;
    }
}
