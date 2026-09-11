package app.lingualive.caption;

/**
 * Decides whether recognized text may still be offered to the translation queue.
 *
 * <p>Two independent stops:</p>
 * <ul>
 *   <li>Permanent failure (HTTP 4xx, invalid configuration): production stops until the
 *   user saves a new configuration. ASR source text keeps displaying regardless.</li>
 *   <li>Overload: production pauses while the queue holds a backlog and resumes once the
 *   queue has fully drained, instead of growing without bound.</li>
 * </ul>
 */
final class TranslationProductionControl {

    private boolean permanentlyStopped;
    private boolean overloadPaused;

    boolean isPermanentlyStopped() {
        return permanentlyStopped;
    }

    boolean isOverloadPaused() {
        return overloadPaused;
    }

    /**
     * Returns true when a recognized event may enter the translation queue.
     * A paused overload resumes as soon as the queue has fully drained.
     */
    boolean shouldProduce(boolean queueHasPending) {
        if (permanentlyStopped) {
            return false;
        }
        if (overloadPaused) {
            if (queueHasPending) {
                return false;
            }
            overloadPaused = false;
        }
        return true;
    }

    /** A non-retryable failure opened the circuit until the configuration changes. */
    void onPermanentFailure() {
        permanentlyStopped = true;
        overloadPaused = false;
    }

    /** The queue reported overload; pause production until it drains. */
    void onOverload() {
        if (!permanentlyStopped) {
            overloadPaused = true;
        }
    }

    /** The user saved a new translation configuration or translation restarted. */
    void onConfigurationChanged() {
        permanentlyStopped = false;
        overloadPaused = false;
    }
}
