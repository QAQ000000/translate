package app.lingualive.caption;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MarianRunGuardTest {
    @Test
    public void nativeReleaseWaitsForCancellationToFinish() throws Exception {
        MarianTranslationEngine.RunGuard guard = new MarianTranslationEngine.RunGuard();
        CountDownLatch cancelling = new CountDownLatch(1);
        CountDownLatch finishCancel = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        guard.publish(() -> {
            cancelling.countDown();
            try {
                finishCancel.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Thread cancel = new Thread(guard::cancel);
        Thread release = new Thread(() -> guard.release(released::countDown));
        try {
            cancel.start();
            assertTrue(cancelling.await(1, TimeUnit.SECONDS));
            release.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (release.getState() != Thread.State.BLOCKED
                    && released.getCount() != 0 && System.nanoTime() < deadline) {
                Thread.sleep(1L);
            }
            assertEquals(Thread.State.BLOCKED, release.getState());
            assertEquals(1L, released.getCount());
        } finally {
            finishCancel.countDown();
            cancel.join(1_000L);
            release.join(1_000L);
        }
        assertFalse(cancel.isAlive());
        assertFalse(release.isAlive());
        assertEquals(0L, released.getCount());
    }

    @Test
    public void lateCancellationNeverTouchesReleasedHandleOrPoisonsNextRun() {
        MarianTranslationEngine.RunGuard guard = new MarianTranslationEngine.RunGuard();
        AtomicInteger first = new AtomicInteger();
        AtomicInteger next = new AtomicInteger();
        guard.publish(first::incrementAndGet);
        guard.cancel();
        guard.release(() -> { });
        guard.cancel();
        assertEquals(1, first.get());

        guard.publish(next::incrementAndGet);
        assertEquals(0, next.get());
        guard.cancel();
        assertEquals(1, next.get());
        guard.release(() -> { });
    }
}
