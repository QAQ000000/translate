package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PendingCaptureStartTest {
    @Test
    public void recreatedMicrophoneRequestKeepsItsSessionAndCanAdvanceToProjection() {
        PendingCaptureStart restored = new PendingCaptureStart();
        restored.restore(PendingCaptureStart.MICROPHONE, 7L, state(7L, true));

        assertTrue(restored.isWaitingFor(PendingCaptureStart.MICROPHONE));
        assertTrue(restored.isCurrent(state(7L, true)));
        assertTrue(restored.waitForMediaProjection());
        assertTrue(restored.isWaitingFor(PendingCaptureStart.MEDIA_PROJECTION));
        assertEquals(7L, restored.consume());
    }

    @Test
    public void recreatedProjectionRequestDoesNotLaunchAnotherPermissionDialog() {
        PendingCaptureStart restored = new PendingCaptureStart();
        restored.restore(PendingCaptureStart.MEDIA_PROJECTION, 7L, state(7L, true));

        assertFalse(restored.isWaitingFor(PendingCaptureStart.MICROPHONE));
        assertTrue(restored.isCurrent(state(7L, true)));
        assertFalse(restored.waitForMediaProjection());
        assertEquals(7L, restored.consume());
        assertFalse(restored.isCurrent(state(7L, true)));
        assertEquals(-1L, restored.consume());
    }

    @Test
    public void recreatedOverlayRequestSurvivesBeforeCaptureIsRequested() {
        PendingCaptureStart restored = new PendingCaptureStart();
        restored.restore(PendingCaptureStart.OVERLAY, -1L, state(0L, false));

        assertTrue(restored.isWaitingFor(PendingCaptureStart.OVERLAY));
        assertFalse(restored.isCurrent(state(0L, false)));
        restored.clear();
        restored.begin(1L);
        assertTrue(restored.isCurrent(state(1L, true)));
    }

    @Test
    public void staleOrStoppedRequestsAreNotRestored() {
        for (int stage : new int[]{PendingCaptureStart.MICROPHONE,
                PendingCaptureStart.MEDIA_PROJECTION}) {
            PendingCaptureStart restored = new PendingCaptureStart();
            restored.restore(stage, 7L, state(8L, true));
            assertTrue(restored.isWaitingFor(PendingCaptureStart.NONE));
            restored.restore(stage, 7L, state(7L, false));
            assertTrue(restored.isWaitingFor(PendingCaptureStart.NONE));
        }
    }

    @Test
    public void changedSessionRejectsLatePermissionResults() {
        PendingCaptureStart pending = new PendingCaptureStart();
        pending.begin(7L);
        pending.waitForMediaProjection();

        assertFalse(pending.isCurrent(state(8L, true)));
        assertFalse(pending.isCurrent(state(7L, false)));
        pending.clear();
        assertFalse(pending.isWaitingFor(PendingCaptureStart.MEDIA_PROJECTION));
        assertEquals(-1L, pending.consume());
    }

    private static CaptureState state(long generation, boolean desired) {
        return new CaptureState(generation, desired, CaptureState.RUNTIME_STARTING, "");
    }
}
