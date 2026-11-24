package app.lingualive.caption;

/** Maps 48dp edge and corner targets to overlay resize directions. */
final class OverlayResizePolicy {
    static final int NONE = 0;
    static final int LEFT = 1;
    static final int TOP = 1 << 1;
    static final int RIGHT = 1 << 2;
    static final int BOTTOM = 1 << 3;

    private OverlayResizePolicy() {
    }

    static int handleAt(int width, int height, float x, float y,
                        int targetSize, boolean allowVerticalResize) {
        return handleAt(width, height, x, y, targetSize, allowVerticalResize, false);
    }

    static int handleAt(int width, int height, float x, float y,
                        int targetSize, boolean allowVerticalResize, boolean controlsHit) {
        if (controlsHit || width <= 0 || height <= 0 || targetSize <= 0
                || x < 0 || y < 0 || x > width || y > height) {
            return NONE;
        }
        float halfTarget = targetSize / 2f;
        float edgeDepth = Math.max(1f, targetSize / 3f);
        boolean nearLeftEdge = x <= edgeDepth;
        boolean nearRightEdge = x >= width - edgeDepth;
        boolean nearTopEdge = y <= edgeDepth;
        boolean nearBottomEdge = y >= height - edgeDepth;
        boolean nearLeftCorner = x <= targetSize;
        boolean nearRightCorner = x >= width - targetSize;
        boolean nearTopCorner = y <= targetSize;
        boolean nearBottomCorner = y >= height - targetSize;
        boolean centeredVertically = Math.abs(y - height / 2f) <= halfTarget;
        boolean centeredHorizontally = Math.abs(x - width / 2f) <= halfTarget;

        // The handle is targetSize long along the edge and shallow inside the caption area.
        if (nearLeftEdge && centeredVertically) {
            return LEFT;
        }
        if (nearRightEdge && centeredVertically) {
            return RIGHT;
        }
        if (allowVerticalResize && centeredHorizontally
                && (nearTopEdge || nearBottomEdge)) {
            return y <= height - y ? TOP : BOTTOM;
        }

        boolean inHorizontalCorner = nearLeftCorner || nearRightCorner;
        boolean inVerticalCorner = nearTopCorner || nearBottomCorner;
        if (inHorizontalCorner && inVerticalCorner) {
            int horizontal = x <= width - x ? LEFT : RIGHT;
            int vertical = allowVerticalResize
                    ? (y <= height - y ? TOP : BOTTOM) : NONE;
            return horizontal | vertical;
        }
        return NONE;
    }
}
