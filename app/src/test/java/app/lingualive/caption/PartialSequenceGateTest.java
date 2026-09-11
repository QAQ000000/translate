package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class PartialSequenceGateTest {
    @Test
    public void acceptsEveryPartialBeforeTheFirstStable() {
        PartialSequenceGate gate = new PartialSequenceGate();

        assertTrue(gate.accepts(4L, 1L));
        assertTrue(gate.accepts(4L, 2L));
    }

    @Test
    public void acceptsOnlyPartialsNewerThanTheAcceptedStable() {
        PartialSequenceGate gate = new PartialSequenceGate();
        gate.noteStable(4L, 10L);

        assertTrue(gate.accepts(4L, 11L));
        assertFalse(gate.accepts(4L, 10L));
        assertFalse(gate.accepts(4L, 9L));
    }

    @Test
    public void acceptsAPartialFromANewerSessionAndRejectsAnOlderOne() {
        PartialSequenceGate gate = new PartialSequenceGate();
        gate.noteStable(4L, 10L);

        assertTrue(gate.accepts(5L, 1L));
        assertFalse(gate.accepts(3L, 99L));
    }

    @Test
    public void stableWatermarkOnlyMovesForward() {
        PartialSequenceGate gate = new PartialSequenceGate();
        gate.noteStable(4L, 10L);
        gate.noteStable(4L, 7L);

        assertFalse(gate.accepts(4L, 8L));
        assertTrue(gate.accepts(4L, 11L));
    }

    @Test
    public void resetAcceptsPartialsAgain() {
        PartialSequenceGate gate = new PartialSequenceGate();
        gate.noteStable(4L, 10L);

        gate.reset();

        assertTrue(gate.accepts(4L, 1L));
    }

    /**
     * The delayed drain must not repaint a partial that was produced before an already accepted
     * stable, which is the order the service guarantees when the stable runs first.
     */
    @Test
    public void coalescedPartialProducedBeforeAStableIsDropped() {
        LatestOnlySlot<Long> slot = new LatestOnlySlot<>();
        PartialSequenceGate gate = new PartialSequenceGate();
        assertTrue(slot.offer(4L));
        gate.noteStable(4L, 6L);

        Long pending = slot.take();

        assertNotNull(pending);
        assertFalse(gate.accepts(4L, pending));
    }
}
