package app.lingualive.caption;

import org.junit.Test;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PendingRecognitionWindowsTest {
    @Test
    public void busyInferenceDropsOnlySameSegmentPartials() {
        assertTrue(RealtimeRecognitionController.shouldDropBusyPartial(
                false, true, 7, 7));
        assertFalse(RealtimeRecognitionController.shouldDropBusyPartial(
                false, true, 8, 7));
        assertFalse(RealtimeRecognitionController.shouldDropBusyPartial(
                true, true, 7, 7));
        assertFalse(RealtimeRecognitionController.shouldDropBusyPartial(
                false, false, 7, 7));
    }

    @Test
    public void keepsOnlyTheLatestQueuedPartial() throws Exception {
        RealtimeRecognitionController.PendingRecognitionWindows queue =
                new RealtimeRecognitionController.PendingRecognitionWindows(3);

        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.ACCEPTED,
                queue.offer(window(1, false, false, 1L)));
        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.REPLACED,
                queue.offer(window(1, false, false, 2L)));

        RealtimeRecognitionController.RecognitionWindow result = queue.poll(0L);
        assertEquals(2L, result.submittedAt);
        assertTrue(queue.isEmpty());
    }

    @Test
    public void endpointReplacesQueuedWindowsFromItsSegmentAndRunsFirst() throws Exception {
        RealtimeRecognitionController.PendingRecognitionWindows queue =
                new RealtimeRecognitionController.PendingRecognitionWindows(3);
        queue.offer(window(7, false, false, 1L));
        queue.offer(window(7, true, false, 2L));
        queue.offer(window(8, false, false, 3L));

        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.REPLACED,
                queue.offer(window(7, true, true, 4L)));

        RealtimeRecognitionController.RecognitionWindow endpoint = queue.poll(0L);
        assertTrue(endpoint.endpoint);
        assertEquals(7, endpoint.segmentId);
        RealtimeRecognitionController.RecognitionWindow next = queue.poll(0L);
        assertFalse(next.endpoint);
        assertEquals(8, next.segmentId);
        assertTrue(queue.isEmpty());
    }

    @Test
    public void endpointsKeepFirstInFirstOutOrderAheadOfPartials() throws Exception {
        RealtimeRecognitionController.PendingRecognitionWindows queue =
                new RealtimeRecognitionController.PendingRecognitionWindows(3);
        queue.offer(window(9, true, true, 1L));
        queue.offer(window(11, false, false, 2L));
        queue.offer(window(10, true, true, 3L));

        assertEquals(9, queue.poll(0L).segmentId);
        assertEquals(10, queue.poll(0L).segmentId);
        assertEquals(11, queue.poll(0L).segmentId);
    }

    @Test
    public void criticalWindowsCanTemporarilyExceedCapacityWithoutDroppingEndpoint()
            throws Exception {
        RealtimeRecognitionController.PendingRecognitionWindows queue =
                new RealtimeRecognitionController.PendingRecognitionWindows(2);

        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.ACCEPTED,
                queue.offer(window(1, true, true, 1L)));
        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.ACCEPTED,
                queue.offer(window(2, true, true, 2L)));
        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.DEFERRED,
                queue.offer(window(3, true, true, 3L)));

        assertEquals(1, queue.poll(0L).segmentId);
        assertEquals(2, queue.poll(0L).segmentId);
        assertEquals(3, queue.poll(0L).segmentId);
    }

    @Test
    public void criticalOverflowRemainsBounded() {
        RealtimeRecognitionController.PendingRecognitionWindows queue =
                new RealtimeRecognitionController.PendingRecognitionWindows(2);
        for (int segment = 1; segment <= 6; segment++) {
            RealtimeRecognitionController.PendingRecognitionWindows.OfferResult result =
                    queue.offer(window(segment, true, true, segment));
            assertTrue(result == RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.ACCEPTED
                    || result == RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.DEFERRED);
        }
        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.OVERLOADED,
                queue.offer(window(7, true, true, 7L)));
    }

    @Test
    public void fullCriticalQueueAcceptsEndpointAfterInferenceMakesRoom() throws Exception {
        RealtimeRecognitionController.PendingRecognitionWindows queue =
                new RealtimeRecognitionController.PendingRecognitionWindows(2);
        for (int segment = 1; segment <= 6; segment++) {
            queue.offer(window(segment, true, true, segment));
        }
        AtomicReference<RealtimeRecognitionController.PendingRecognitionWindows.OfferResult> result =
                new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread producer = new Thread(() -> {
            try {
                result.set(queue.offerWithWait(window(7, true, true, 7L), 500L));
            } catch (InterruptedException error) {
                failure.set(error);
            }
        });
        producer.start();
        Thread.sleep(30L);
        assertEquals(1, queue.poll(0L).segmentId);
        producer.join(1_000L);

        assertFalse(producer.isAlive());
        assertTrue(failure.get() == null);
        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.DEFERRED,
                result.get());
        assertEquals(6, queue.size());
        for (int segment = 2; segment <= 7; segment++) {
            assertEquals(segment, queue.poll(0L).segmentId);
        }
    }

    @Test
    public void fullCriticalQueueStillTimesOutWithoutLosingAnEndpoint() throws Exception {
        RealtimeRecognitionController.PendingRecognitionWindows queue =
                new RealtimeRecognitionController.PendingRecognitionWindows(2);
        for (int segment = 1; segment <= 6; segment++) {
            queue.offer(window(segment, true, true, segment));
        }

        assertEquals(RealtimeRecognitionController.PendingRecognitionWindows.OfferResult.OVERLOADED,
                queue.offerWithWait(window(7, true, true, 7L), 20L));
        assertEquals(6, queue.size());
        assertEquals(99L, queue.oldestEndpointWaitMs(100L));
        for (int segment = 1; segment <= 6; segment++) {
            assertEquals(segment, queue.poll(0L).segmentId);
        }
    }

    @Test
    public void engineLeaseAcquisitionCanStopWithoutWaitingForTimeout() throws Exception {
        Semaphore unavailable = new Semaphore(0);

        assertFalse(RealtimeRecognitionController.tryAcquireEngineLease(
                unavailable, () -> false, 1_000L));
    }

    @Test
    public void engineLeaseAcquisitionHasABoundedDeadline() throws Exception {
        Semaphore unavailable = new Semaphore(0);

        try {
            RealtimeRecognitionController.tryAcquireEngineLease(
                    unavailable, () -> true, 20L);
            throw new AssertionError("Expected lease timeout");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("上一个会话占用"));
        }
    }

    @Test
    public void availableEngineLeaseIsAcquired() throws Exception {
        Semaphore available = new Semaphore(1);

        assertTrue(RealtimeRecognitionController.tryAcquireEngineLease(
                available, () -> true, 100L));
        assertEquals(0, available.availablePermits());
    }

    @Test
    public void gracefulStopSubmitsOnlyAnActiveAudioSegment() {
        assertTrue(RealtimeRecognitionController.shouldSubmitStopEndpoint(
                true, true, true, true, 1));
        assertFalse(RealtimeRecognitionController.shouldSubmitStopEndpoint(
                false, true, true, true, 1));
        assertFalse(RealtimeRecognitionController.shouldSubmitStopEndpoint(
                true, true, false, true, 1));
        assertFalse(RealtimeRecognitionController.shouldSubmitStopEndpoint(
                true, true, true, false, 1));
        assertFalse(RealtimeRecognitionController.shouldSubmitStopEndpoint(
                true, true, true, true, 0));
    }

    private static RealtimeRecognitionController.RecognitionWindow window(
            int segmentId, boolean finalCorrection, boolean endpoint, long submittedAt) {
        return new RealtimeRecognitionController.RecognitionWindow(new short[]{1}, segmentId,
                0L, finalCorrection, endpoint,
                endpoint ? EndpointReason.SILENCE : EndpointReason.NONE, submittedAt);
    }
}
