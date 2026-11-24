package app.lingualive.caption;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.text.LineBreaker;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.LinkedHashMap;

/** Main-thread window, controls and caption layout. Accepted stable/draft events belong to the caller. */
final class OverlayWindow {
    interface Listener {
        void onCloseRequested();
        void onSettingsRequested();
        void onLockChanged(boolean locked);
        void onCaptionLayoutChanged();
        void onWindowFailure(String message, RuntimeException error);
    }

    private static final int TRANSLATION_MAX_LINES = 2;
    private static final int RESIZE_NONE = OverlayResizePolicy.NONE;
    private static final int RESIZE_LEFT = OverlayResizePolicy.LEFT;
    private static final int RESIZE_TOP = OverlayResizePolicy.TOP;
    private static final int RESIZE_RIGHT = OverlayResizePolicy.RIGHT;
    private static final int RESIZE_BOTTOM = OverlayResizePolicy.BOTTOM;
    private static final int RESIZE_HANDLE_DP = 48;
    private static final int MIN_OVERLAY_WIDTH_DP = 160;
    private static final int MIN_OVERLAY_HEIGHT_DP = 84;
    // Android S+ permits touches through a non-touchable overlay only below the obscuring threshold.
    private static final float CLICK_THROUGH_ALPHA = 0.79f;

    private final Context context;
    private final WindowManager windowManager;
    private final Listener listener;
    private final TranslationPageMeasureCache translationPageMeasurements = new TranslationPageMeasureCache();
    private final Paint resizeChromePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private WindowManager.LayoutParams layoutParams;
    private LinearLayout overlayRoot;
    private LinearLayout captionStack;
    private TextView headerView;
    private TextView subtitleView;
    private TextView translationView;
    private LinearLayout overlayMenu;
    private HorizontalScrollView overlayColorOptions;
    private Button lockButton;
    private Button decreaseFontButton;
    private Button increaseFontButton;
    private Button orderButton;
    private boolean overlayAttached;
    private boolean appForeground;
    private boolean locked;
    private boolean menuExpanded;
    private boolean overlayColorsExpanded;
    private boolean translationEnabled;
    private boolean translationOnTop;
    private String lastRecognitionText = "";
    private String translationText = "";
    private String translationPlaceholder = "";
    private String recognitionStatus = "";
    private String audioSource = "microphone";
    private int activeFontSize = 18;
    private int activeColorIndex;
    private int activeSubtitleColor = Color.WHITE;
    private boolean activeCustomColor;
    private boolean activeTextShadow = true;
    private int startX;
    private int startY;
    private int startWidth;
    private int startHeight;
    private int collapsedOverlayHeight = WindowManager.LayoutParams.WRAP_CONTENT;
    private static final long SCROLL_COOLDOWN_MS = 600L;

    private static final class CaptionChannel {
        long currentUnitId = -1L;
        long currentVersion = -1L;
        long lastScrollMs = 0L;
        String latestText = "";
        boolean isAnimating = false;

        void reset() {
            currentUnitId = -1L;
            currentVersion = -1L;
            lastScrollMs = 0L;
            latestText = "";
            isAnimating = false;
        }
    }

    private final CaptionChannel recognitionChannel = new CaptionChannel();
    private final CaptionChannel translationChannel = new CaptionChannel();

    private float downRawX;
    private float downRawY;
    private int resizeHandle = RESIZE_NONE;
    private boolean resizing;

    OverlayWindow(Context context, WindowManager windowManager, Listener listener) {
        this.context = context;
        this.windowManager = windowManager;
        this.listener = listener;
        buildOverlay();
    }

    boolean isAttached() { return overlayAttached; }
    boolean isLocked() { return locked; }
    boolean isMenuExpanded() { return menuExpanded; }
    int fontSize() { return activeFontSize; }
    int subtitleColor() { return activeSubtitleColor; }
    boolean textShadowEnabled() { return activeTextShadow; }
    View rootView() { return overlayRoot; }

    WindowManager.LayoutParams layoutSnapshot() {
        WindowManager.LayoutParams snapshot = new WindowManager.LayoutParams();
        snapshot.copyFrom(layoutParams);
        return snapshot;
    }

    void setRecognitionText(String text) {
        setRecognitionText(0L, 0L, text);
    }

    void setRecognitionText(long unitId, long version, String text) {
        lastRecognitionText = text == null ? "" : text.trim();
        renderSubtitleText(unitId, version);
    }

    void setTranslation(boolean enabled, String text, String placeholder) {
        setTranslation(enabled, 0L, 0L, text, placeholder);
    }

    void setTranslation(boolean enabled, long unitId, long version, String text, String placeholder) {
        translationEnabled = enabled;
        translationText = text == null ? "" : text.trim();
        translationPlaceholder = placeholder == null ? "" : placeholder.trim();
        updateTranslationView(unitId, version);
    }

    void setStatus(String status, String source) {
        recognitionStatus = status;
        audioSource = source;
        refreshHeader();
    }

