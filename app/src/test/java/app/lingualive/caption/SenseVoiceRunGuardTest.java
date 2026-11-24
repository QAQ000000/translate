package app.lingualive.caption;

import org.junit.Test;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class SenseVoiceRunGuardTest {
    @Test
    public void nativeReleaseWaitsUntilCancellationHasFinishedUsingTheHandle() throws Exception {
        SenseVoiceEngine.RunGuard guard = new SenseVoiceEngine.RunGuard();
        CountDownLatch cancelling = new CountDownLatch(1);
        CountDownLatch finishCancel = new CountDownLatch(1);
        AtomicBoolean released = new AtomicBoolean();
        guard.publish(() -> {
            cancelling.countDown();
            await(finishCancel);
        });
        Thread cancel = new Thread(guard::cancel);
        Thread release = new Thread(() -> guard.release(() -> released.set(true)));
        try {
            cancel.start();
            assertTrue(cancelling.await(1, TimeUnit.SECONDS));
            release.start();
            awaitBlocked(release);
            assertFalse(released.get());
        } finally {
            finishCancel.countDown();
            cancel.join(1_000L);
            release.join(1_000L);
        }
        assertFalse(cancel.isAlive());
        assertFalse(release.isAlive());
        assertTrue(released.get());
    }

    @Test
    public void cancellationCannotUseAHandleWhoseReleaseHasStarted() throws Exception {
        SenseVoiceEngine.RunGuard guard = new SenseVoiceEngine.RunGuard();
        CountDownLatch releasing = new CountDownLatch(1);
        CountDownLatch finishRelease = new CountDownLatch(1);
        AtomicInteger terminated = new AtomicInteger();
        guard.publish(terminated::incrementAndGet);
        Thread release = new Thread(() -> guard.release(() -> {
            releasing.countDown();
            await(finishRelease);
        }));
        Thread cancel = new Thread(guard::cancel);
        try {
            release.start();
            assertTrue(releasing.await(1, TimeUnit.SECONDS));
            cancel.start();
            awaitBlocked(cancel);
            assertEquals(0, terminated.get());
        } finally {
            finishRelease.countDown();
            release.join(1_000L);
            cancel.join(1_000L);
        }
        assertFalse(release.isAlive());
        assertFalse(cancel.isAlive());
        assertEquals(0, terminated.get());
        assertCancelled(guard);
    }

    @Test
    public void cancellationBeforePublicationPreventsInferenceAndStillAllowsCleanup() {
        SenseVoiceEngine.RunGuard guard = new SenseVoiceEngine.RunGuard();
        AtomicInteger terminated = new AtomicInteger();
        AtomicBoolean released = new AtomicBoolean();
        guard.cancel();
        try {
            guard.publish(terminated::incrementAndGet);
            fail("A cancelled session must not publish another native run");
        } catch (CancellationException expected) {
            // transcribe's finally must also cover a rejected publication.
        } finally {
            guard.release(() -> released.set(true));
        }
        assertEquals(0, terminated.get());
        assertTrue(released.get());
        assertCancelled(guard);
    }

    @Test
    public void cancellationDuringInputPreparationTerminatesOptionsAndPreventsRun() {
        SenseVoiceEngine.RunGuard guard = new SenseVoiceEngine.RunGuard();
        AtomicInteger terminated = new AtomicInteger();
        AtomicInteger runs = new AtomicInteger();
        guard.publish(terminated::incrementAndGet);
        guard.cancel();
        try {
            guard.checkCancelled();
            runs.incrementAndGet();
            fail("Input preparation must recheck cancellation before native inference");
        } catch (CancellationException expected) {
        } finally {
            guard.release(() -> { });
        }
        guard.cancel();
        assertEquals(1, terminated.get());
        assertEquals(0, runs.get());
        assertCancelled(guard);
    }

    @Test
    public void uncancelledSessionCanRunSeveralWindowsAndNeverRetainsReleasedOptions() {
        SenseVoiceEngine.RunGuard guard = new SenseVoiceEngine.RunGuard();
        AtomicInteger released = new AtomicInteger();
        AtomicInteger terminated = new AtomicInteger();
        for (int window = 0; window < 3; window++) {
            guard.checkCancelled();
            guard.publish(terminated::incrementAndGet);
            guard.release(released::incrementAndGet);
        }
        guard.cancel();
        assertEquals(3, released.get());
        assertEquals(0, terminated.get());
    }

    private static void assertCancelled(SenseVoiceEngine.RunGuard guard) {
        try {
            guard.checkCancelled();
            fail("Cancellation must persist for the old engine session");
        } catch (CancellationException expected) {
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for test handoff");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private static void awaitBlocked(Thread thread) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (thread.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.sleep(1L);
        }
        assertEquals(Thread.State.BLOCKED, thread.getState());
    }
}
