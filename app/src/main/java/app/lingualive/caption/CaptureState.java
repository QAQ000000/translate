package app.lingualive.caption;

/** One immutable read of the desired capture session and its published runtime status. */
public final class CaptureState {
    public static final String RUNTIME_STOPPED = "stopped";
    public static final String RUNTIME_STARTING = "starting";
    public static final String RUNTIME_RUNNING = "running";
    public static final String RUNTIME_ERROR = "error";

    public final long generation;
    public final boolean desired;
    public final String runtimeState;
    public final String runtimeMessage;

    CaptureState(long generation, boolean desired, String runtimeState, String runtimeMessage) {
        this.generation = generation;
        this.desired = desired;
        this.runtimeState = runtimeState;
        this.runtimeMessage = runtimeMessage;
    }

    /** Permission results and start commands must still belong to the desired session. */
    public boolean acceptsStart(long requestedGeneration) {
        return desired && requestedGeneration >= 0L && requestedGeneration == generation;
    }
}