    void setAppearance(int fontSize, int colorIndex, int color, boolean customColor, boolean shadow) {
        cancelCaptionAnimations();
        activeFontSize = Math.max(18, Math.min(42, fontSize));
        activeColorIndex = SubtitleColorPalette.clampIndex(colorIndex);
        activeSubtitleColor = color;
        activeCustomColor = customColor;
        activeTextShadow = shadow;
        applyCaptionAppearance();
        renderSubtitleText();
        listener.onCaptionLayoutChanged();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    void setLocked(boolean value) {
        cancelCaptionAnimations();
        locked = value;
        if (locked) {
            menuExpanded = false;
            overlayMenu.setVisibility(View.GONE);
            hideOverlayColorOptions();
            layoutParams.height = collapsedOverlayHeight;
            applyCaptionLineCapacity();
            renderSubtitleText();
            listener.onCaptionLayoutChanged();
        }
        applyLockStateToWindow();
        refreshHeader();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    void setTranslationOnTop(boolean value) {
        translationOnTop = value;
        applySubtitleDisplayOrder();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    void setAppForeground(boolean value) {
        appForeground = value;
        if (overlayAttached) {
            applyAppForegroundVisibility();
        } else {
            applyLockStateToWindow();
        }
    }

    /** Applies physical pixel geometry through the same render/reflow boundary as a drag resize. */
    void setBounds(int x, int y, int width, int height) {
        Rect safe = currentSafeBounds();
        layoutParams.x = x;
        layoutParams.y = y;
        layoutParams.width = Math.max(Math.min(dp(MIN_OVERLAY_WIDTH_DP), safe.width()),
                Math.min(safe.width(), width));
        collapsedOverlayHeight = height > 0
                ? Math.max(Math.min(dp(MIN_OVERLAY_HEIGHT_DP), safe.height()), Math.min(safe.height(), height))
                : WindowManager.LayoutParams.WRAP_CONTENT;
        layoutParams.height = menuExpanded ? WindowManager.LayoutParams.WRAP_CONTENT : collapsedOverlayHeight;
        applyCaptionLineCapacity();
        renderSubtitleText();
        listener.onCaptionLayoutChanged();
        clampOverlayPosition();
        updateLayout();
    }

    private void updateTranslationView() {
        updateTranslationView(translationChannel.currentUnitId, translationChannel.currentVersion);
    }

    private void updateTranslationView(long unitId, long version) {
        if (translationView == null) {
            return;
        }
        if (translationEnabled) {
            if (translationText.isEmpty() && !menuExpanded) {
                renderCaptionChannel(translationView, translationChannel, unitId, version, "");
                translationView.setVisibility(View.GONE);
                applyCaptionLineCapacity();
                return;
            }
            translationView.setVisibility(View.VISIBLE);
            String display = translationText.isEmpty() ? translationPlaceholder : translationText;
            renderCaptionChannel(translationView, translationChannel, unitId, version, display);
        } else {
            renderCaptionChannel(translationView, translationChannel, unitId, version, "");
            translationView.setVisibility(View.GONE);
        }
        applyCaptionLineCapacity();
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private void buildOverlay() {
        overlayRoot = new LinearLayout(context) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent event) {
                return shouldInterceptForResize(event);
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                boolean click = event.getActionMasked() == MotionEvent.ACTION_UP
                        && !resizing
                        && Math.abs(event.getRawX() - downRawX)
                        + Math.abs(event.getRawY() - downRawY) < dp(8);
                boolean handled = handleTouch(event);
                if (click) {
                    performClick();
                }
                return handled;
            }

            @Override
            public boolean performClick() {
                return super.performClick();
            }

            @Override
            protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                drawResizeChrome(canvas);
            }
        };
        overlayRoot.setOrientation(LinearLayout.VERTICAL);
        overlayRoot.setPadding(dp(16), dp(8), dp(16), dp(10));
        overlayRoot.setClipToPadding(false);
        overlayRoot.setClipChildren(false);
        overlayRoot.setOnClickListener(view -> toggleOverlayMenu());
        updateEditorChrome();

        headerView = new TextView(context);
        headerView.setTextColor(Color.rgb(166, 235, 192));
        headerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        headerView.setMaxLines(1);
        headerView.setEllipsize(TextUtils.TruncateAt.END);
        headerView.setVisibility(View.GONE);
        overlayRoot.addView(headerView);

        captionStack = new LinearLayout(context);
        captionStack.setOrientation(LinearLayout.VERTICAL);
        overlayRoot.addView(captionStack);

        subtitleView = new TextView(context);
        subtitleView.setTextColor(Color.WHITE);
        subtitleView.setLineSpacing(dp(2), 1f);
        subtitleView.setPadding(0, dp(1), 0, dp(1));
        subtitleView.setMaxLines(2);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        captionStack.addView(subtitleView);

        translationView = new TextView(context);
        translationView.setTextColor(Color.rgb(205, 220, 211));
        translationView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        translationView.setLineSpacing(dp(2), 1f);
        translationView.setPadding(0, dp(1), 0, dp(1));
        translationView.setMaxLines(TRANSLATION_MAX_LINES);
        translationView.setEllipsize(TextUtils.TruncateAt.END);
        translationView.setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE);
        captionStack.addView(translationView);

        overlayMenu = new LinearLayout(context);
        overlayMenu.setOrientation(LinearLayout.VERTICAL);
        overlayMenu.setPadding(0, dp(10), 0, 0);
        overlayMenu.setVisibility(View.GONE);
        LinearLayout firstMenuRow = menuRow();
        lockButton = menuButton("固定", this::toggleOverlayLock);
        lockButton.setContentDescription("固定字幕并启用点击穿透");
        firstMenuRow.addView(lockButton);
        decreaseFontButton = menuButton("A−", () -> changeFontSize(-2));
        decreaseFontButton.setContentDescription("减小字幕字号");
        firstMenuRow.addView(decreaseFontButton);
        increaseFontButton = menuButton("A+", () -> changeFontSize(2));
        increaseFontButton.setContentDescription("增大字幕字号");
        firstMenuRow.addView(increaseFontButton);
        overlayMenu.addView(firstMenuRow);
        LinearLayout secondMenuRow = menuRow();
        secondMenuRow.addView(menuButton("颜色", this::toggleOverlayColorOptions));
        orderButton = menuButton("⇅", this::toggleSubtitleDisplayOrder);
        orderButton.setContentDescription("切换原文和翻译的上下顺序");
        orderButton.setTooltipText("切换原文和翻译的上下顺序");
        secondMenuRow.addView(orderButton);
        Button appButton = menuButton("设置", listener::onSettingsRequested);
        appButton.setContentDescription("打开实时字幕设置");
        secondMenuRow.addView(appButton);
        Button closeButton = menuButton("关闭", listener::onCloseRequested);
        closeButton.setContentDescription("停止识别翻译并关闭悬浮字幕");
        secondMenuRow.addView(closeButton);
        overlayMenu.addView(secondMenuRow, marginTop(dp(4)));
        overlayRoot.addView(overlayMenu);

        overlayColorOptions = new HorizontalScrollView(context);
        overlayColorOptions.setPadding(0, dp(6), 0, 0);
        overlayColorOptions.setFillViewport(false);
        overlayColorOptions.setHorizontalScrollBarEnabled(false);
        overlayColorOptions.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        overlayColorOptions.setVisibility(View.GONE);
        overlayRoot.addView(overlayColorOptions);
        rebuildOverlayColorOptions();

        int type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        Rect safeBounds = currentSafeBounds();
        int availableWidth = safeBounds.width();
        int availableHeight = safeBounds.height();
        int minimumWidth = Math.min(dp(MIN_OVERLAY_WIDTH_DP), availableWidth);
        int defaultWidth = defaultOverlayWidth(availableWidth);
        int savedWidth = SettingsBridge.getInt(context, AppSettings.PREF_OVERLAY_WIDTH, defaultWidth);
        int initialWidth = Math.max(minimumWidth, Math.min(availableWidth, savedWidth));
        int savedHeight = SettingsBridge.getInt(context, AppSettings.PREF_OVERLAY_HEIGHT,
                WindowManager.LayoutParams.WRAP_CONTENT);
        int initialHeight = savedHeight > 0
                ? Math.max(Math.min(dp(MIN_OVERLAY_HEIGHT_DP), availableHeight),
                Math.min(availableHeight, savedHeight))
                : WindowManager.LayoutParams.WRAP_CONTENT;
        collapsedOverlayHeight = initialHeight;
        layoutParams = new WindowManager.LayoutParams(
                initialWidth,
                initialHeight,
                type,
                flags,
                PixelFormat.TRANSLUCENT);
        // x/y are persisted as physical screen coordinates, independent of layout direction.
        layoutParams.gravity = Gravity.TOP | Gravity.LEFT;
        layoutParams.x = SettingsBridge.getInt(context, AppSettings.PREF_OVERLAY_X,
                safeBounds.left + Math.max(0, (availableWidth - initialWidth) / 2));
        layoutParams.y = SettingsBridge.getInt(context, AppSettings.PREF_OVERLAY_Y,
                safeBounds.top + defaultOverlayY(availableHeight));
        clampOverlayPosition();

    }

