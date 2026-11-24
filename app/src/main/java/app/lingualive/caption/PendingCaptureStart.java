package app.lingualive.caption;

/** Permission progress and session identity; never retains a MediaProjection token. */
final class PendingCaptureStart {
    static final int NONE = 0;
    static final int OVERLAY = 1;
    static final int MICROPHONE = 2;
    static final int MEDIA_PROJECTION = 3;

    private int stage = NONE;
    private long generation = -1L;

    void begin(long captureGeneration) {
        stage = MICROPHONE;
        generation = captureGeneration;
    }

    void waitForOverlay() {
        clear();
        stage = OVERLAY;
    }

    boolean waitForMediaProjection() {
        if (stage == MEDIA_PROJECTION) {
            return false;
        }
        stage = MEDIA_PROJECTION;
        return true;
    }

    boolean isWaitingFor(int permissionStage) {
        return stage == permissionStage;
    }

    boolean isCurrent(CaptureState current) {
        return (stage == MICROPHONE || stage == MEDIA_PROJECTION)
                && current.acceptsStart(generation);
    }

    void restore(int savedStage, long savedGeneration, CaptureState current) {
        clear();
        if (savedStage == OVERLAY && !current.desired) {
            stage = OVERLAY;
        } else if ((savedStage == MICROPHONE || savedStage == MEDIA_PROJECTION)
                && current.acceptsStart(savedGeneration)) {
            stage = savedStage;
            generation = savedGeneration;
        }
    }

    long consume() {
        long captureGeneration = generation;
        clear();
        return captureGeneration;
    }

    void clear() {
        stage = NONE;
        generation = -1L;
    }

    int stage() {
        return stage;
    }

    long generation() {
        return generation;
    }
}
