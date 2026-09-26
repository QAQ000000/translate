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

    @Test
    public void cancellationBeforePublicationDoesNotTerminateNewRun() {
        MarianTranslationEngine.RunGuard guard = new MarianTranslationEngine.RunGuard();
        AtomicInteger terminated = new AtomicInteger();
        guard.cancel();
        guard.publish(terminated::incrementAndGet);
        assertEquals(0, terminated.get());
        guard.release(() -> { });
        guard.cancel();
        assertEquals(0, terminated.get());
    }

    @Test
    public void cancellationWaitsUntilNativeReleaseCompletes() throws Exception {
        MarianTranslationEngine.RunGuard guard = new MarianTranslationEngine.RunGuard();
        CountDownLatch releasing = new CountDownLatch(1);
        CountDownLatch finishRelease = new CountDownLatch(1);
        AtomicInteger cancelled = new AtomicInteger();
        guard.publish(cancelled::incrementAndGet);
        Thread release = new Thread(() -> guard.release(() -> {
            releasing.countDown();
            try {
                finishRelease.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        Thread cancel = new Thread(guard::cancel);
        try {
            release.start();
            assertTrue(releasing.await(1, TimeUnit.SECONDS));
            cancel.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (cancel.getState() != Thread.State.BLOCKED
                    && System.nanoTime() < deadline) {
                Thread.sleep(1L);
            }
            assertEquals(Thread.State.BLOCKED, cancel.getState());
            assertEquals(0, cancelled.get());
        } finally {
            finishRelease.countDown();
            release.join(1_000L);
            cancel.join(1_000L);
        }
        assertFalse(release.isAlive());
        assertFalse(cancel.isAlive());
        assertEquals(0, cancelled.get());
    }
}
