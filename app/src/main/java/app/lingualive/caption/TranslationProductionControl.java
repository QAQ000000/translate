package app.lingualive.caption;

/**
 * Decides whether recognized text may still be offered to the translation queue.
 *
 * <p>Two independent stops:</p>
 * <ul>
 *   <li>Permanent failure (HTTP 4xx, invalid configuration): production stops until the
 *   user saves a new configuration. ASR source text keeps displaying regardless.</li>
 *   <li>Overload: replaceable drafts pause while the bounded stable queue catches up.</li>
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

    /** Confirmed source is admitted unless the current configuration cannot translate it. */
    boolean shouldProduceStable() {
        return !permanentlyStopped;
    }

    /** Replaceable drafts pause until the stable backlog has fully drained. */
    boolean shouldProduceDraft(boolean queueHasPending) {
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
