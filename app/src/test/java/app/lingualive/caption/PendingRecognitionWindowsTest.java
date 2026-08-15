package app.lingualive.caption;

import org.junit.Test;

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

    private static RealtimeRecognitionController.RecognitionWindow window(
            int segmentId, boolean finalCorrection, boolean endpoint, long submittedAt) {
        return new RealtimeRecognitionController.RecognitionWindow(new short[]{1}, segmentId,
                0L, finalCorrection, endpoint,
                endpoint ? EndpointReason.SILENCE : EndpointReason.NONE, submittedAt);
    }
}
