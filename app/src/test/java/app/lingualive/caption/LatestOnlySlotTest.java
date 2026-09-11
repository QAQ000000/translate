package app.lingualive.caption;

import org.junit.Test;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class LatestOnlySlotTest {
    @Test
    public void successiveOffersRequestOnlyOneDrain() {
        LatestOnlySlot<String> slot = new LatestOnlySlot<>();

        assertTrue(slot.offer("first"));
        assertFalse(slot.offer("second"));
        assertFalse(slot.offer("third"));

        assertEquals("third", slot.take());
        assertFalse(slot.hasPending());
        assertFalse(slot.isDrainRequested());
    }

    @Test
    public void takeClearsThePendingRequest() {
        LatestOnlySlot<String> slot = new LatestOnlySlot<>();
        slot.offer("only");

        assertEquals("only", slot.take());
        assertNull(slot.take());
        assertTrue(slot.offer("next"));
    }

    @Test
    public void valueWrittenWhileApplyingOwnsTheNextDrain() {
        LatestOnlySlot<String> slot = new LatestOnlySlot<>();
        assertTrue(slot.offer("first"));
        assertEquals("first", slot.take());

        // The producer publishes while the consumer applies the value it just took. That offer
        // already owns the next drain, so the re-check finds the request in place and the newest
        // value is the one that renders.
        assertTrue(slot.offer("second"));
        assertFalse(slot.offer("third"));
        assertFalse(slot.requestDrainIfPending());
        assertEquals("third", slot.take());
        assertFalse(slot.hasPending());
        assertFalse(slot.isDrainRequested());
    }

    @Test
    public void clearDropsTheValueAndTheRequest() {
        LatestOnlySlot<String> slot = new LatestOnlySlot<>();
        slot.offer("stale");

        slot.clear();

        assertFalse(slot.hasPending());
        assertFalse(slot.isDrainRequested());
        assertTrue(slot.offer("fresh"));
    }

    @Test
    public void clearIfOnlyRemovesItsOwnRequest() {
        LatestOnlySlot<Long> slot = new LatestOnlySlot<>();
        slot.offer(7L);

        assertFalse(slot.clearIf(pending -> pending == 8L));
        assertTrue(slot.hasPending());
        assertTrue(slot.clearIf(pending -> pending == 7L));
        assertFalse(slot.hasPending());
        assertFalse(slot.isDrainRequested());
    }

    @Test
    public void countsOffersAndCoalescedReplacements() {
        LatestOnlySlot<String> slot = new LatestOnlySlot<>();

        assertTrue(slot.offer("first"));
        assertFalse(slot.offer("second"));
        assertFalse(slot.offer("third"));

        assertEquals(3L, slot.offeredCount());
        assertEquals(2L, slot.coalescedCount());

        assertEquals("third", slot.take());
        slot.offer("fourth");
        assertEquals(4L, slot.offeredCount());
        assertEquals(2L, slot.coalescedCount());

        slot.clear();
        assertEquals(0L, slot.offeredCount());
        assertEquals(0L, slot.coalescedCount());
    }

    /**
     * Mirrors the service protocol: the producer publishes and posts a drain only when asked, and
     * the consumer takes the newest value, then re-posts while a value is still pending.
     */
    @Test
    public void concurrentOffersNeverLoseTheNewestValue() throws Exception {
        LatestOnlySlot<Integer> slot = new LatestOnlySlot<>();
        BlockingQueue<Integer> applied = new LinkedBlockingQueue<>();
        BlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
        AtomicBoolean producerDone = new AtomicBoolean();
        AtomicInteger drainBudget = new AtomicInteger(200_000);
        int total = 20_000;

        Runnable drain = new Runnable() {
            @Override
            public void run() {
                Integer taken = slot.take();
                if (taken != null) {
                    applied.add(taken);
                }
                if (slot.requestDrainIfPending()) {
                    mainThread.add(this);
                }
            }
        };

        Thread producer = new Thread(() -> {
            for (int value = 1; value <= total; value++) {
                if (slot.offer(value)) {
                    mainThread.add(drain);
                }
            }
            producerDone.set(true);
        });
        producer.start();

        int previous = 0;
        int drained = 0;
        while (!producerDone.get() || !mainThread.isEmpty()) {
            Runnable next = mainThread.poll(5L, TimeUnit.MILLISECONDS);
            if (next == null) {
                continue;
            }
            next.run();
            Integer last = applied.poll();
            while (last != null) {
                assertTrue("applied values must stay in offer order", last > previous);
                previous = last;
                drained++;
                last = applied.poll();
            }
            assertTrue("drain must reach a fixed point", drainBudget.decrementAndGet() > 0);
        }
        producer.join();

        assertFalse(slot.hasPending());
        assertFalse(slot.isDrainRequested());
        assertEquals(total, previous);
        assertTrue(drained > 0);
    }
}
