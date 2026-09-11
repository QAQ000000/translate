package app.lingualive.caption;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * Coalesces a burst of replaceable values into a single pending drain.
 *
 * <p>Producers call {@link #offer} from any thread and overwrite the previous value; the consumer
 * takes the newest value on its own thread. At most one drain stays requested per burst, and a
 * value written while the consumer is applying the previous one is never lost: either the take
 * observes it, or the producer's successful {@code offer} requests another drain.</p>
 *
 * <p>Values must not be {@code null}.</p>
 */
final class LatestOnlySlot<T> {
    private final AtomicReference<T> latest = new AtomicReference<>();
    private final AtomicBoolean drainRequested = new AtomicBoolean();
    private final AtomicLong offeredCount = new AtomicLong();
    private final AtomicLong coalescedCount = new AtomicLong();

    /**
     * Publishes {@code value} as the newest pending value.
     *
     * @return {@code true} when the caller must schedule a drain, {@code false} when a drain is
     * already pending or running and will observe this value.
     */
    boolean offer(T value) {
        if (value == null) {
            throw new IllegalArgumentException("LatestOnlySlot rejects null values");
        }
        if (latest.getAndSet(value) != null) {
            coalescedCount.incrementAndGet();
        }
        offeredCount.incrementAndGet();
        return drainRequested.compareAndSet(false, true);
    }

    /**
     * Removes and returns the newest pending value, clearing the drain request so a following
     * {@link #offer} can schedule the next drain.
     */
    T take() {
        drainRequested.set(false);
        return latest.getAndSet(null);
    }

    /** Re-requests a drain when a value is still pending. Call after applying a taken value. */
    boolean requestDrainIfPending() {
        return latest.get() != null && drainRequested.compareAndSet(false, true);
    }

    /** Drops the pending value and any pending drain request, and resets the burst counters. */
    void clear() {
        latest.set(null);
        drainRequested.set(false);
        offeredCount.set(0L);
        coalescedCount.set(0L);
    }

    /**
     * Drops the pending value when it matches {@code predicate}, together with any pending drain
     * request, so a terminal event only invalidates its own request.
     *
     * <p>The drain request is released before the value is removed. A producer that publishes a
     * newer value in that window either requests its own drain or is picked up by the drain that
     * is already posted, so clearing a superseded partial can never strand the newest one.</p>
     *
     * @return {@code true} when the matching value was removed
     */
    boolean clearIf(Predicate<T> predicate) {
        T pending = latest.get();
        if (pending == null || !predicate.test(pending)) {
            return false;
        }
        drainRequested.set(false);
        return latest.compareAndSet(pending, null);
    }

    boolean hasPending() {
        return latest.get() != null;
    }

    boolean isDrainRequested() {
        return drainRequested.get();
    }

    /** Total values published since the last {@link #clear()}. */
    long offeredCount() {
        return offeredCount.get();
    }

    /** Values that replaced an older pending value instead of being rendered separately. */
    long coalescedCount() {
        return coalescedCount.get();
    }
}
