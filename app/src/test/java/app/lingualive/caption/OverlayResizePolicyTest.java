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

    @Test
    public void narrowMenuButtonCentersRemainClickableInsideBothBottomCornerTargets() {
        int height = 220;
        float buttonY = height - 38;
        assertEquals(OverlayResizePolicy.LEFT,
                OverlayResizePolicy.handleAt(160, height, 33.5f, buttonY, TARGET, false));
        assertEquals(OverlayResizePolicy.RIGHT,
                OverlayResizePolicy.handleAt(160, height, 126.5f, buttonY, TARGET, false));

        assertEquals(OverlayResizePolicy.NONE,
                OverlayResizePolicy.handleAt(160, height, 33.5f, buttonY, TARGET, false, true));
        assertEquals(OverlayResizePolicy.NONE,
                OverlayResizePolicy.handleAt(160, height, 126.5f, buttonY, TARGET, false, true));
    }

    @Test
    public void colorStripExcludesResizeWhileAnUncoveredBorderStillResizes() {
        assertEquals(OverlayResizePolicy.NONE,
                OverlayResizePolicy.handleAt(160, 280, 20, 242, TARGET, false, true));
        assertEquals(OverlayResizePolicy.NONE,
                OverlayResizePolicy.handleAt(160, 280, 140, 242, TARGET, false, true));
        assertEquals(OverlayResizePolicy.LEFT,
                OverlayResizePolicy.handleAt(160, 280, 8, 272, TARGET, false, false));
        assertEquals(OverlayResizePolicy.RIGHT,
                OverlayResizePolicy.handleAt(160, 280, 152, 272, TARGET, false, false));
    }
}