    private boolean handleTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = layoutParams.x;
                startY = layoutParams.y;
                startWidth = currentOverlayWidth();
                startHeight = currentOverlayHeight();
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                resizeHandle = resizeHandleAt(event);
                resizing = resizeHandle != RESIZE_NONE;
                overlayRoot.invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (locked) {
                    return true;
                }
                if (resizing) {
                    resizeOverlay(event);
                    return true;
                }
                layoutParams.x = startX + Math.round(event.getRawX() - downRawX);
                layoutParams.y = startY + Math.round(event.getRawY() - downRawY);
                clampOverlayPosition();
                updateLayout();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (resizing) {
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        resizeOverlay(event);
                        if (overlayColorsExpanded) {
                            rebuildOverlayColorOptions();
                        }
                        persistOverlayBounds();
                    }
                    resizing = false;
                    resizeHandle = RESIZE_NONE;
                    overlayRoot.invalidate();
                    return true;
                }
                float distance = Math.abs(event.getRawX() - downRawX)
                        + Math.abs(event.getRawY() - downRawY);
                if (event.getActionMasked() == MotionEvent.ACTION_UP && distance < dp(8)) {
                    return true;
                }
                if (locked) {
                    return true;
                }
                clampOverlayPosition();
                updateLayout();
                persistOverlayBounds();
                return true;
            default:
                return true;
        }
    }

    private boolean shouldInterceptForResize(MotionEvent event) {
        return !locked && event.getActionMasked() == MotionEvent.ACTION_DOWN
                && resizeHandleAt(event) != RESIZE_NONE;
    }

    private int resizeHandleAt(MotionEvent event) {
        boolean controlsHit = menuExpanded && (touchHitsView(overlayMenu, event)
                || touchHitsView(overlayColorOptions, event));
        return OverlayResizePolicy.handleAt(currentOverlayWidth(), currentOverlayHeight(),
                event.getX(), event.getY(), dp(RESIZE_HANDLE_DP), !menuExpanded, controlsHit);
    }

    private boolean touchHitsView(View view, MotionEvent event) {
        return view.getVisibility() == View.VISIBLE
                && event.getX() >= view.getLeft() && event.getX() < view.getRight()
                && event.getY() >= view.getTop() && event.getY() < view.getBottom();
    }

    private void resizeOverlay(MotionEvent event) {
        Rect safeBounds = currentSafeBounds();
        int minimumWidth = Math.min(dp(MIN_OVERLAY_WIDTH_DP), safeBounds.width());
        int minimumHeight = Math.min(dp(MIN_OVERLAY_HEIGHT_DP), safeBounds.height());
        boolean horizontalResize = (resizeHandle & (RESIZE_LEFT | RESIZE_RIGHT)) != 0;
        boolean verticalResize = (resizeHandle & (RESIZE_TOP | RESIZE_BOTTOM)) != 0;
        int deltaX = Math.round(event.getRawX() - downRawX);
        int deltaY = Math.round(event.getRawY() - downRawY);
        int left = startX;
        int top = startY;
        int right = startX + startWidth;
        int bottom = startY + startHeight;

        if ((resizeHandle & RESIZE_LEFT) != 0) {
            left += deltaX;
            left = Math.max(safeBounds.left, Math.min(right - minimumWidth, left));
        } else if ((resizeHandle & RESIZE_RIGHT) != 0) {
            right += deltaX;
            right = Math.min(safeBounds.right, Math.max(left + minimumWidth, right));
        }
        if ((resizeHandle & RESIZE_TOP) != 0) {
            top += deltaY;
            top = Math.max(safeBounds.top, Math.min(bottom - minimumHeight, top));
        } else if ((resizeHandle & RESIZE_BOTTOM) != 0) {
            bottom += deltaY;
            bottom = Math.min(safeBounds.bottom, Math.max(top + minimumHeight, bottom));
        }

        layoutParams.x = left;
        layoutParams.y = top;
        if (horizontalResize) {
            layoutParams.width = right - left;
            renderSubtitleText();
            listener.onCaptionLayoutChanged();
        }
        if (verticalResize) {
            int resizedHeight = bottom - top;
            if (menuExpanded) {
                collapsedOverlayHeight = resizedHeight;
                layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
            } else {
                layoutParams.height = resizedHeight;
                collapsedOverlayHeight = resizedHeight;
            }
            applyCaptionLineCapacity();
            renderSubtitleText();
            listener.onCaptionLayoutChanged();
        }
        updateLayout();
        overlayRoot.invalidate();
    }

    private void drawResizeChrome(Canvas canvas) {
        boolean editorVisible = menuExpanded && !locked;
        if (!editorVisible && !resizing) {
            return;
        }
        float width = overlayRoot.getWidth();
        float height = overlayRoot.getHeight();
        if (width <= 0f || height <= 0f) {
            return;
        }
        int accent = Color.argb(resizing ? 245 : 215, 77, 216, 164);
        resizeChromePaint.setStyle(Paint.Style.STROKE);
        resizeChromePaint.setStrokeWidth(dp(resizing ? 3 : 2));
        resizeChromePaint.setColor(accent);
        canvas.drawRoundRect(new RectF(dp(1), dp(1), width - dp(1), height - dp(1)),
                dp(14), dp(14), resizeChromePaint);

        resizeChromePaint.setStyle(Paint.Style.FILL);
        resizeChromePaint.setColor(accent);
        float corner = dp(8);
        float edgeLong = dp(24);
        float edgeShort = dp(4);
        drawHandle(canvas, 0f, 0f, corner, corner);
        drawHandle(canvas, width - corner, 0f, width, corner);
        drawHandle(canvas, 0f, height - corner, corner, height);
        drawHandle(canvas, width - corner, height - corner, width, height);
        drawHandle(canvas, 0f, height / 2f - edgeLong / 2f,
                edgeShort, height / 2f + edgeLong / 2f);
        drawHandle(canvas, width - edgeShort, height / 2f - edgeLong / 2f,
                width, height / 2f + edgeLong / 2f);
        if (!menuExpanded) {
            drawHandle(canvas, width / 2f - edgeLong / 2f, 0f,
                    width / 2f + edgeLong / 2f, edgeShort);
            drawHandle(canvas, width / 2f - edgeLong / 2f, height - edgeShort,
                    width / 2f + edgeLong / 2f, height);
        }
        if (resizing) {
            drawResizeDimensions(canvas, width, height);
        }
    }

    private void drawHandle(Canvas canvas, float left, float top, float right, float bottom) {
        canvas.drawRoundRect(new RectF(left, top, right, bottom), dp(2), dp(2),
                resizeChromePaint);
    }

    private void drawResizeDimensions(Canvas canvas, float width, float height) {
        float density = context.getResources().getDisplayMetrics().density;
        String label = Math.round(width / density) + " × " + Math.round(height / density)
                + " dp";
        resizeChromePaint.setTextSize(dp(12));
        resizeChromePaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        resizeChromePaint.setTextAlign(Paint.Align.CENTER);
        float textWidth = resizeChromePaint.measureText(label);
        float centerX = width / 2f;
        float top = dp(8);
        resizeChromePaint.setColor(Color.argb(220, 20, 28, 24));
        canvas.drawRoundRect(new RectF(centerX - textWidth / 2f - dp(8), top,
                centerX + textWidth / 2f + dp(8), top + dp(26)), dp(6), dp(6),
                resizeChromePaint);
        resizeChromePaint.setColor(Color.WHITE);
        canvas.drawText(label, centerX, top + dp(18), resizeChromePaint);
        resizeChromePaint.setTypeface(null);
        resizeChromePaint.setTextAlign(Paint.Align.LEFT);
    }

    private int currentOverlayWidth() {
        if (layoutParams != null && layoutParams.width > 0) {
            return layoutParams.width;
        }
        return overlayRoot != null && overlayRoot.getWidth() > 0
                ? overlayRoot.getWidth() : dp(MIN_OVERLAY_WIDTH_DP);
    }

    private int currentOverlayHeight() {
        if (layoutParams != null && layoutParams.height > 0) {
            return layoutParams.height;
        }
        return overlayRoot != null && overlayRoot.getHeight() > 0
                ? overlayRoot.getHeight() : dp(MIN_OVERLAY_HEIGHT_DP);
    }

    private void persistOverlayBounds() {
        SettingsBridge.putInt(context, AppSettings.PREF_OVERLAY_X, layoutParams.x);
        SettingsBridge.putInt(context, AppSettings.PREF_OVERLAY_Y, layoutParams.y);
        SettingsBridge.putInt(context, AppSettings.PREF_OVERLAY_WIDTH, layoutParams.width);
        int persistedHeight = menuExpanded && collapsedOverlayHeight > 0
                ? collapsedOverlayHeight : layoutParams.height;
        SettingsBridge.putInt(context, AppSettings.PREF_OVERLAY_HEIGHT, persistedHeight);
    }

    private int defaultOverlayWidth(int availableWidth) {
        Rect safe = currentSafeBounds();
        return defaultOverlayWidth(availableWidth, safe.height());
    }

    private int defaultOverlayWidth(int availableWidth, int availableHeight) {
        int minimumWidth = Math.min(dp(MIN_OVERLAY_WIDTH_DP), availableWidth);
        if (availableWidth > availableHeight) {
            // Landscape cinematic wide subtitle bar (76% width)
            return Math.max(minimumWidth, Math.round(availableWidth * 0.76f));
        }
        // Portrait wide subtitle bar (94% width)
        return Math.max(minimumWidth, availableWidth - dp(24));
    }

    private int defaultOverlayY(int availableHeight) {
        Rect safe = currentSafeBounds();
        return defaultOverlayY(availableHeight, safe.width());
    }

    private int defaultOverlayY(int availableHeight, int availableWidth) {
        if (availableWidth > availableHeight) {
            // Landscape: docked gracefully near the bottom
            return Math.max(0, Math.round(availableHeight * 0.78f));
        }
        // Portrait: docked near the lower third
        return Math.max(0, Math.round(availableHeight * 0.70f));
    }

    private Rect currentSafeBounds() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowMetrics metrics = windowManager.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Rect safeBounds = new Rect(
                    bounds.left + insets.left,
                    bounds.top + insets.top,
                    bounds.right - insets.right,
                    bounds.bottom - insets.bottom);
            return normalizedSafeBounds(safeBounds, bounds);
        }

        Display display = windowManager.getDefaultDisplay();
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        Rect bounds = new Rect(0, 0, metrics.widthPixels, metrics.heightPixels);
        int leftInset;
        int topInset;
        int rightInset;
        int bottomInset;
        WindowInsets attachedInsets = overlayRoot == null
                ? null : overlayRoot.getRootWindowInsets();
        if (attachedInsets != null) {
            leftInset = attachedInsets.getStableInsetLeft();
            topInset = attachedInsets.getStableInsetTop();
            rightInset = attachedInsets.getStableInsetRight();
            bottomInset = attachedInsets.getStableInsetBottom();
        } else {
            leftInset = 0;
            topInset = systemBarDimension("status_bar_height");
            rightInset = 0;
            bottomInset = 0;
        }

        DisplayCutout cutout = attachedInsets != null
                ? attachedInsets.getDisplayCutout() : display.getCutout();
        if (cutout != null) {
            leftInset = Math.max(leftInset, cutout.getSafeInsetLeft());
            topInset = Math.max(topInset, cutout.getSafeInsetTop());
            rightInset = Math.max(rightInset, cutout.getSafeInsetRight());
            bottomInset = Math.max(bottomInset, cutout.getSafeInsetBottom());
        }

        if (attachedInsets == null && context.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE) {
            int navigationWidth = systemBarDimension("navigation_bar_width");
            if (display.getRotation() == android.view.Surface.ROTATION_270) {
                leftInset = Math.max(leftInset, navigationWidth);
            } else {
                rightInset = Math.max(rightInset, navigationWidth);
            }
        } else if (attachedInsets == null) {
            bottomInset = Math.max(bottomInset,
                    systemBarDimension("navigation_bar_height"));
        }

        Rect safeBounds = new Rect(
                bounds.left + leftInset,
                bounds.top + topInset,
                bounds.right - rightInset,
                bounds.bottom - bottomInset);
        return normalizedSafeBounds(safeBounds, bounds);
    }

    private Rect normalizedSafeBounds(Rect candidate, Rect fallback) {
        if (candidate != null && candidate.width() > 0 && candidate.height() > 0) {
            return new Rect(candidate);
        }
        if (fallback != null && fallback.width() > 0 && fallback.height() > 0) {
            return new Rect(fallback);
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return new Rect(0, 0, Math.max(1, metrics.widthPixels),
                Math.max(1, metrics.heightPixels));
    }

    private int systemBarDimension(String name) {
        int resourceId = context.getResources().getIdentifier(name, "dimen", "android");
        return resourceId == 0 ? 0 : context.getResources().getDimensionPixelSize(resourceId);
    }

    void resetBounds() {
        menuExpanded = false;
        overlayMenu.setVisibility(View.GONE);
        hideOverlayColorOptions();
        Rect safeBounds = currentSafeBounds();
        int width = defaultOverlayWidth(safeBounds.width());
        layoutParams.width = width;
        layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
        collapsedOverlayHeight = WindowManager.LayoutParams.WRAP_CONTENT;
        layoutParams.x = safeBounds.left + Math.max(0, (safeBounds.width() - width) / 2);
        layoutParams.y = safeBounds.top + defaultOverlayY(safeBounds.height());
        applyCaptionLineCapacity();
        renderSubtitleText();
        listener.onCaptionLayoutChanged();
        updateEditorChrome();
        refreshHeader();
        updateLayout();
        persistOverlayBounds();
        overlayRoot.post(() -> {
            reconcileOverlayPosition();
            persistOverlayBounds();
        });
    }

    private Button menuButton(String label, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        button.setTextColor(new ColorStateList(
                new int[][]{
                        new int[]{-android.R.attr.state_enabled},
                        new int[]{}
                },
                new int[]{
                        Color.argb(105, 224, 244, 232),
                        Color.rgb(224, 244, 232)
                }));
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setBackground(menuButtonBackground());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(48), 1f);
        params.setMargins(dp(2), 0, dp(2), 0);
        button.setLayoutParams(params);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private RippleDrawable menuButtonBackground() {
        StateListDrawable content = new StateListDrawable();
        content.addState(new int[]{-android.R.attr.state_enabled},
                roundedMenuButtonBackground(Color.argb(65, 42, 83, 61)));
        content.addState(new int[]{},
                roundedMenuButtonBackground(Color.argb(150, 42, 83, 61)));
        GradientDrawable mask = roundedMenuButtonBackground(Color.WHITE);
        return new RippleDrawable(
                ColorStateList.valueOf(Color.argb(105, 224, 244, 232)),
                content,
                mask);
    }

    private GradientDrawable roundedMenuButtonBackground(int color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(7));
        return background;
    }

    private LinearLayout menuRow() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout.LayoutParams marginTop(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT);
        params.topMargin = top;
        return params;
    }

    private void toggleOverlayMenu() {
        cancelCaptionAnimations();
        menuExpanded = !menuExpanded;
        if (menuExpanded) {
            collapsedOverlayHeight = layoutParams.height > 0
                    ? layoutParams.height : WindowManager.LayoutParams.WRAP_CONTENT;
            layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
        } else {
            layoutParams.height = collapsedOverlayHeight;
        }
        if (!menuExpanded) {
            hideOverlayColorOptions();
        }
        overlayMenu.setVisibility(menuExpanded ? View.VISIBLE : View.GONE);
        applyCaptionLineCapacity();
        renderSubtitleText();
        listener.onCaptionLayoutChanged();
        updateEditorChrome();
        refreshHeader();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    private void toggleOverlayLock() {
        setLocked(!locked);
        SettingsBridge.putBoolean(context, AppSettings.PREF_LOCKED, locked);
        listener.onLockChanged(locked);
    }

    private void applyLockStateToWindow() {
        if (layoutParams == null) {
            return;
        }
        if (appForeground) {
            layoutParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            layoutParams.alpha = 1f;
            updateEditorChrome();
            updateLayout();
            return;
        }
        if (locked) {
            layoutParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            layoutParams.alpha = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? CLICK_THROUGH_ALPHA : 1f;
        } else {
            layoutParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            layoutParams.alpha = 1f;
        }
        updateEditorChrome();
        updateLayout();
    }

    private void updateEditorChrome() {
        if (overlayRoot == null) {
            return;
        }
        GradientDrawable background = new GradientDrawable();
        // High-contrast translucent dark backplate (~92% opacity deep obsidian/charcoal)
        // Eliminates wash-out on bright/white backgrounds and prevents video hardcoded subtitles from bleeding through.
        background.setColor(Color.argb(234, 16, 16, 20));
        background.setCornerRadius(dp(14));
        boolean editorVisible = menuExpanded && !locked;
        if (editorVisible) {
            background.setStroke(dp(2), Color.argb(220, 77, 216, 164));
        } else {
            // Subtle 1px frosted glass rim for crisp separation on dark backgrounds
            background.setStroke(dp(1), Color.argb(45, 255, 255, 255));
        }
        overlayRoot.setBackground(background);
        if (headerView != null) {
            headerView.setVisibility(editorVisible ? View.VISIBLE : View.GONE);
        }
        if (lockButton != null) {
            lockButton.setText(locked ? "解锁" : "固定");
            lockButton.setContentDescription(locked
                    ? "解锁字幕" : "固定字幕并启用点击穿透");
        }
    }

    private void applyAppForegroundVisibility() {
        if (!overlayAttached || overlayRoot == null) {
            return;
        }
        overlayRoot.setVisibility(appForeground ? View.INVISIBLE : View.VISIBLE);
        applyLockStateToWindow();
    }

    private void changeFontSize(int delta) {
        activeFontSize = Math.max(18, Math.min(42, activeFontSize + delta));
        SettingsBridge.putInt(context, AppSettings.PREF_FONT_SIZE, activeFontSize);
        applyCaptionAppearance();
        renderSubtitleText();
        listener.onCaptionLayoutChanged();
        updateLayout();
    }

    private void updateFontSizeButtonState() {
        if (decreaseFontButton != null) {
            decreaseFontButton.setEnabled(activeFontSize > 18);
        }
        if (increaseFontButton != null) {
            increaseFontButton.setEnabled(activeFontSize < 42);
        }
    }

    private void toggleOverlayColorOptions() {
        overlayColorsExpanded = !overlayColorsExpanded;
        if (overlayColorsExpanded) {
            rebuildOverlayColorOptions();
        }
        overlayColorOptions.setVisibility(overlayColorsExpanded ? View.VISIBLE : View.GONE);
        updateLayout();
        overlayRoot.post(() -> {
            if (overlayColorsExpanded && !activeCustomColor) {
                int swatchStep = dp(52);
                int viewportCenter = Math.max(0, overlayColorOptions.getWidth() / 2);
                overlayColorOptions.smoothScrollTo(
                        Math.max(0, activeColorIndex * swatchStep - viewportCenter), 0);
            }
            reconcileOverlayPosition();
        });
    }

    private void hideOverlayColorOptions() {
        overlayColorsExpanded = false;
        if (overlayColorOptions != null) {
            overlayColorOptions.setVisibility(View.GONE);
        }
    }

    private void rebuildOverlayColorOptions() {
        if (overlayColorOptions == null) {
            return;
        }
        overlayColorOptions.removeAllViews();
        int swatchSize = dp(48);
        int swatchGap = dp(4);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int index = 0; index < SubtitleColorPalette.PRESET_COLORS.length; index++) {
            final int selectedIndex = index;
            boolean selected = !activeCustomColor && activeColorIndex == index;
            String colorName = SubtitleColorPalette.nameForIndex(index);
            Button swatch = new Button(context);
            swatch.setText("");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                swatch.setContentDescription(colorName);
                swatch.setStateDescription(selected ? "已选择" : null);
            } else {
                swatch.setContentDescription(selected ? colorName + "，已选择" : colorName);
            }
            swatch.setSelected(selected);
            swatch.setMinWidth(0);
            swatch.setMinimumWidth(0);
            swatch.setMinHeight(swatchSize);
            swatch.setMinimumHeight(swatchSize);
            swatch.setPadding(0, 0, 0, 0);
            swatch.setBackground(overlayColorSwatchBackground(
                    SubtitleColorPalette.colorForIndex(index), selected));
            swatch.setOnClickListener(view -> selectOverlayPresetColor(selectedIndex));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    swatchSize, swatchSize);
            params.setMargins(index == 0 ? 0 : swatchGap, 0, 0, 0);
            row.addView(swatch, params);
        }
        overlayColorOptions.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
    }

    private GradientDrawable overlayColorSwatchBackground(int color, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(6));
        int border = selected ? Color.rgb(224, 244, 232)
                : (SubtitleColorPalette.isLight(color)
                ? Color.rgb(60, 84, 70) : Color.argb(190, 255, 255, 255));
        background.setStroke(dp(selected ? 2 : 1), border);
        return background;
    }

    private void selectOverlayPresetColor(int index) {
        activeColorIndex = SubtitleColorPalette.clampIndex(index);
        activeSubtitleColor = SubtitleColorPalette.colorForIndex(activeColorIndex);
        activeCustomColor = false;
        SettingsBridge.putInt(context, SubtitleColorPalette.PREF_INDEX, activeColorIndex);
        SettingsBridge.putInt(context, SubtitleColorPalette.PREF_COLOR, activeSubtitleColor);
        SettingsBridge.putBoolean(context, SubtitleColorPalette.PREF_IS_CUSTOM, false);
        applyCaptionAppearance();
        hideOverlayColorOptions();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    private void toggleSubtitleDisplayOrder() {
        translationOnTop = !translationOnTop;
        SettingsBridge.putBoolean(context, AppSettings.PREF_TRANSLATION_ON_TOP,
                translationOnTop);
        applySubtitleDisplayOrder();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    private void applySubtitleDisplayOrder() {
        if (captionStack == null || subtitleView == null || translationView == null) {
            return;
        }
        if (orderButton != null) {
            orderButton.setContentDescription(translationOnTop
                    ? "当前翻译在上，点击切换为原文在上"
                    : "当前原文在上，点击切换为翻译在上");
            orderButton.setTooltipText(orderButton.getContentDescription());
        }
        int desiredTranslationIndex = translationOnTop ? 0 : 1;
        int desiredSubtitleIndex = translationOnTop ? 1 : 0;
        if (captionStack.indexOfChild(translationView) == desiredTranslationIndex
                && captionStack.indexOfChild(subtitleView) == desiredSubtitleIndex) {
            return;
        }
        captionStack.removeView(subtitleView);
        captionStack.removeView(translationView);
        if (translationOnTop) {
            captionStack.addView(translationView);
            captionStack.addView(subtitleView);
        } else {
            captionStack.addView(subtitleView);
            captionStack.addView(translationView);
        }
    }

    private void setCaptionText(TextView view, String text) {
        if (view == subtitleView) {
            renderCaptionChannel(view, recognitionChannel, 0L, 0L, text);
        } else if (view == translationView) {
            renderCaptionChannel(view, translationChannel, 0L, 0L, text);
        } else if (view != null) {
            view.setText(text);
        }
    }

    private void renderCaptionChannel(TextView view, CaptionChannel channel,
                                      long unitId, long version, String text) {
        if (view == null) {
            return;
        }
        String newStr = text == null ? "" : text.trim();
        if (TextUtils.equals(channel.latestText, newStr) && TextUtils.equals(view.getText(), newStr)) {
            return;
        }
        channel.latestText = newStr;

        if (newStr.isEmpty() || !view.isAttachedToWindow() || menuExpanded) {
            view.animate().cancel();
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setText(newStr);
            channel.currentUnitId = unitId;
            channel.currentVersion = version;
            channel.isAnimating = false;
            return;
        }

        CharSequence old = view.getText();
        String oldStr = old == null ? "" : old.toString().trim();
        if (oldStr.isEmpty()) {
            view.animate().cancel();
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setText(newStr);
            channel.currentUnitId = unitId;
            channel.currentVersion = version;
            channel.isAnimating = false;
            return;
        }

        boolean isSameUnit = (unitId > 0 && channel.currentUnitId > 0 && unitId == channel.currentUnitId)
                || (unitId <= 0 && (newStr.startsWith(oldStr) || oldStr.startsWith(newStr)));

        if (isSameUnit) {
            view.animate().cancel();
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setText(newStr);
            channel.currentUnitId = unitId;
            channel.currentVersion = version;
            channel.isAnimating = false;
            return;
        }

        long now = SystemClock.uptimeMillis();
        boolean cooldownPassed = (now - channel.lastScrollMs >= SCROLL_COOLDOWN_MS);

        if (cooldownPassed) {
            channel.currentUnitId = unitId;
            channel.currentVersion = version;
            channel.lastScrollMs = now;
            channel.isAnimating = true;

            view.animate().cancel();
            float shift = dp(8);
            view.animate()
                    .translationY(-shift)
                    .alpha(0f)
                    .setDuration(110)
                    .withEndAction(() -> {
                        channel.isAnimating = false;
                        view.setText(channel.latestText);
                        view.setTranslationY(shift);
                        view.animate()
                                .translationY(0f)
                                .alpha(1f)
                                .setDuration(140)
                                .start();
                    })
                    .start();
        } else {
            view.animate().cancel();
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setText(newStr);
            channel.currentUnitId = unitId;
            channel.currentVersion = version;
            channel.isAnimating = false;
        }
    }

    private void cancelCaptionAnimations() {
        if (subtitleView != null) {
            subtitleView.animate().cancel();
            subtitleView.setAlpha(1f);
            subtitleView.setTranslationY(0f);
        }
        if (translationView != null) {
            translationView.animate().cancel();
            translationView.setAlpha(1f);
            translationView.setTranslationY(0f);
        }
        recognitionChannel.isAnimating = false;
        translationChannel.isAnimating = false;
    }

    private void applyCaptionAppearance() {
        if (subtitleView == null || translationView == null) {
            return;
        }
        boolean hasTranslation = translationEnabled && (!translationText.isEmpty() || menuExpanded);
        int translationColor;
        int recognitionColor;
        if (activeSubtitleColor == Color.WHITE) {
            translationColor = Color.WHITE;
            recognitionColor = Color.rgb(176, 224, 205); // Elegant soft celadon/mint for original speech
        } else {
            translationColor = activeSubtitleColor;
            recognitionColor = Color.argb(215, 245, 245, 248); // Crisp clean soft white for original speech
        }

        if (hasTranslation) {
            translationView.setTextColor(translationColor);
            translationView.setTextSize(TypedValue.COMPLEX_UNIT_SP, activeFontSize);
            translationView.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

            subtitleView.setTextColor(recognitionColor);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                    Math.max(14, Math.round(activeFontSize * 0.82f)));
            subtitleView.setTypeface(Typeface.DEFAULT);
        } else {
            subtitleView.setTextColor(activeSubtitleColor);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, activeFontSize);
            subtitleView.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

            translationView.setTextColor(translationColor);
            translationView.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                    Math.max(14, Math.round(activeFontSize * 0.82f)));
            translationView.setTypeface(Typeface.DEFAULT);
        }

        applyTextShadow(headerView, 2, 0, 1, Color.argb(220, 0, 0, 0));
        applyTextShadow(subtitleView, 2, 0, 1, Color.argb(245, 0, 0, 0));
        applyTextShadow(translationView, 2, 0, 1, Color.argb(245, 0, 0, 0));
        updateFontSizeButtonState();
        applyCaptionLineCapacity();
    }

    private void applyTextShadow(TextView view, int radiusDp, int dxDp, int dyDp, int color) {
        if (view == null) {
            return;
        }
        view.setShadowLayer(activeTextShadow ? dp(radiusDp) : 0f,
                activeTextShadow ? dp(dxDp) : 0f,
                activeTextShadow ? dp(dyDp) : 0f,
                activeTextShadow ? color : Color.TRANSPARENT);
    }

    private void applyCaptionLineCapacity() {
        if (subtitleView == null || translationView == null) {
            return;
        }
        if (menuExpanded) {
            subtitleView.setEllipsize(TextUtils.TruncateAt.START);
            translationView.setEllipsize(TextUtils.TruncateAt.START);
            setCaptionLineCapacity(1, 1);
            return;
        }
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        translationView.setEllipsize(TextUtils.TruncateAt.END);
        int effectiveHeight = menuExpanded && collapsedOverlayHeight > 0
                ? collapsedOverlayHeight
                : (layoutParams != null ? layoutParams.height : 0);
        if (effectiveHeight <= 0) {
            setCaptionLineCapacity(translationEnabled ? 2 : 3, TRANSLATION_MAX_LINES);
            return;
        }
        int available = Math.max(dp(36), effectiveHeight
                - overlayRoot.getPaddingTop() - overlayRoot.getPaddingBottom());
        int subtitleLineHeight = Math.max(1, subtitleView.getLineHeight());
        if (!translationEnabled || translationText.isEmpty()) {
            setCaptionLineCapacity(OverlayCaptionDisplayPolicy.recognitionLineCapacity(
                    available, subtitleLineHeight, false), 1);
            return;
        }
        int translationLineHeight = Math.max(1, translationView.getLineHeight());
        setCaptionLineCapacity(OverlayCaptionDisplayPolicy.recognitionLineCapacity(
                        available, subtitleLineHeight, true),
                OverlayCaptionDisplayPolicy.translationLineCapacity(
                        available, subtitleLineHeight, translationLineHeight));
    }

    private void setCaptionLineCapacity(int subtitleLines, int translationLines) {
        boolean sourceCapacityChanged = subtitleView.getMaxLines() != subtitleLines;
        subtitleView.setMaxLines(subtitleLines);
        translationView.setMaxLines(translationLines);
        if (sourceCapacityChanged) {
            renderSubtitleText();
        }
    }

    private void renderSubtitleText() {
        renderSubtitleText(recognitionChannel.currentUnitId, recognitionChannel.currentVersion);
    }

    private void renderSubtitleText(long unitId, long version) {
        if (subtitleView == null) {
            return;
        }
        int availableTextWidth = Math.max(1, currentOverlayWidth()
                - overlayRoot.getPaddingLeft() - overlayRoot.getPaddingRight()
                - subtitleView.getPaddingLeft() - subtitleView.getPaddingRight());
        int visibleLines = Math.max(1, subtitleView.getMaxLines());
        String display;
        if (visibleLines >= 2) {
            // For standard viewing with 2+ lines, preserve the complete natural utterance
            // rather than mangling the beginning with leading ellipses.
            display = lastRecognitionText;
        } else {
            // Constrained single-line fallback (for fixture / narrow probe compatibility)
            display = OverlayCaptionDisplayPolicy.recognitionText(
                    lastRecognitionText, value -> StaticLayout.Builder.obtain(
                                    value, 0, value.length(), subtitleView.getPaint(), availableTextWidth)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                            .setIncludePad(subtitleView.getIncludeFontPadding())
                            .setTextDirection(subtitleView.getTextMetricsParams().getTextDirection())
                            .setBreakStrategy(subtitleView.getBreakStrategy())
                            .setHyphenationFrequency(subtitleView.getHyphenationFrequency())
                            .setLineSpacing(subtitleView.getLineSpacingExtra(),
                                    subtitleView.getLineSpacingMultiplier())
                            .build().getLineCount() <= visibleLines, menuExpanded);
        }
        renderCaptionChannel(subtitleView, recognitionChannel, unitId, version, display);
    }

    boolean translationFitsPage(String value) {
        if (translationView == null || overlayRoot == null || value == null || value.isEmpty()) {
            return true;
        }
        int availableTextWidth = Math.max(1, currentOverlayWidth()
                - overlayRoot.getPaddingLeft() - overlayRoot.getPaddingRight()
                - translationView.getPaddingLeft() - translationView.getPaddingRight());
        int lineCount = translationPageMeasurements.lineCount(value, availableTextWidth,
                translationView.getTextMetricsParams(), translationView.getIncludeFontPadding(),
                () -> StaticLayout.Builder.obtain(value, 0, value.length(),
                                translationView.getPaint(), availableTextWidth)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(translationView.getIncludeFontPadding())
                        .setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
                        .build().getLineCount());
        // The candidate is non-empty even when the previous visible translation was empty.
        int lineCapacity = collapsedTranslationLineCapacity();
        return lineCount <= Math.max(1, lineCapacity);
    }

    private int collapsedTranslationLineCapacity() {
        if (translationView == null || subtitleView == null || overlayRoot == null) {
            return TRANSLATION_MAX_LINES;
        }
        int effectiveHeight = collapsedOverlayHeight > 0
                ? collapsedOverlayHeight : (layoutParams != null ? layoutParams.height : 0);
        if (effectiveHeight <= 0) {
            return TRANSLATION_MAX_LINES;
        }
        int available = Math.max(dp(36), effectiveHeight
                - overlayRoot.getPaddingTop() - overlayRoot.getPaddingBottom());
        int translationLineHeight = Math.max(1, translationView.getLineHeight());
        if (!translationEnabled) {
            return 1;
        }
        int subtitleLineHeight = Math.max(1, subtitleView.getLineHeight());
        return OverlayCaptionDisplayPolicy.translationLineCapacity(
                available, subtitleLineHeight, translationLineHeight);
    }

    private void refreshHeader() {
        String audioLabel = "internal".equals(audioSource) ? "内部音频" : "麦克风";
        String state = recognitionStatus == null || recognitionStatus.isEmpty()
                ? "待机" : conciseRecognitionStatus(recognitionStatus);
        if (locked) {
            headerView.setText("已固定 · 点击穿透 · " + state);
        } else {
            headerView.setText((menuExpanded ? "编辑中" : "可编辑")
                    + " · " + state + " · " + audioLabel);
        }
    }

    static String conciseRecognitionStatus(String status) {
        if (status == null) {
            return "";
        }
        if (status.startsWith("正在加载")) {
            return "加载模型";
        }
        if (status.startsWith("正在识别")) {
            return "识别中";
        }
        if (status.startsWith("正在监听")) {
            return "识别中";
        }
        return status;
    }

    boolean show() {
        if (!overlayAttached) {
            try {
                windowManager.addView(overlayRoot, layoutParams);
                overlayAttached = true;
                overlayRoot.post(this::reconcileOverlayPosition);
            } catch (RuntimeException error) {
                listener.onWindowFailure("添加悬浮窗失败", error);
                return false;
            }
        } else {
            updateLayout();
        }
        applyAppForegroundVisibility();
        return overlayAttached;
    }

    private void reconcileOverlayPosition() {
        if (!overlayAttached || overlayRoot.getWidth() <= 0 || overlayRoot.getHeight() <= 0) {
            return;
        }
        int oldX = layoutParams.x;
        int oldY = layoutParams.y;
        clampOverlayPosition();
        if (oldX != layoutParams.x || oldY != layoutParams.y) {
            updateLayout();
            SettingsBridge.putInt(context, AppSettings.PREF_OVERLAY_X, layoutParams.x);
            SettingsBridge.putInt(context, AppSettings.PREF_OVERLAY_Y, layoutParams.y);
        }
    }

    private void clampOverlayPosition() {
        Rect safeBounds = currentSafeBounds();
        int overlayWidth = Math.min(safeBounds.width(), currentOverlayWidth());
        int overlayHeight = Math.min(safeBounds.height(), currentOverlayHeight());
        int maximumX = Math.max(safeBounds.left, safeBounds.right - overlayWidth);
        int maximumY = Math.max(safeBounds.top, safeBounds.bottom - overlayHeight);
        layoutParams.x = Math.max(safeBounds.left, Math.min(maximumX, layoutParams.x));
        layoutParams.y = Math.max(safeBounds.top, Math.min(maximumY, layoutParams.y));
    }

    void updateLayout() {
        if (overlayAttached) {
            try {
                windowManager.updateViewLayout(overlayRoot, layoutParams);
            } catch (RuntimeException error) {
                listener.onWindowFailure("更新悬浮窗失败", error);
            }
        }
    }

    void hide() {
        if (overlayAttached) {
            try {
                windowManager.removeView(overlayRoot);
            } catch (RuntimeException ignored) {
            }
            overlayAttached = false;
        }
    }

    void onConfigurationChanged() {
        if (layoutParams == null || overlayRoot == null) {
            return;
        }
        cancelCaptionAnimations();
        Rect safeBounds = currentSafeBounds();
        int availableWidth = safeBounds.width();
        int availableHeight = safeBounds.height();
        int minimumWidth = Math.min(dp(MIN_OVERLAY_WIDTH_DP), availableWidth);
        if (!locked || layoutParams.width < Math.round(availableWidth * 0.60f)) {
            int newWidth = defaultOverlayWidth(availableWidth, availableHeight);
            layoutParams.width = newWidth;
            layoutParams.x = safeBounds.left + Math.max(0, (availableWidth - newWidth) / 2);
            layoutParams.y = safeBounds.top + defaultOverlayY(availableHeight, availableWidth);
        } else {
            layoutParams.width = Math.max(minimumWidth,
                    Math.min(availableWidth, currentOverlayWidth()));
        }
        if (!menuExpanded && layoutParams.height > 0) {
            layoutParams.height = Math.min(availableHeight, layoutParams.height);
            collapsedOverlayHeight = layoutParams.height;
        } else if (menuExpanded) {
            if (collapsedOverlayHeight > 0) {
                collapsedOverlayHeight = Math.min(availableHeight, collapsedOverlayHeight);
            }
            layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
        }
        if (overlayColorsExpanded) {
            rebuildOverlayColorOptions();
        }
        applyCaptionLineCapacity();
        renderSubtitleText();
        listener.onCaptionLayoutChanged();
        clampOverlayPosition();
        updateLayout();
        overlayRoot.post(() -> {
            reconcileOverlayPosition();
            persistOverlayBounds();
        });
    }

    /** Main-thread measurements remain valid only for the same width and text metrics. */
    static final class TranslationPageMeasureCache {
        private static final int CAPACITY = 32;
        private final LinkedHashMap<String, Integer> lineCounts =
                new LinkedHashMap<>(CAPACITY, 0.75f, true);
        private int width;
        private Object textMetrics;
        private boolean includeFontPadding;

        int lineCount(String text, int requestedWidth, Object requestedMetrics,
                      boolean requestedPadding, java.util.function.IntSupplier measure) {
            if (width != requestedWidth || includeFontPadding != requestedPadding
                    || !java.util.Objects.equals(textMetrics, requestedMetrics)) {
                lineCounts.clear();
                width = requestedWidth;
                textMetrics = requestedMetrics;
                includeFontPadding = requestedPadding;
            }
            Integer cached = lineCounts.get(text);
            if (cached != null) {
                return cached;
            }
            int measured = measure.getAsInt();
            lineCounts.put(text, measured);
            if (lineCounts.size() > CAPACITY) {
                lineCounts.remove(lineCounts.keySet().iterator().next());
            }
            return measured;
        }
    }
}
