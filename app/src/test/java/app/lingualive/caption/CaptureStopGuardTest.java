package app.lingualive.caption;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class CaptureStopGuardTest {
    @Test
    public void restartDuringRecognitionDrainRejectsDelayedCompletion() {
        CaptureStopGuard guard =
                new CaptureStopGuard();
        AtomicLong generation = new AtomicLong(2L);
        AtomicInteger stopped = new AtomicInteger();
        long token = guard.begin(2L);
        Runnable asrFinished = guard.guard(token, generation::get, stopped::incrementAndGet);
        assertTrue(guard.isStopping());
        guard.cancel();
        generation.set(3L);
        asrFinished.run();
        assertFalse(guard.isStopping());
        assertEquals(0, stopped.get());
    }

    @Test
    public void restartDuringTranslationDrainRejectsAlreadyScheduledPoll() {
        CaptureStopGuard guard =
                new CaptureStopGuard();
        ArrayDeque<Runnable> scheduled = new ArrayDeque<>();
        AtomicInteger stopped = new AtomicInteger();
        long token = guard.begin(2L);
        guard.guard(token, () -> 2L, () -> scheduled.add(
                guard.guard(token, () -> 2L, stopped::incrementAndGet))).run();
        guard.cancel();
        scheduled.remove().run();
        assertEquals(0, stopped.get());
    }

    @Test
    public void changedDesiredGenerationRejectsStopBeforeStartCommandArrives() {
        CaptureStopGuard guard =
                new CaptureStopGuard();
        AtomicInteger stopped = new AtomicInteger();
        long token = guard.begin(2L);
        guard.guard(token, () -> 3L, stopped::incrementAndGet).run();
        assertEquals(0, stopped.get());
    }

    @Test
    public void repeatedStopReplacesOldDrainAndCurrentStopCompletesOnce() {
        CaptureStopGuard guard =
                new CaptureStopGuard();
        AtomicInteger stopped = new AtomicInteger();
        long first = guard.begin(2L);
        Runnable obsolete = guard.guard(first, () -> 4L, stopped::incrementAndGet);
        long second = guard.begin(4L);
        Runnable current = guard.guard(second, () -> 4L, () -> {
            stopped.incrementAndGet();
            guard.cancel();
        });
        obsolete.run();
        current.run();
        current.run();
        assertEquals(1, stopped.get());
        assertFalse(guard.isStopping());
    }
}
