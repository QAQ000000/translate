package app.lingualive.caption;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class OverlayResizePolicyTest {
    private static final int TARGET = 48;

    @Test
    public void cornersResizeTwoAxes() {
        assertEquals(OverlayResizePolicy.LEFT | OverlayResizePolicy.TOP,
                OverlayResizePolicy.handleAt(320, 140, 8, 8, TARGET, true));
        assertEquals(OverlayResizePolicy.RIGHT | OverlayResizePolicy.BOTTOM,
                OverlayResizePolicy.handleAt(320, 140, 312, 132, TARGET, true));
    }

    @Test
    public void edgeHandlesUseFullTargetSquares() {
        assertEquals(OverlayResizePolicy.LEFT,
                OverlayResizePolicy.handleAt(320, 140, 10, 70, TARGET, true));
        assertEquals(OverlayResizePolicy.TOP,
                OverlayResizePolicy.handleAt(320, 140, 160, 10, TARGET, true));
    }

    @Test
    public void centerRemainsAvailableForDragging() {
        assertEquals(OverlayResizePolicy.NONE,
                OverlayResizePolicy.handleAt(320, 140, 120, 70, TARGET, true));
        assertEquals(OverlayResizePolicy.NONE,
                OverlayResizePolicy.handleAt(320, 84, 160, 42, TARGET, true));
    }

    @Test
    public void expandedMenuDisablesVerticalResize() {
        assertEquals(OverlayResizePolicy.NONE,
                OverlayResizePolicy.handleAt(320, 140, 160, 10, TARGET, false));
        assertEquals(OverlayResizePolicy.LEFT,
                OverlayResizePolicy.handleAt(320, 140, 10, 70, TARGET, false));
    }
}
