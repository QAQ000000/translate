package app.lingualive.caption;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.text.LineBreaker;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Trace;
import android.provider.Settings;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Button;
import android.widget.TextView;

import java.io.File;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Collections;

public final class SubtitleOverlayService extends Service {
    public static final String ACTION_SHOW = "app.lingualive.caption.action.SHOW";
    public static final String ACTION_UPDATE = "app.lingualive.caption.action.UPDATE";
    public static final String ACTION_START_CAPTURE =
            "app.lingualive.caption.action.START_CAPTURE";
    public static final String ACTION_UPDATE_CONFIG =
            "app.lingualive.caption.action.UPDATE_CONFIG";
    public static final String ACTION_HIDE = "app.lingualive.caption.action.HIDE";
    public static final String ACTION_STOP_CAPTURE = "app.lingualive.caption.action.STOP_CAPTURE";
    public static final String ACTION_UPDATE_SUBTITLE_ORDER =
            "app.lingualive.caption.action.UPDATE_SUBTITLE_ORDER";
    public static final String ACTION_UPDATE_APPEARANCE =
            "app.lingualive.caption.action.UPDATE_APPEARANCE";
    public static final String ACTION_SET_OVERLAY_LOCK =
            "app.lingualive.caption.action.SET_OVERLAY_LOCK";
    public static final String ACTION_SET_APP_FOREGROUND =
            "app.lingualive.caption.action.SET_APP_FOREGROUND";
    public static final String ACTION_RESET_OVERLAY_BOUNDS =
            "app.lingualive.caption.action.RESET_OVERLAY_BOUNDS";
    public static final String ACTION_UPDATE_DIAGNOSTIC_LOG =
            "app.lingualive.caption.action.UPDATE_DIAGNOSTIC_LOG";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_FONT_SIZE = "font_size";
    public static final String EXTRA_COLOR = "color";
    public static final String EXTRA_TEXT_SHADOW_ENABLED = "text_shadow_enabled";
    public static final String EXTRA_LOCKED = "locked";
    public static final String EXTRA_TRANSLATION_ENABLED = "translation_enabled";
    public static final String EXTRA_TRANSLATION_ON_TOP = "translation_on_top";
    public static final String EXTRA_TRANSLATION_TEXT = "translation_text";
    public static final String EXTRA_ASR_MODEL = "asr_model";
    public static final String EXTRA_TRANSLATION_MODEL = "translation_model";
    public static final String EXTRA_INPUT_LANGUAGE = "input_language";
    public static final String EXTRA_TARGET_LANGUAGE = "target_language";
    public static final String EXTRA_AUDIO_SOURCE = "audio_source";
    public static final String EXTRA_RECOGNITION_ENABLED = "recognition_enabled";
    public static final String EXTRA_ASR_MODEL_PATH = "asr_model_path";
    public static final String EXTRA_ASR_MODEL_DIRECTORY = "asr_model_directory";
    public static final String EXTRA_ASR_ENGINE = "asr_engine";
    public static final String EXTRA_ASR_FORMAT = "asr_format";
    public static final String EXTRA_ASR_SOURCE_LANGUAGE = "asr_source_language";
    public static final String EXTRA_ASR_LANGUAGES = "asr_languages";
    public static final String EXTRA_TRANSLATION_MODEL_PATH = "translation_model_path";
    public static final String EXTRA_TRANSLATION_MODEL_DIRECTORY = "translation_model_directory";
    public static final String EXTRA_TRANSLATION_ENGINE = "translation_engine";
    public static final String EXTRA_TRANSLATION_FORMAT = "translation_format";
    public static final String EXTRA_TRANSLATION_SOURCE_LANGUAGE = "translation_source_language";
    public static final String EXTRA_TRANSLATION_TARGET_LANGUAGE = "translation_target_language";
    public static final String EXTRA_TRANSLATION_LANGUAGES = "translation_languages";
    public static final String EXTRA_ASR_CPU_MASK = "asr_cpu_mask";
    public static final String EXTRA_TRANSLATION_CPU_MASK = "translation_cpu_mask";
    public static final String EXTRA_MEDIA_PROJECTION_RESULT_CODE = "media_projection_result_code";
    public static final String EXTRA_MEDIA_PROJECTION_DATA = "media_projection_data";
    public static final String EXTRA_APP_FOREGROUND = "app_foreground";
    public static final String EXTRA_APP_FOREGROUND_TOKEN_BUNDLE = "app_foreground_token_bundle";
    public static final String EXTRA_APP_FOREGROUND_TOKEN = "app_foreground_token";
    public static final String EXTRA_CAPTURE_GENERATION = "capture_generation";
    public static final String EXTRA_DIAGNOSTIC_LOG_ENABLED = "diagnostic_log_enabled";

    private static final String CHANNEL_ID = "subtitle_overlay";
    private static final String SCHEDULE_TAG = "LinguaLive.Schedule";
    private static final int NOTIFICATION_ID = 101;
    private static final long TRANSLATION_RESULT_HOLD_MS = 1500L;
    private static final long DRAFT_TRANSLATION_RESULT_HOLD_MS = 80L;
    private static final long STABLE_PENDING_DRAIN_MS = 1_200L;
    private static final long STABLE_PENDING_FORCE_DRAIN_MS = 2_800L;
    private static final long PARTIAL_DRAIN_DELAY_MS = 32L;
    private static final long PARTIAL_SUMMARY_INTERVAL = 50L;
    private static final long GRACEFUL_TRANSLATION_DRAIN_MS = 3_000L;
    private static final long GRACEFUL_TRANSLATION_POLL_MS = 50L;
    private static final int REMOTE_STABLE_TRANSLATION_CHARACTERS = 120;
    private static final int REMOTE_DRAFT_TRANSLATION_CHARACTERS = 64;
    private static final int TRANSLATION_MAX_LINES = 2;
    private static final int MAXIMUM_CONSUMED_RECOGNITION_EVENTS = 2_048;
    private static final int RESIZE_NONE = OverlayResizePolicy.NONE;
    private static final int RESIZE_LEFT = OverlayResizePolicy.LEFT;
    private static final int RESIZE_TOP = OverlayResizePolicy.TOP;
    private static final int RESIZE_RIGHT = OverlayResizePolicy.RIGHT;
    private static final int RESIZE_BOTTOM = OverlayResizePolicy.BOTTOM;
    private static final int RESIZE_HANDLE_DP = 48;
    private static final int MIN_OVERLAY_WIDTH_DP = 160;
    private static final int MIN_OVERLAY_HEIGHT_DP = 84;
    // Android S+ only forwards touches through a non-touchable overlay at or below this alpha.
    private static final float CLICK_THROUGH_ALPHA = 0.79f;

    private WindowManager windowManager;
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
    private SharedPreferences preferences;
    private Handler mainHandler;
    private RealtimeRecognitionController recognitionController;
    private RealtimeRecognitionController drainingRecognitionController;
    private Runnable pendingGracefulRecognitionStopCompletion;
    private RealtimeTranslationController translationController;
    private DiagnosticLogCapture diagnosticLogCapture;
    private MediaProjection mediaProjection;
    private boolean overlayAttached;
    private boolean appForeground;
    private IBinder appForegroundToken;
    private final IBinder.DeathRecipient appForegroundDeathRecipient = () -> {
        if (mainHandler != null) {
            mainHandler.post(() -> {
                appForeground = false;
                clearAppForegroundToken();
                applyAppForegroundVisibility();
            });
        }
    };
    private boolean locked;
    private boolean menuExpanded;
    private boolean overlayColorsExpanded;
    private boolean translationEnabled;
    private boolean translationOnTop;
    private String translationModel = "";
    private String inputLanguage = "auto";
    private String targetLanguage = "zh-CN";
    private String audioSource = "microphone";
    private String recognitionStatus = "";
    private String lastRecognitionText = "";
    private String translationStatus = "";
    private String lastTranslationText = "";
    private String committedTranslationText = "";
    private String latestCommittedTranslationText = "";
    private String draftTranslationText = "";
    private String activeTranslationSource = "";
    private String previousFinalClause = "";
    private boolean translationInFlight;
    private boolean translationResultReady;
    private boolean activeTranslationStable;
    private boolean activeTranslationEndpoint;
    private TranslationRequestQueue.Request activeTranslationRequest;
    private TranslationControllerConfig translationControllerConfig;
    private boolean semanticStableBatching;
    private boolean semanticDraftEnabled;
    private boolean captureStartAllowed = true;
    private final TranslationRequestQueue translationRequests =
            new TranslationRequestQueue();
    private final SemanticTranslationBuffer semanticTranslationBuffer =
            new SemanticTranslationBuffer();
    private final StableSourceBuffer stableSourceBuffer = new StableSourceBuffer();
    private final ExactTranslationCache remoteTranslationResultCache =
            new ExactTranslationCache(64);
    private final StreamingTranslationPolicy.DraftGate draftTranslationGate =
            new StreamingTranslationPolicy.DraftGate();
    private long recognitionGeneration;
    private long gracefulStopSequence;
    private long activeCaptureGeneration;
    private long translationGeneration;
    private long translationRequestGeneration;
    private long activeTranslationRequestGeneration;
    private long translationControllerEpoch;
    private long activeTranslationControllerRequestId = -1L;
    private long supersededTranslationDraftRequestId = -1L;
    private int consecutiveTranslationFailures;
    private long translationCircuitOpenUntilMs;
    private final TranslationProductionControl translationProductionControl =
            new TranslationProductionControl();
    private final Set<String> consumedRecognitionEvents =
            Collections.synchronizedSet(new LinkedHashSet<>());
    private int activeFontSize = 26;
    private int activeColorIndex;
    private int activeSubtitleColor = Color.WHITE;
    private boolean activeCustomColor;
    private boolean activeTextShadow = true;
    private int activeForegroundCaptureType;
    private final Runnable advanceTranslationRunnable = this::advancePendingTranslation;
    private final Runnable recoverTranslationRunnable = this::recoverTranslationController;
    private final Runnable stablePendingDrainRunnable = this::drainStablePending;
    private final Runnable shortEndpointDrainRunnable = this::drainShortEndpointPending;
    private long stablePendingSinceMs;
    private long stablePendingFirstSeenMs;
    private String stablePendingSnapshot = "";
    private long stableDrainSequence;
    private boolean shortEndpointPending;
    private String shortEndpointSnapshot = "";
    private long shortEndpointDrainSequence;
    private long droppedStableTranslationRequests;
    private final Runnable partialDrainRunnable = this::drainRecognitionPartial;
    private final Runnable remotePartialDrainRunnable = this::drainRemoteTranslationPartial;
    private final LatestOnlySlot<PendingRecognitionPartial> recognitionPartialSlot =
            new LatestOnlySlot<>();
    private final LatestOnlySlot<PendingRemoteTranslationPartial> remotePartialSlot =
            new LatestOnlySlot<>();
    private final PartialSequenceGate partialSequenceGate = new PartialSequenceGate();
    private long appliedPartialCount;
    private long staleRejectedPartialCount;
    private int startX;
    private int startY;
    private int startWidth;
    private int startHeight;
    private int collapsedOverlayHeight = WindowManager.LayoutParams.WRAP_CONTENT;
    private float downRawX;
    private float downRawY;
    private int resizeHandle = RESIZE_NONE;
    private boolean resizing;
    private final Paint resizeChromePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final MediaProjection.Callback mediaProjectionCallback =
            new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    activeCaptureGeneration = SettingsBridge.updateCaptureState(
                            SubtitleOverlayService.this, false,
                            MainActivity.RUNTIME_ERROR, "内部音频授权已结束");
                    mediaProjection = null;
                    stopRecognition();
                    stopTranslation();
                    recognitionStatus = "内部音频授权已结束";
                    translationStatus = "等待本地识别";
                    refreshHeader();
                    updateTranslationView();
                    publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                            "内部音频授权已结束", false);
                    startOverlayForeground();
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        preferences = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
        createNotificationChannel();
        if (!startOverlayForeground()) {
            activeCaptureGeneration = SettingsBridge.updateCaptureState(
                    this, false, MainActivity.RUNTIME_ERROR, "无法启动字幕前台服务");
            stopSelf();
        }
        buildOverlay();
        diagnosticLogCapture = new DiagnosticLogCapture(this);
        diagnosticLogCapture.sync(SettingsBridge.getBoolean(
                this, MainActivity.PREF_DIAGNOSTIC_LOG_ENABLED, false));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_SHOW : intent.getAction();
        if (intent == null) {
            activeCaptureGeneration = SettingsBridge.updateCaptureState(
                    this, false, MainActivity.RUNTIME_STOPPED, "");
        }
        if (ACTION_HIDE.equals(action)) {
            long commandGeneration = intent == null ? -1L
                    : intent.getLongExtra(EXTRA_CAPTURE_GENERATION, -1L);
            long currentGeneration = SettingsBridge.getLong(
                    this, MainActivity.PREF_CAPTURE_GENERATION, 0L);
            if (commandGeneration < 0L) {
                activeCaptureGeneration = SettingsBridge.updateCaptureState(
                        this, false, MainActivity.RUNTIME_STOPPED, "");
            } else if (commandGeneration != currentGeneration) {
                stopIfIdleStart(startId);
                return START_NOT_STICKY;
            } else {
                activeCaptureGeneration = commandGeneration;
            }
            hideOverlay();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP_CAPTURE.equals(action)) {
            long commandGeneration = intent == null ? -1L
                    : intent.getLongExtra(EXTRA_CAPTURE_GENERATION, -1L);
            long currentGeneration = SettingsBridge.getLong(
                    this, MainActivity.PREF_CAPTURE_GENERATION, 0L);
            if (commandGeneration < 0L) {
                commandGeneration = SettingsBridge.updateCaptureState(
                        this, false, MainActivity.RUNTIME_STOPPED, "");
            } else if (commandGeneration != currentGeneration) {
                stopIfIdleStart(startId);
                return START_NOT_STICKY;
            }
            activeCaptureGeneration = commandGeneration;
            requestGracefulRecognitionStop(() -> drainTranslationBeforeStop(() -> {
                stopMediaProjection();
                activeForegroundCaptureType = 0;
                publishRecognitionRuntime(MainActivity.RUNTIME_STOPPED, "", false);
                startOverlayForeground();
                if (!overlayAttached) {
                    stopForeground(true);
                    stopSelf();
                    return;
                }
                recognitionStatus = "";
                refreshHeader();
            }));
            return START_STICKY;
        }
        if (ACTION_SET_APP_FOREGROUND.equals(action)) {
            appForeground = intent != null && intent.getBooleanExtra(EXTRA_APP_FOREGROUND, false);
            updateAppForegroundToken(intent);
            applyAppForegroundVisibility();
            if (!overlayAttached && recognitionController == null) {
                stopIfIdleStart(startId);
                return START_NOT_STICKY;
            }
            return START_STICKY;
        }
        if (ACTION_SET_OVERLAY_LOCK.equals(action)) {
            if (!overlayAttached) {
                return START_NOT_STICKY;
            }
            locked = intent != null && intent.getBooleanExtra(EXTRA_LOCKED,
                    SettingsBridge.getBoolean(this, "locked", false));
            SettingsBridge.putBoolean(this, "locked", locked);
            if (locked) {
                menuExpanded = false;
                overlayMenu.setVisibility(View.GONE);
                hideOverlayColorOptions();
                layoutParams.height = collapsedOverlayHeight;
                applyCaptionLineCapacity();
                renderSubtitleText();
                reflowTranslationPage();
            }
            applyLockStateToWindow();
            refreshHeader();
            startOverlayForeground();
            overlayRoot.post(this::reconcileOverlayPosition);
            return START_STICKY;
        }
        if (ACTION_UPDATE_APPEARANCE.equals(action)) {
            if (!overlayAttached) {
                return START_NOT_STICKY;
            }
            applyAppearanceIntent(intent);
            return START_STICKY;
        }
        if (ACTION_RESET_OVERLAY_BOUNDS.equals(action)) {
            if (!overlayAttached) {
                return START_NOT_STICKY;
            }
            resetOverlayBounds();
            return START_STICKY;
        }
        if (ACTION_UPDATE_SUBTITLE_ORDER.equals(action)) {
            if (!overlayAttached) {
                return START_NOT_STICKY;
            }
            translationOnTop = intent != null && intent.getBooleanExtra(
                    EXTRA_TRANSLATION_ON_TOP, SettingsBridge.getBoolean(this,
                            MainActivity.PREF_TRANSLATION_ON_TOP, false));
            applySubtitleDisplayOrder();
            updateLayout();
            overlayRoot.post(this::reconcileOverlayPosition);
            return START_STICKY;
        }
        if (ACTION_UPDATE_DIAGNOSTIC_LOG.equals(action)) {
            boolean enabled = intent != null && intent.getBooleanExtra(
                    EXTRA_DIAGNOSTIC_LOG_ENABLED, SettingsBridge.getBoolean(
                            this, MainActivity.PREF_DIAGNOSTIC_LOG_ENABLED, false));
            if (diagnosticLogCapture != null) {
                diagnosticLogCapture.sync(enabled);
            }
            return START_STICKY;
        }
        if (!Settings.canDrawOverlays(this)) {
            activeCaptureGeneration = SettingsBridge.updateCaptureState(
                    this, false, MainActivity.RUNTIME_ERROR, "悬浮窗权限不可用");
            stopSelf();
            return START_NOT_STICKY;
        }
        long commandGeneration = intent == null ? -1L
                : intent.getLongExtra(EXTRA_CAPTURE_GENERATION, -1L);
        long currentGeneration = SettingsBridge.getLong(
                this, MainActivity.PREF_CAPTURE_GENERATION, 0L);
        boolean captureAction = ACTION_START_CAPTURE.equals(action)
                || ACTION_UPDATE_CONFIG.equals(action);
        boolean captureDesired = SettingsBridge.getBoolean(
                this, MainActivity.PREF_CAPTURE_DESIRED, false);
        if (captureAction && (commandGeneration != currentGeneration || !captureDesired)) {
            stopIfIdleStart(startId);
            return START_NOT_STICKY;
        }
        activeCaptureGeneration = currentGeneration;
        captureStartAllowed = ACTION_START_CAPTURE.equals(action)
                || (ACTION_UPDATE_CONFIG.equals(action)
                && recognitionController != null && recognitionController.isRunning());
        applyIntent(intent);
        configureTranslation(intent);
        if (ACTION_START_CAPTURE.equals(action)
                || (ACTION_UPDATE_CONFIG.equals(action) && captureStartAllowed)) {
            configureRecognition(intent);
        }
        if (!showOverlay()) {
            return START_NOT_STICKY;
        }
        startOverlayForeground();
        return START_STICKY;
    }

    private void stopIfIdleStart(int startId) {
        if (overlayAttached || recognitionController != null || mediaProjection != null) {
            return;
        }
        Log.w("LinguaLive.Overlay", "stop_idle_start start_id=" + startId
                + " action=stale_or_unrequested_capture");
        stopForeground(true);
        stopSelf(startId);
    }

    private void updateAppForegroundToken(Intent intent) {
        clearAppForegroundToken();
        if (!appForeground || intent == null) {
            return;
        }
        Bundle bundle = intent.getBundleExtra(EXTRA_APP_FOREGROUND_TOKEN_BUNDLE);
        IBinder token = bundle == null ? null : bundle.getBinder(EXTRA_APP_FOREGROUND_TOKEN);
        if (token == null) {
            appForeground = false;
            return;
        }
        try {
            token.linkToDeath(appForegroundDeathRecipient, 0);
            appForegroundToken = token;
        } catch (android.os.RemoteException ignored) {
            appForeground = false;
        }
    }

    private void clearAppForegroundToken() {
        IBinder token = appForegroundToken;
        appForegroundToken = null;
        if (token != null) {
            token.unlinkToDeath(appForegroundDeathRecipient, 0);
        }
    }

    @Override
    public void onDestroy() {
        clearAppForegroundToken();
        stopRecognition();
        stopTranslation();
        stopMediaProjection();
        hideOverlayViewOnly();
        if (diagnosticLogCapture != null) {
            diagnosticLogCapture.stop();
            diagnosticLogCapture = null;
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (layoutParams == null || overlayRoot == null) {
            return;
        }
        Rect safeBounds = currentSafeBounds();
        int availableWidth = safeBounds.width();
        int availableHeight = safeBounds.height();
        int minimumWidth = Math.min(dp(MIN_OVERLAY_WIDTH_DP), availableWidth);
        layoutParams.width = Math.max(minimumWidth,
                Math.min(availableWidth, currentOverlayWidth()));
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
        reflowTranslationPage();
        clampOverlayPosition();
        updateLayout();
        overlayRoot.post(() -> {
            reconcileOverlayPosition();
            persistOverlayBounds();
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void buildOverlay() {
        overlayRoot = new LinearLayout(this) {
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
        overlayRoot.setPadding(dp(18), dp(12), dp(18), dp(14));
        overlayRoot.setBackgroundColor(Color.TRANSPARENT);
        overlayRoot.setOnClickListener(view -> toggleOverlayMenu());

        headerView = new TextView(this);
        headerView.setTextColor(Color.rgb(166, 235, 192));
        headerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        headerView.setMaxLines(1);
        headerView.setEllipsize(TextUtils.TruncateAt.END);
        headerView.setVisibility(View.GONE);
        overlayRoot.addView(headerView);

        captionStack = new LinearLayout(this);
        captionStack.setOrientation(LinearLayout.VERTICAL);
        overlayRoot.addView(captionStack);

        subtitleView = new TextView(this);
        subtitleView.setTextColor(Color.WHITE);
        subtitleView.setLineSpacing(dp(3), 1f);
        subtitleView.setPadding(0, dp(5), 0, 0);
        subtitleView.setMaxLines(3);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        captionStack.addView(subtitleView);

        translationView = new TextView(this);
        translationView.setTextColor(Color.rgb(205, 220, 211));
        translationView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        translationView.setPadding(0, dp(5), 0, 0);
        translationView.setMaxLines(TRANSLATION_MAX_LINES);
        translationView.setEllipsize(TextUtils.TruncateAt.END);
        translationView.setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE);
        captionStack.addView(translationView);

        overlayMenu = new LinearLayout(this);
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
        Button appButton = menuButton("设置", this::openControlApp);
        appButton.setContentDescription("打开实时字幕设置");
        secondMenuRow.addView(appButton);
        Button closeButton = menuButton("关闭", this::closeOverlayFromMenu);
        closeButton.setContentDescription("停止识别翻译并关闭悬浮字幕");
        secondMenuRow.addView(closeButton);
        overlayMenu.addView(secondMenuRow, marginTop(dp(4)));
        overlayRoot.addView(overlayMenu);

        overlayColorOptions = new HorizontalScrollView(this);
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
        int savedWidth = preferences.getInt("overlay_width", defaultWidth);
        int initialWidth = Math.max(minimumWidth, Math.min(availableWidth, savedWidth));
        int savedHeight = preferences.getInt("overlay_height",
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
        layoutParams.x = preferences.getInt("overlay_x",
                safeBounds.left + Math.max(0, (availableWidth - initialWidth) / 2));
        layoutParams.y = preferences.getInt("overlay_y",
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
        return OverlayResizePolicy.handleAt(currentOverlayWidth(), currentOverlayHeight(),
                event.getX(), event.getY(), dp(RESIZE_HANDLE_DP), !menuExpanded);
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
            reflowTranslationPage();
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
            reflowTranslationPage();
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
                dp(5), dp(5), resizeChromePaint);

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
        float density = getResources().getDisplayMetrics().density;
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
        SettingsBridge.putInt(this, "overlay_x", layoutParams.x);
        SettingsBridge.putInt(this, "overlay_y", layoutParams.y);
        SettingsBridge.putInt(this, "overlay_width", layoutParams.width);
        int persistedHeight = menuExpanded && collapsedOverlayHeight > 0
                ? collapsedOverlayHeight : layoutParams.height;
        SettingsBridge.putInt(this, "overlay_height", persistedHeight);
    }

    private int defaultOverlayWidth(int availableWidth) {
        int minimumWidth = Math.min(dp(MIN_OVERLAY_WIDTH_DP), availableWidth);
        return Math.min(dp(320), Math.max(minimumWidth, availableWidth - dp(36)));
    }

    private int defaultOverlayY(int availableHeight) {
        return Math.max(0, Math.round(availableHeight * 0.66f));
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

        if (attachedInsets == null && getResources().getConfiguration().orientation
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
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        return new Rect(0, 0, Math.max(1, metrics.widthPixels),
                Math.max(1, metrics.heightPixels));
    }

    private int systemBarDimension(String name) {
        int resourceId = getResources().getIdentifier(name, "dimen", "android");
        return resourceId == 0 ? 0 : getResources().getDimensionPixelSize(resourceId);
    }

    private void resetOverlayBounds() {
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
        reflowTranslationPage();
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
        Button button = new Button(this);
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
        LinearLayout row = new LinearLayout(this);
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

    private void openControlApp() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    private void toggleOverlayMenu() {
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
        reflowTranslationPage();
        updateEditorChrome();
        refreshHeader();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    private void toggleOverlayLock() {
        locked = !locked;
        SettingsBridge.putBoolean(this, "locked", locked);
        if (locked) {
            menuExpanded = false;
            overlayMenu.setVisibility(View.GONE);
            hideOverlayColorOptions();
            layoutParams.height = collapsedOverlayHeight;
            applyCaptionLineCapacity();
            renderSubtitleText();
            reflowTranslationPage();
        }
        applyLockStateToWindow();
        refreshHeader();
        startOverlayForeground();
        overlayRoot.post(this::reconcileOverlayPosition);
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
        background.setColor(Color.TRANSPARENT);
        background.setCornerRadius(dp(5));
        boolean editorVisible = menuExpanded && !locked;
        if (editorVisible) {
            background.setStroke(dp(2), Color.argb(220, 77, 216, 164));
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
        SettingsBridge.putInt(this, "font_size", activeFontSize);
        applyCaptionAppearance();
        renderSubtitleText();
        reflowTranslationPage();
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
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int index = 0; index < SubtitleColorPalette.PRESET_COLORS.length; index++) {
            final int selectedIndex = index;
            boolean selected = !activeCustomColor && activeColorIndex == index;
            String colorName = SubtitleColorPalette.nameForIndex(index);
            Button swatch = new Button(this);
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
        SettingsBridge.putInt(this, SubtitleColorPalette.PREF_INDEX, activeColorIndex);
        SettingsBridge.putInt(this, SubtitleColorPalette.PREF_COLOR, activeSubtitleColor);
        SettingsBridge.putBoolean(this, SubtitleColorPalette.PREF_IS_CUSTOM, false);
        applyCaptionAppearance();
        hideOverlayColorOptions();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    private void toggleAudioSource() {
        audioSource = "internal".equals(audioSource) ? "microphone" : "internal";
        SettingsBridge.putString(this, "audio_source", audioSource);
        recognitionStatus = "音源已切换，请在 App 中重新开始识别";
        stopRecognition();
        stopTranslation();
        stopMediaProjection();
        publishRecognitionRuntime(MainActivity.RUNTIME_STOPPED, "", false);
        startOverlayForeground();
        refreshHeader();
    }

    private void toggleSubtitleDisplayOrder() {
        translationOnTop = !translationOnTop;
        SettingsBridge.putBoolean(this, MainActivity.PREF_TRANSLATION_ON_TOP,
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

    private void applyIntent(Intent intent) {
        appForeground = intent != null
                && intent.getBooleanExtra(EXTRA_APP_FOREGROUND, appForeground);
        updateAppForegroundToken(intent);
        String fallbackText = preferences.getString("preview_text", "现在开始说话，识别结果会显示在这里。");
        String subtitle = intent == null ? fallbackText : intent.getStringExtra(EXTRA_TEXT);
        if (subtitle == null || subtitle.trim().isEmpty()) {
            subtitle = fallbackText;
        }
        int size = intent == null
                ? preferences.getInt("font_size", 26)
                : intent.getIntExtra(EXTRA_FONT_SIZE, preferences.getInt("font_size", 26));
        int persistedColorIndex = SettingsBridge.getInt(this,
                SubtitleColorPalette.PREF_INDEX, 0);
        int fallbackColor = SettingsBridge.getInt(this, SubtitleColorPalette.PREF_COLOR,
                SubtitleColorPalette.colorForIndex(persistedColorIndex));
        int color = intent == null ? fallbackColor : intent.getIntExtra(EXTRA_COLOR, fallbackColor);
        activeFontSize = Math.max(18, Math.min(42, size));
        activeColorIndex = SubtitleColorPalette.clampIndex(persistedColorIndex);
        activeSubtitleColor = color;
        activeCustomColor = SettingsBridge.getBoolean(this,
                SubtitleColorPalette.PREF_IS_CUSTOM, false);
        activeTextShadow = intent == null
                ? SettingsBridge.getBoolean(this, MainActivity.PREF_TEXT_SHADOW_ENABLED, true)
                : intent.getBooleanExtra(EXTRA_TEXT_SHADOW_ENABLED,
                SettingsBridge.getBoolean(this, MainActivity.PREF_TEXT_SHADOW_ENABLED, true));
        locked = intent == null
                ? preferences.getBoolean("locked", false)
                : intent.getBooleanExtra(EXTRA_LOCKED, preferences.getBoolean("locked", false));
        if (locked) {
            menuExpanded = false;
            overlayMenu.setVisibility(View.GONE);
            hideOverlayColorOptions();
            applyCaptionLineCapacity();
            renderSubtitleText();
            reflowTranslationPage();
        }
        applyLockStateToWindow();
        translationEnabled = intent == null
                ? preferences.getBoolean("translation_enabled", false)
                : intent.getBooleanExtra(EXTRA_TRANSLATION_ENABLED,
                preferences.getBoolean("translation_enabled", false));
        boolean persistedTranslationOnTop = SettingsBridge.getBoolean(this,
                MainActivity.PREF_TRANSLATION_ON_TOP, false);
        translationOnTop = intent == null
                ? persistedTranslationOnTop
                : intent.getBooleanExtra(EXTRA_TRANSLATION_ON_TOP,
                persistedTranslationOnTop);
        applySubtitleDisplayOrder();
        String translation = intent == null ? null : intent.getStringExtra(EXTRA_TRANSLATION_TEXT);
        if (translation != null) {
            lastTranslationText = translation.trim();
            committedTranslationText = lastTranslationText;
            latestCommittedTranslationText = lastTranslationText;
            draftTranslationText = "";
        }
        String requestedTranslationModel = intent == null ? null
                : intent.getStringExtra(EXTRA_TRANSLATION_MODEL);
        translationModel = requestedTranslationModel == null
                ? preferences.getString("translation_model_id", "") : requestedTranslationModel;
        String requestedInputLanguage = intent == null ? null
                : intent.getStringExtra(EXTRA_INPUT_LANGUAGE);
        inputLanguage = normalizeInputLanguage(requestedInputLanguage == null
                ? preferences.getString("input_language", "auto") : requestedInputLanguage);
        String requestedTargetLanguage = intent == null ? null
                : intent.getStringExtra(EXTRA_TARGET_LANGUAGE);
        targetLanguage = requestedTargetLanguage == null
                ? preferences.getString("target_language", "zh-CN") : requestedTargetLanguage;
        String requestedAudioSource = intent == null ? null
                : intent.getStringExtra(EXTRA_AUDIO_SOURCE);
        audioSource = requestedAudioSource == null
                ? preferences.getString("audio_source", "microphone") : requestedAudioSource;
        if (targetLanguage == null || targetLanguage.trim().isEmpty()) {
            targetLanguage = "zh-CN";
        }
        if (audioSource == null || audioSource.trim().isEmpty()) {
            audioSource = "microphone";
        }

        if (!translationInFlight) {
            setSubtitleText(subtitle);
        }
        applyCaptionAppearance();
        refreshHeader();
        updateTranslationView();
    }

    /** Updates only visual properties so live text and model sessions remain untouched. */
    private void applyAppearanceIntent(Intent intent) {
        int persistedColorIndex = SettingsBridge.getInt(this,
                SubtitleColorPalette.PREF_INDEX, 0);
        int fallbackColor = SettingsBridge.getInt(this, SubtitleColorPalette.PREF_COLOR,
                SubtitleColorPalette.colorForIndex(persistedColorIndex));
        int size = intent == null ? activeFontSize
                : intent.getIntExtra(EXTRA_FONT_SIZE, activeFontSize);
        int color = intent == null ? fallbackColor
                : intent.getIntExtra(EXTRA_COLOR, fallbackColor);
        boolean textShadow = intent == null
                ? activeTextShadow
                : intent.getBooleanExtra(EXTRA_TEXT_SHADOW_ENABLED,
                SettingsBridge.getBoolean(this, MainActivity.PREF_TEXT_SHADOW_ENABLED, true));
        activeFontSize = Math.max(18, Math.min(42, size));
        activeColorIndex = SubtitleColorPalette.clampIndex(persistedColorIndex);
        activeCustomColor = SettingsBridge.getBoolean(this,
                SubtitleColorPalette.PREF_IS_CUSTOM, false);
        activeSubtitleColor = color;
        activeTextShadow = textShadow;
        applyCaptionAppearance();
        renderSubtitleText();
        reflowTranslationPage();
        refreshHeader();
        updateLayout();
        overlayRoot.post(this::reconcileOverlayPosition);
    }

    private void updateTranslationView() {
        if (translationEnabled) {
            if (lastTranslationText.isEmpty() && !menuExpanded) {
                translationView.setText("");
                translationView.setVisibility(View.GONE);
                applyCaptionLineCapacity();
                return;
            }
            translationView.setVisibility(View.VISIBLE);
            if (!lastTranslationText.isEmpty()) {
                translationView.setText(lastTranslationText);
            } else if (!translationStatus.isEmpty()) {
                translationView.setText("翻译 · " + translationStatus);
            } else if (translationModel != null && !translationModel.trim().isEmpty()) {
                translationView.setText("翻译已开启 · 等待本地识别（目标：" + targetLanguage + "）");
            } else {
                translationView.setText("翻译已开启 · 尚未选择可用翻译模型（目标：" + targetLanguage + "）");
            }
        } else {
            translationView.setVisibility(View.GONE);
        }
        applyCaptionLineCapacity();
    }

    private void applyCaptionAppearance() {
        if (subtitleView == null || translationView == null) {
            return;
        }
        subtitleView.setTextColor(activeSubtitleColor);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, activeFontSize);
        translationView.setTextColor(Color.argb(225, Color.red(activeSubtitleColor),
                Color.green(activeSubtitleColor), Color.blue(activeSubtitleColor)));
        translationView.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                Math.max(14, Math.round(activeFontSize * 0.78f)));
        applyTextShadow(headerView, 3, 0, 1, Color.argb(220, 0, 0, 0));
        applyTextShadow(subtitleView, 6, 1, 2, Color.argb(230, 0, 0, 0));
        applyTextShadow(translationView, 4, 1, 1, Color.argb(220, 0, 0, 0));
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
            subtitleView.setMaxLines(1);
            translationView.setMaxLines(1);
            subtitleView.setEllipsize(TextUtils.TruncateAt.START);
            translationView.setEllipsize(TextUtils.TruncateAt.START);
            return;
        }
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        translationView.setEllipsize(TextUtils.TruncateAt.END);
        int effectiveHeight = menuExpanded && collapsedOverlayHeight > 0
                ? collapsedOverlayHeight
                : (layoutParams != null ? layoutParams.height : 0);
        if (effectiveHeight <= 0) {
            subtitleView.setMaxLines(3);
            translationView.setMaxLines(TRANSLATION_MAX_LINES);
            return;
        }
        int available = Math.max(dp(36), effectiveHeight
                - overlayRoot.getPaddingTop() - overlayRoot.getPaddingBottom());
        int subtitleLineHeight = Math.max(1, subtitleView.getLineHeight());
        if (!translationEnabled || lastTranslationText.isEmpty()) {
            subtitleView.setMaxLines(Math.max(1, Math.min(12,
                    available / subtitleLineHeight)));
            translationView.setMaxLines(1);
            return;
        }
        int translationLineHeight = Math.max(1, translationView.getLineHeight());
        int subtitleBudget = Math.round(available * 0.56f);
        int subtitleLines = Math.max(1, Math.min(10, subtitleBudget / subtitleLineHeight));
        int translationBudget = Math.max(translationLineHeight,
                available - subtitleLines * subtitleLineHeight);
        int translationLines = Math.max(1, Math.min(8,
                translationBudget / translationLineHeight));
        subtitleView.setMaxLines(subtitleLines);
        translationView.setMaxLines(translationLines);
    }

    private void configureTranslation(Intent intent) {
        if (!translationEnabled) {
            stopTranslation();
            translationStatus = "";
            clearTranslationHistory();
            updateTranslationView();
            return;
        }
        boolean recognitionRequested = intent != null
                && intent.getBooleanExtra(EXTRA_RECOGNITION_ENABLED, false);
        if (!recognitionRequested) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "等待本地识别";
            updateTranslationView();
            return;
        }
        String engineName = intent.getStringExtra(EXTRA_TRANSLATION_ENGINE);
        boolean anthropicRemote = "anthropic-remote".equalsIgnoreCase(engineName);
        boolean openAiRemote = "openai-responses-remote".equalsIgnoreCase(engineName);
        if (anthropicRemote || openAiRemote) {
            configureRemoteTranslation(openAiRemote
                    ? RemoteApiFormat.OPENAI_RESPONSES
                    : RemoteApiFormat.ANTHROPIC_MESSAGES);
            return;
        }
        String modelPath = intent == null ? null : intent.getStringExtra(EXTRA_TRANSLATION_MODEL_PATH);
        if (modelPath == null || modelPath.trim().isEmpty()) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "未选择翻译模型";
            updateTranslationView();
            return;
        }
        File modelFile = new File(modelPath);
        String directoryPath = intent.getStringExtra(EXTRA_TRANSLATION_MODEL_DIRECTORY);
        File modelDirectory = directoryPath == null ? null : new File(directoryPath);
        String format = intent.getStringExtra(EXTRA_TRANSLATION_FORMAT);
        String fixedSource = intent.getStringExtra(EXTRA_TRANSLATION_SOURCE_LANGUAGE);
        String fixedTarget = intent.getStringExtra(EXTRA_TRANSLATION_TARGET_LANGUAGE);
        List<String> translationLanguages = intent.getStringArrayListExtra(
                EXTRA_TRANSLATION_LANGUAGES);
        long translationCpuMask = CpuCoreSelection.sanitize(
                intent.getLongExtra(EXTRA_TRANSLATION_CPU_MASK,
                        CpuCoreSelection.defaultMask(
                                CpuCoreSelection.ROLE_TRANSLATION, engineName)),
                CpuCoreSelection.defaultMask(
                        CpuCoreSelection.ROLE_TRANSLATION, engineName));
        boolean qwen = "llama.cpp".equalsIgnoreCase(engineName)
                && "gguf".equalsIgnoreCase(format);
        boolean marian = "onnxruntime-marian".equalsIgnoreCase(engineName)
                && "onnx".equalsIgnoreCase(format);
        boolean bergamot = "bergamot".equalsIgnoreCase(engineName)
                && "bergamot".equalsIgnoreCase(format);
        if (!modelFile.isFile() || !isModelPathSafe(modelDirectory, modelFile)) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "翻译模型文件不可用";
            updateTranslationView();
            return;
        }
        if (!qwen && !marian && !bergamot) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "不支持的翻译引擎";
            updateTranslationView();
            return;
        }
        if (!TranslationModelCompatibility.matches(inputLanguage, fixedSource)) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "该模型仅支持输入语言 " + fixedSource;
            updateTranslationView();
            return;
        }
        if (!TranslationModelCompatibility.matchesCapabilities(inputLanguage, fixedSource,
                translationLanguages)) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "该翻译模型不支持输入语言 " + inputLanguage;
            updateTranslationView();
            return;
        }
        if (!TranslationModelCompatibility.matches(targetLanguage, fixedTarget)) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "该模型仅支持 " + fixedTarget;
            updateTranslationView();
            return;
        }
        if (translationController != null && translationController.isRunning()
                && translationController.uses(modelDirectory, modelFile, engineName,
                targetLanguage, translationCpuMask)) {
            return;
        }
        stopTranslation();
        semanticStableBatching = qwen || marian || bergamot;
        semanticDraftEnabled = marian || bergamot;
        clearTranslationHistory();
        translationControllerConfig = new TranslationControllerConfig(modelDirectory, modelFile,
                engineName, targetLanguage, fixedTarget, translationCpuMask);
        consecutiveTranslationFailures = 0;
        translationCircuitOpenUntilMs = 0L;
        translationProductionControl.onConfigurationChanged();
        translationStatus = "加载模型";
        updateTranslationView();
        createTranslationController();
    }

    private void configureRemoteTranslation(RemoteApiFormat apiFormat) {
        boolean openAi = apiFormat == RemoteApiFormat.OPENAI_RESPONSES;
        String apiUrl = SettingsBridge.getString(this, openAi
                        ? MainActivity.PREF_OPENAI_TRANSLATION_BASE_URL
                        : MainActivity.PREF_REMOTE_TRANSLATION_API_URL,
                openAi ? MainActivity.DEFAULT_OPENAI_TRANSLATION_BASE_URL
                        : MainActivity.DEFAULT_REMOTE_TRANSLATION_API_URL);
        String model = SettingsBridge.getString(this, openAi
                        ? MainActivity.PREF_OPENAI_TRANSLATION_MODEL
                        : MainActivity.PREF_REMOTE_TRANSLATION_MODEL,
                openAi ? MainActivity.DEFAULT_OPENAI_TRANSLATION_MODEL
                        : MainActivity.DEFAULT_REMOTE_TRANSLATION_MODEL);
        String apiKey = SettingsBridge.getString(this, openAi
                ? MainActivity.PREF_OPENAI_TRANSLATION_API_KEY
                : MainActivity.PREF_REMOTE_TRANSLATION_API_KEY, "");
        boolean disableReasoning = SettingsBridge.getBoolean(this, openAi
                        ? MainActivity.PREF_OPENAI_TRANSLATION_DISABLE_REASONING
                        : MainActivity.PREF_REMOTE_TRANSLATION_DISABLE_REASONING,
                true);
        apiUrl = apiUrl == null ? "" : apiUrl.trim();
        model = model == null ? "" : model.trim();
        apiKey = apiKey == null ? "" : apiKey.trim();
        if (!apiUrl.toLowerCase(java.util.Locale.ROOT).startsWith("https://")
                || model.isEmpty() || apiKey.isEmpty()) {
            stopTranslation();
            clearTranslationHistory();
            translationStatus = "远程模型配置不完整";
            updateTranslationView();
            return;
        }
        if (translationController != null && translationController.isRunning()
                && translationController.usesRemote(apiUrl, model, apiKey, apiFormat,
                disableReasoning, inputLanguage, targetLanguage)) {
            return;
        }
        stopTranslation();
        semanticStableBatching = true;
        semanticDraftEnabled = true;
        clearTranslationHistory();
        translationControllerConfig = TranslationControllerConfig.remote(
                apiUrl, model, apiKey, apiFormat, disableReasoning,
                inputLanguage, targetLanguage);
        consecutiveTranslationFailures = 0;
        translationCircuitOpenUntilMs = 0L;
        translationProductionControl.onConfigurationChanged();
        translationStatus = "连接远程模型";
        updateTranslationView();
        createTranslationController();
    }

    private void createTranslationController() {
        TranslationControllerConfig config = translationControllerConfig;
        if (config == null || !translationEnabled) {
            return;
        }
        final long controllerGeneration = translationGeneration;
        final long controllerEpoch = ++translationControllerEpoch;
        RealtimeTranslationController.Listener listener =
                new RealtimeTranslationController.Listener() {
                    @Override
                    public void onStatus(String status) {
                        mainHandler.post(() -> {
                            if (!TranslationResultGate.isCurrentGeneration(
                                    controllerGeneration, translationGeneration)
                                    || controllerEpoch != translationControllerEpoch) {
                                return;
                            }
                            translationStatus = conciseTranslationStatus(status);
                            if (lastTranslationText.isEmpty()) {
                                updateTranslationView();
                                updateLayout();
                            }
                            if ("翻译就绪".equals(status) && !translationInFlight
                                    && translationRequests.hasPending()) {
                                schedulePendingTranslationAdvance(0L);
                            }
                        });
                    }

                    @Override
                    public void onTranslation(String source, String translation) {
                        // Kept for compatibility with instrumentation listeners. Runtime callbacks
                        // use the request-aware overload below.
                    }

                    @Override
                    public void onTranslationPartial(long requestId, String source,
                                                     String translation) {
                        offerRemoteTranslationPartial(new PendingRemoteTranslationPartial(
                                controllerGeneration, controllerEpoch,
                                requestId, source, translation));
                    }

                    @Override
                    public void onTranslationSuperseded(long requestId) {
                        mainHandler.post(() -> {
                            if (!TranslationResultGate.isCurrentGeneration(
                                    controllerGeneration, translationGeneration)
                                    || controllerEpoch != translationControllerEpoch
                                    || requestId != activeTranslationControllerRequestId) {
                                return;
                            }
                            Log.d(SCHEDULE_TAG, "superseded draft settled request=" + requestId);
                            clearActiveTranslationAttempt();
                            schedulePendingTranslationAdvance(0L);
                        });
                    }

                    @Override
                    public void onTranslation(long requestId, String source, String translation) {
                        mainHandler.post(() -> {
                            if (!TranslationResultGate.matches(controllerGeneration,
                                    translationGeneration, activeTranslationSource, source)
                                    || controllerEpoch != translationControllerEpoch
                                    || requestId != activeTranslationControllerRequestId) {
                                return;
                            }
                            if (activeTranslationRequestGeneration != translationRequestGeneration) {
                                return;
                            }
                            clearRemoteTranslationPartial(controllerGeneration, controllerEpoch,
                                    requestId);
                            boolean stable = activeTranslationStable;
                            boolean supersededDraft = !stable && translationRequests.hasStable();
                            String displayedTranslation = stable && activeTranslationEndpoint
                                    ? SubtitlePunctuation.atEndpoint(translation, targetLanguage)
                                    : (translation == null ? "" : translation.trim());
                            boolean punctuationOnly = !UnicodeText.hasWordContent(
                                    displayedTranslation);
                            DiagnosticTrace.translationApplied(requestId, stable,
                                    supersededDraft, displayedTranslation);
                            activeTranslationSource = "";
                            activeTranslationStable = false;
                            activeTranslationEndpoint = false;
                            translationResultReady = true;
                            if (punctuationOnly) {
                                Log.d(SCHEDULE_TAG, "discard kind="
                                        + (stable ? "stable" : "draft")
                                        + " reason=punctuation_only");
                                draftTranslationText = "";
                                lastTranslationText = committedTranslationText;
                            } else if (supersededDraft) {
                                Log.d(SCHEDULE_TAG, "discard kind=draft reason=stable_pending");
                            } else if (stable) {
                                previousFinalClause = compactClause(source);
                                latestCommittedTranslationText = displayedTranslation;
                                committedTranslationText =
                                        StreamingTranslationHistory.appendCommitted(
                                                committedTranslationText, displayedTranslation,
                                                SubtitleOverlayService.this::translationFitsPage);
                                draftTranslationText = "";
                                lastTranslationText = committedTranslationText;
                            } else {
                                draftTranslationText = displayedTranslation;
                                lastTranslationText = StreamingTranslationHistory.compose(
                                        committedTranslationText, draftTranslationText,
                                        SubtitleOverlayService.this::translationFitsPage);
                            }
                            translationStatus = "翻译就绪";
                            consecutiveTranslationFailures = 0;
                            translationCircuitOpenUntilMs = 0L;
                            activeTranslationControllerRequestId = -1L;
                            supersededTranslationDraftRequestId = -1L;
                            updateTranslationView();
                            updateLayout();
                            long delayMs = supersededDraft || translationRequests.hasStable()
                                    ? 0L : (translationRequests.hasPending()
                                    ? DRAFT_TRANSLATION_RESULT_HOLD_MS
                                    : TRANSLATION_RESULT_HOLD_MS);
                            schedulePendingTranslationAdvance(delayMs);
                        });
                    }

                    @Override
                    public void onError(String message) {
                        onFailure(new RealtimeTranslationController.Failure(
                                RealtimeTranslationController.FailurePhase.INFERENCE,
                                RealtimeTranslationController.FailureKind.TRANSIENT_RUNTIME,
                                true, activeTranslationControllerRequestId,
                                activeTranslationSource, message));
                    }

                    @Override
                    public void onFailure(RealtimeTranslationController.Failure failure) {
                        mainHandler.post(() -> handleTranslationFailure(controllerGeneration,
                                controllerEpoch, failure));
                    }
                };
        translationController = config.remote
                ? new RealtimeTranslationController(config.remoteApiUrl,
                config.remoteModel, config.remoteApiKey, config.remoteApiFormat,
                config.disableReasoning,
                config.inputLanguage,
                config.targetLanguage, listener, remoteTranslationResultCache)
                : new RealtimeTranslationController(config.modelDirectory,
                config.modelFile, config.engineName, config.targetLanguage,
                config.modelTargetLanguage, config.cpuMask, listener);
        translationController.start();
    }

    private void applyRemoteTranslationPartial(long controllerGeneration, long controllerEpoch,
                                               long requestId, String source,
                                               String translation) {
        if (!TranslationResultGate.matches(controllerGeneration,
                translationGeneration, activeTranslationSource, source)
                || controllerEpoch != translationControllerEpoch
                || !TranslationResultGate.acceptsPartial(requestId,
                activeTranslationControllerRequestId, supersededTranslationDraftRequestId)
                || activeTranslationRequestGeneration != translationRequestGeneration) {
            return;
        }
        String partial = translation == null ? "" : translation.trim();
        if (!UnicodeText.hasWordContent(partial)) {
            return;
        }
        draftTranslationText = partial;
        lastTranslationText = StreamingTranslationHistory.compose(
                committedTranslationText, draftTranslationText,
                this::translationFitsPage);
        translationStatus = "正在接收译文";
        updateTranslationView();
        updateLayout();
    }

    private void handleTranslationFailure(long controllerGeneration, long controllerEpoch,
                                          RealtimeTranslationController.Failure failure) {
        if (!TranslationResultGate.isCurrentGeneration(
                controllerGeneration, translationGeneration)
                || controllerEpoch != translationControllerEpoch || failure == null) {
            return;
        }
        DiagnosticTrace.translationFailure(failure);
        TranslationRequestQueue.Request failedRequest = activeTranslationRequest;
        if (failure.requestId > 0L && activeTranslationControllerRequestId > 0L
                && failure.requestId != activeTranslationControllerRequestId) {
            return;
        }
        long failedRequestId = failure.requestId > 0L
                ? failure.requestId : activeTranslationControllerRequestId;
        if (failedRequestId > 0L) {
            clearRemoteTranslationPartial(controllerGeneration, controllerEpoch, failedRequestId);
        }
        draftTranslationText = "";
        lastTranslationText = committedTranslationText;
        if (TranslationRecoveryPolicy.shouldRetryRequest(failedRequest, failure)) {
            translationRequests.requeueFirst(failedRequest);
            handleTranslationQueuePressure();
            Log.w(SCHEDULE_TAG, "requeue kind=stable attempt="
                    + (failedRequest.attemptCount + 1)
                    + " reason=" + failure.kind.name());
        } else if (failedRequest != null && failedRequest.stable) {
            Log.e(SCHEDULE_TAG, "drop kind=stable reason=retry_exhausted key="
                    + failedRequest.key);
        }
        clearActiveTranslationAttempt();
        translationRequests.clearDraft();
        draftTranslationGate.reset();
        disposeTranslationControllerForRecovery();
        consecutiveTranslationFailures++;
        boolean circuitOpen = TranslationRecoveryPolicy.shouldOpenCircuit(
                consecutiveTranslationFailures, failure);
        translationStatus = (circuitOpen ? "翻译已暂停：" : "翻译恢复中：")
                + conciseTranslationError(failure.message);
        if (circuitOpen) {
            translationCircuitOpenUntilMs = failure.retryable
                    ? SystemClock.elapsedRealtime() + TranslationRecoveryPolicy.CIRCUIT_OPEN_MS
                    : Long.MAX_VALUE;
            if (failure.retryable) {
                scheduleTranslationRecovery(TranslationRecoveryPolicy.CIRCUIT_OPEN_MS);
            } else {
                // Permanent failure: stop queueing work the current configuration can
                // never complete; production resumes only after the configuration changes.
                translationProductionControl.onPermanentFailure();
                translationRequests.clear();
            }
        } else {
            scheduleTranslationRecovery(
                    TranslationRecoveryPolicy.backoffMs(consecutiveTranslationFailures));
        }
        updateTranslationView();
        updateLayout();
    }

    private void clearActiveTranslationAttempt() {
        translationInFlight = false;
        translationResultReady = false;
        activeTranslationStable = false;
        activeTranslationEndpoint = false;
        activeTranslationRequest = null;
        activeTranslationSource = "";
        activeTranslationControllerRequestId = -1L;
        supersededTranslationDraftRequestId = -1L;
    }

    private void disposeTranslationControllerForRecovery() {
        mainHandler.removeCallbacks(advanceTranslationRunnable);
        clearRemoteTranslationPartial();
        RealtimeTranslationController controller = translationController;
        translationController = null;
        translationControllerEpoch++;
        if (controller != null) {
            controller.close();
        }
    }

    private void scheduleTranslationRecovery(long delayMs) {
        mainHandler.removeCallbacks(recoverTranslationRunnable);
        mainHandler.postDelayed(recoverTranslationRunnable, Math.max(0L, delayMs));
    }

    private void recoverTranslationController() {
        if (!translationEnabled || translationControllerConfig == null
                || recognitionController == null || !recognitionController.isRunning()) {
            return;
        }
        long nowMs = SystemClock.elapsedRealtime();
        if (translationCircuitOpenUntilMs == Long.MAX_VALUE) {
            return;
        }
        if (translationCircuitOpenUntilMs > nowMs) {
            scheduleTranslationRecovery(translationCircuitOpenUntilMs - nowMs);
            return;
        }
        translationCircuitOpenUntilMs = 0L;
        translationStatus = "重新加载翻译模型";
        Log.w(SCHEDULE_TAG, "recover controller failures="
                + consecutiveTranslationFailures);
        updateTranslationView();
        createTranslationController();
    }

    private void configureRecognition(Intent intent) {
        // A boot/service restart must not silently begin microphone capture. Only the visible app switch
        // supplies this explicit extra.
        boolean explicitCaptureState = intent != null
                && intent.hasExtra(EXTRA_RECOGNITION_ENABLED);
        boolean requested = explicitCaptureState && captureStartAllowed
                && intent.getBooleanExtra(EXTRA_RECOGNITION_ENABLED, false);
        if (!requested) {
            stopRecognition();
            stopMediaProjection();
            publishRecognitionRuntime(MainActivity.RUNTIME_STOPPED, "", false);
            startOverlayForeground();
            recognitionStatus = "";
            refreshHeader();
            return;
        }
        boolean internalAudio = "internal".equals(audioSource);
        if (internalAudio && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            stopRecognition();
            stopMediaProjection();
            publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                    "内部音频需要 Android 10 或更高版本", false);
            startOverlayForeground();
            recognitionStatus = "内部音频需要 Android 10+";
            refreshHeader();
            return;
        }
        String modelPath = intent.getStringExtra(EXTRA_ASR_MODEL_PATH);
        if (modelPath == null || modelPath.trim().isEmpty()) {
            stopRecognition();
            publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                    "未选择可用的识别模型", false);
            startOverlayForeground();
            recognitionStatus = "未选择模型";
            refreshHeader();
            return;
        }
        File modelFile = new File(modelPath);
        String directoryPath = intent.getStringExtra(EXTRA_ASR_MODEL_DIRECTORY);
        File modelDirectory = directoryPath == null ? null : new File(directoryPath);
        String engineName = intent.getStringExtra(EXTRA_ASR_ENGINE);
        String format = intent.getStringExtra(EXTRA_ASR_FORMAT);
        String asrSourceLanguage = intent.getStringExtra(EXTRA_ASR_SOURCE_LANGUAGE);
        List<String> asrLanguages = intent.getStringArrayListExtra(EXTRA_ASR_LANGUAGES);
        long asrCpuMask = CpuCoreSelection.sanitize(
                intent.getLongExtra(EXTRA_ASR_CPU_MASK,
                        CpuCoreSelection.defaultMask(
                                CpuCoreSelection.ROLE_ASR, engineName)),
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, engineName));
        if (!SpeechRecognitionEngine.supports(engineName, format)) {
            stopRecognition();
            publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                    "不支持的识别模型引擎", false);
            startOverlayForeground();
            recognitionStatus = "不支持的识别引擎";
            refreshHeader();
            return;
        }
        if (!TranslationModelCompatibility.matchesCapabilities(inputLanguage,
                asrSourceLanguage, asrLanguages)) {
            stopRecognition();
            if (internalAudio) {
                stopMediaProjection();
            }
            publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                    "识别模型不支持输入语言 " + inputLanguage, false);
            startOverlayForeground();
            recognitionStatus = "模型语言不兼容";
            refreshHeader();
            return;
        }
        if (!modelFile.isFile() || !isModelPathSafe(modelDirectory, modelFile)) {
            stopRecognition();
            if (internalAudio) {
                stopMediaProjection();
            }
            publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                    "识别模型文件不可用", false);
            startOverlayForeground();
            recognitionStatus = "模型文件不可用";
            refreshHeader();
            return;
        }
        if (recognitionController != null && recognitionController.isRunning()
                && recognitionController.uses(
                modelDirectory, modelFile, engineName, format, audioSource,
                inputLanguage, asrCpuMask)) {
            publishRecognitionRuntime(MainActivity.RUNTIME_RUNNING,
                    "本地识别正在运行", true);
            return;
        }
        if (!promoteForegroundForCapture(internalAudio)) {
            stopRecognition();
            publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                    "无法启动音频前台服务", false);
            recognitionStatus = "无法启动音频前台服务";
            refreshHeader();
            return;
        }
        if (internalAudio) {
            if (!ensureMediaProjection(intent)) {
                stopRecognition();
                publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                        "缺少系统内部音频授权", false);
                startOverlayForeground();
                recognitionStatus = "需要系统内部音频授权";
                refreshHeader();
                return;
            }
        } else {
            stopMediaProjection();
        }
        stopRecognition();
        final long controllerGeneration = recognitionGeneration;
        publishRecognitionRuntime(MainActivity.RUNTIME_STARTING,
                "正在加载本地识别模型", true);
        recognitionStatus = "加载模型";
        refreshHeader();
        recognitionController = new RealtimeRecognitionController(this, modelDirectory, modelFile,
                engineName, format, audioSource, inputLanguage, asrCpuMask,
                internalAudio ? mediaProjection : null,
                new RealtimeRecognitionController.Listener() {
                    @Override
                    public void onTranscriptEvent(RecognitionEvent event) {
                        if (event == null || !markRecognitionEventConsumed(event.key())) {
                            return;
                        }
                        if (event.stable) {
                            handleRecognitionStable(event);
                        } else {
                            offerRecognitionPartial(new PendingRecognitionPartial(
                                    controllerGeneration, event.sessionId, event.sequence,
                                    event.text, event.key(), event.draftTranslationReady));
                        }
                    }

                    @Override
                    public void onStatus(String status) {
                        mainHandler.post(() -> {
                            if (controllerGeneration != recognitionGeneration) {
                                return;
                            }
                            if (drainingRecognitionController != null) {
                                return;
                            }
                            recognitionStatus = conciseRecognitionStatus(status);
                            boolean loading = status != null && status.startsWith("正在加载");
                            publishRecognitionRuntime(loading
                                            ? MainActivity.RUNTIME_STARTING
                                            : MainActivity.RUNTIME_RUNNING,
                                    loading ? "正在加载本地识别模型" : "本地识别正在运行",
                                    true);
                            refreshHeader();
                        });
                    }

                    @Override
                    public void onPartialText(String text) {
                        // Compatibility path for listeners that never publish a RecognitionEvent.
                        // It carries no session identity, so it stays outside the coalescing slot.
                        mainHandler.post(() -> {
                            if (controllerGeneration == recognitionGeneration) {
                                applyRecognitionPartial(text, "", true);
                            }
                        });
                    }

                    @Override
                    public void onStableText(String text, boolean endpoint) {
                        handleRecognitionStable(text, endpoint,
                                endpoint ? EndpointReason.SILENCE : EndpointReason.NONE, "");
                    }

                    private void handleRecognitionStable(RecognitionEvent event) {
                        // The watermark advances on the main thread for every accepted stable, even
                        // when the subtitle text does not change, so a coalesced partial produced
                        // before this stable can never repaint over it. Both runnables are posted
                        // in order, so the note runs before the render.
                        noteStableWatermark(event.sessionId, event.sequence);
                        handleRecognitionStable(event.text, event.endpoint,
                                event.endpointReason, event.key());
                    }

                    private void handleRecognitionStable(String text, boolean endpoint,
                                                         EndpointReason endpointReason,
                                                         String eventKey) {
                        mainHandler.post(() -> {
                            if (controllerGeneration != recognitionGeneration) {
                                return;
                            }
                            String stableDelta = text == null ? "" : text.trim();
                            String completeSource;
                            if (endpoint) {
                                String finishedSource = stableSourceBuffer.finish(stableDelta);
                                completeSource = shouldPunctuate(endpointReason)
                                        ? SubtitlePunctuation.atEndpoint(finishedSource, inputLanguage)
                                        : finishedSource;
                                String finalDisplay = completeSource.isEmpty()
                                        ? lastRecognitionText : completeSource;
                                DiagnosticTrace.asrResolved(eventKey, endpointReason,
                                        completeSource.isEmpty() ? finalDisplay : completeSource);
                                setSubtitleText(finalDisplay);
                                updateLayout();
                            } else {
                                stableSourceBuffer.append(stableDelta);
                                completeSource = "";
                            }
                            if (!translationEnabled || translationControllerConfig == null) {
                                return;
                            }
                            if (!semanticStableBatching) {
                                if (!endpoint) {
                                    return;
                                }
                                queueRecognizedTranslation(completeSource, true, eventKey);
                                return;
                            }
                            boolean semanticEndpoint = endpoint
                                    && endpointReason.isSemanticBoundary();
                            boolean stopEndpoint = endpoint
                                    && endpointReason == EndpointReason.STOP;
                            boolean holdEndpoint = semanticEndpoint
                                    && ShortEndpointTranslationPolicy.shouldHold(
                                    completeSource, inputLanguage, endpointReason);
                            if (shortEndpointPending && !endpoint) {
                                markShortEndpointFollowedBySpeech();
                            }
                            String stableForTranslation = stableDelta;
                            if (holdEndpoint) {
                                stableForTranslation =
                                        ShortEndpointTranslationPolicy.deferredFragment(
                                                stableDelta, completeSource, inputLanguage);
                            } else if (semanticEndpoint) {
                                stableForTranslation = SubtitlePunctuation.fragmentAtEndpoint(
                                        stableDelta, completeSource, inputLanguage);
                            }
                            String pendingBefore = semanticTranslationBuffer.pendingText();
                            List<String> ready = semanticTranslationBuffer.offerStable(
                                    stableForTranslation,
                                    (semanticEndpoint && !holdEndpoint) || stopEndpoint,
                                    stableTranslationMaximumCharacters());
                            for (int index = 0; index < ready.size(); index++) {
                                queueRecognizedTranslation(ready.get(index), true,
                                        eventKey.isEmpty() ? "" : eventKey + ":" + index,
                                        semanticEndpoint && !holdEndpoint
                                                && index == ready.size() - 1);
                            }
                            String pendingAfter = semanticTranslationBuffer.pendingText();
                            if (holdEndpoint && !pendingAfter.isEmpty()) {
                                scheduleShortEndpointDrain(pendingAfter,
                                        ShortEndpointTranslationPolicy.holdDurationMs(
                                                completeSource, inputLanguage));
                            } else if (pendingAfter.isEmpty()) {
                                cancelShortEndpointDrain();
                                cancelStablePendingDrain();
                            } else if (!pendingAfter.equals(pendingBefore)) {
                                scheduleStablePendingDrain(pendingAfter,
                                        SystemClock.elapsedRealtime());
                            }
                        });
                    }

                    private boolean shouldPunctuate(EndpointReason reason) {
                        return reason.isSemanticBoundary();
                    }

                    @Override
                    public void onError(String message) {
                        mainHandler.post(() -> {
                            if (controllerGeneration != recognitionGeneration) {
                                return;
                            }
                            boolean failedInternalAudio = "internal".equals(audioSource);
                            stopRecognition();
                            stopTranslation();
                            if (failedInternalAudio) {
                                stopMediaProjection();
                            }
                            publishRecognitionRuntime(MainActivity.RUNTIME_ERROR,
                                    "识别失败：" + message, false);
                            startOverlayForeground();
                            recognitionStatus = "识别失败";
                            translationStatus = "等待本地识别";
                            clearTranslationHistory();
                            refreshHeader();
                            setSubtitleText("识别失败：" + message);
                            updateTranslationView();
                            updateLayout();
                        });
                    }
                });
        recognitionController.start();
    }

    private void publishRecognitionRuntime(String state, String message, boolean enabled) {
        SettingsBridge.publishCaptureRuntime(this, activeCaptureGeneration,
                enabled, state, message);
    }

    private boolean markRecognitionEventConsumed(String key) {
        synchronized (consumedRecognitionEvents) {
            if (!consumedRecognitionEvents.add(key)) {
                return false;
            }
            while (consumedRecognitionEvents.size() > MAXIMUM_CONSUMED_RECOGNITION_EVENTS) {
                Iterator<String> iterator = consumedRecognitionEvents.iterator();
                if (!iterator.hasNext()) {
                    break;
                }
                iterator.next();
                iterator.remove();
            }
            return true;
        }
    }

    private void noteStableWatermark(long sessionId, long sequence) {
        mainHandler.post(() -> partialSequenceGate.noteStable(sessionId, sequence));
    }

    private void offerRecognitionPartial(PendingRecognitionPartial partial) {
        if (recognitionPartialSlot.offer(partial)) {
            mainHandler.postDelayed(partialDrainRunnable, PARTIAL_DRAIN_DELAY_MS);
        }
    }

    /**
     * Applies the newest coalesced partial. A partial produced before the newest accepted stable is
     * dropped instead of repainting over it; a partial from a newer session always renders.
     */
    private void drainRecognitionPartial() {
        Trace.beginSection("LinguaLive#partialDrain");
        try {
            PendingRecognitionPartial next = recognitionPartialSlot.take();
            if (next != null && next.controllerGeneration == recognitionGeneration) {
                if (partialSequenceGate.accepts(next.sessionId, next.sequence)) {
                    applyRecognitionPartial(next.text, next.eventKey, next.draftTranslationReady);
                    appliedPartialCount++;
                    if (appliedPartialCount % PARTIAL_SUMMARY_INTERVAL == 0L) {
                        logPartialSlotSummary("interval");
                    }
                } else {
                    // A partial produced before the newest accepted stable must not repaint it.
                    staleRejectedPartialCount++;
                }
            }
        } finally {
            // Re-post whenever a value is still pending, covering a producer that publishes
            // exactly as this drain finishes.
            if (recognitionPartialSlot.requestDrainIfPending()) {
                mainHandler.postDelayed(partialDrainRunnable, PARTIAL_DRAIN_DELAY_MS);
            }
            Trace.endSection();
        }
    }

    private void logPartialSlotSummary(String scope) {
        DiagnosticTrace.partialSlotSummary(scope, recognitionPartialSlot.offeredCount(),
                recognitionPartialSlot.coalescedCount(), appliedPartialCount,
                staleRejectedPartialCount, recognitionPartialSlot.hasPending(),
                mainHandler.hasCallbacks(partialDrainRunnable));
    }

    private void clearRecognitionPartial() {
        logPartialSlotSummary("stop");
        recognitionPartialSlot.clear();
        mainHandler.removeCallbacks(partialDrainRunnable);
        appliedPartialCount = 0L;
        staleRejectedPartialCount = 0L;
    }

    private void applyRecognitionPartial(String text, String eventKey,
                                         boolean draftTranslationReady) {
        markShortEndpointFollowedBySpeech();
        if (semanticStableBatching) {
            String pending = semanticTranslationBuffer.pendingText();
            if (!pending.isEmpty()) {
                scheduleStablePendingDrain(pending, SystemClock.elapsedRealtime());
            }
        }
        setSubtitleText(text);
        if (!translationEnabled || translationControllerConfig == null) {
            if (!translationEnabled) {
                clearTranslationHistory();
            }
        } else if (translationController == null || !translationController.isRunning()) {
            // Stable text continues to accumulate during controller recovery;
            // replaceable drafts are intentionally paused.
        } else if (draftTranslationReady && semanticDraftEnabled
                && translationController.allowsDraftSubmissions()) {
            String requestText = semanticStableBatching
                    ? semanticTranslationBuffer.composeDraft(
                    stableSourceBuffer.mutableTail(text),
                    draftTranslationMaximumCharacters()) : text;
            queueRecognizedTranslation(requestText, false, eventKey);
        }
        updateLayout();
    }

    private void offerRemoteTranslationPartial(PendingRemoteTranslationPartial partial) {
        if (remotePartialSlot.offer(partial)) {
            mainHandler.postDelayed(remotePartialDrainRunnable, PARTIAL_DRAIN_DELAY_MS);
        }
    }

    private void drainRemoteTranslationPartial() {
        PendingRemoteTranslationPartial next = remotePartialSlot.take();
        if (next == null) {
            return;
        }
        applyRemoteTranslationPartial(next.controllerGeneration, next.controllerEpoch,
                next.requestId, next.source, next.translation);
        if (remotePartialSlot.requestDrainIfPending()) {
            mainHandler.postDelayed(remotePartialDrainRunnable, PARTIAL_DRAIN_DELAY_MS);
        }
    }

    /**
     * Drops a pending partial that belongs to the given request only, so a terminal event never
     * clears the pending partial of a newer request.
     */
    private void clearRemoteTranslationPartial(long controllerGeneration, long controllerEpoch,
                                               long requestId) {
        if (remotePartialSlot.clearIf(pending -> pending.matches(controllerGeneration,
                controllerEpoch, requestId))) {
            mainHandler.removeCallbacks(remotePartialDrainRunnable);
        }
    }

    private void clearRemoteTranslationPartial() {
        remotePartialSlot.clear();
        mainHandler.removeCallbacks(remotePartialDrainRunnable);
    }

    private static final class PendingRecognitionPartial {
        final long controllerGeneration;
        final long sessionId;
        final long sequence;
        final String text;
        final String eventKey;
        final boolean draftTranslationReady;

        PendingRecognitionPartial(long controllerGeneration, long sessionId, long sequence,
                                  String text, String eventKey, boolean draftTranslationReady) {
            this.controllerGeneration = controllerGeneration;
            this.sessionId = sessionId;
            this.sequence = sequence;
            this.text = text == null ? "" : text;
            this.eventKey = eventKey == null ? "" : eventKey;
            this.draftTranslationReady = draftTranslationReady;
        }
    }

    private static final class PendingRemoteTranslationPartial {
        final long controllerGeneration;
        final long controllerEpoch;
        final long requestId;
        final String source;
        final String translation;

        PendingRemoteTranslationPartial(long controllerGeneration, long controllerEpoch,
                                        long requestId, String source, String translation) {
            this.controllerGeneration = controllerGeneration;
            this.controllerEpoch = controllerEpoch;
            this.requestId = requestId;
            this.source = source;
            this.translation = translation;
        }

        boolean matches(long generation, long epoch, long id) {
            return controllerGeneration == generation && controllerEpoch == epoch
                    && requestId == id;
        }
    }

    private void scheduleStablePendingDrain(String pending, long nowMs) {
        if (!semanticStableBatching || pending == null || pending.isEmpty()) {
            cancelStablePendingDrain();
            return;
        }
        if (stablePendingFirstSeenMs == 0L || !pending.equals(stablePendingSnapshot)) {
            stablePendingFirstSeenMs = nowMs;
        }
        stablePendingSnapshot = pending;
        stablePendingSinceMs = nowMs;
        mainHandler.removeCallbacks(stablePendingDrainRunnable);
        mainHandler.postDelayed(stablePendingDrainRunnable,
                Math.min(STABLE_PENDING_DRAIN_MS, STABLE_PENDING_FORCE_DRAIN_MS));
    }

    private void scheduleShortEndpointDrain(String pending, long holdMs) {
        if (!semanticStableBatching || pending == null || pending.isEmpty()) {
            cancelShortEndpointDrain();
            return;
        }
        shortEndpointPending = true;
        shortEndpointSnapshot = pending;
        mainHandler.removeCallbacks(shortEndpointDrainRunnable);
        mainHandler.postDelayed(shortEndpointDrainRunnable, Math.max(0L, holdMs));
    }

    private void markShortEndpointFollowedBySpeech() {
        if (!shortEndpointPending) {
            return;
        }
        shortEndpointPending = false;
        shortEndpointSnapshot = "";
        mainHandler.removeCallbacks(shortEndpointDrainRunnable);
    }

    private void drainShortEndpointPending() {
        if (!shortEndpointPending || !semanticStableBatching) {
            cancelShortEndpointDrain();
            return;
        }
        String pending = semanticTranslationBuffer.pendingText();
        if (pending.isEmpty() || !pending.equals(shortEndpointSnapshot)) {
            cancelShortEndpointDrain();
            return;
        }
        if (!translationEnabled || translationControllerConfig == null
                || translationController == null || !translationController.isRunning()) {
            mainHandler.postDelayed(shortEndpointDrainRunnable, 250L);
            return;
        }
        String source = SubtitlePunctuation.atEndpoint(
                semanticTranslationBuffer.drainPending(), inputLanguage);
        cancelShortEndpointDrain();
        cancelStablePendingDrain();
        queueRecognizedTranslation(source, true,
                "short-endpoint:" + (++shortEndpointDrainSequence), true);
    }

    private void cancelShortEndpointDrain() {
        if (mainHandler != null) {
            mainHandler.removeCallbacks(shortEndpointDrainRunnable);
        }
        shortEndpointPending = false;
        shortEndpointSnapshot = "";
    }

    private void drainStablePending() {
        if (!semanticStableBatching) {
            cancelStablePendingDrain();
            return;
        }
        String pending = semanticTranslationBuffer.pendingText();
        long nowMs = SystemClock.elapsedRealtime();
        if (pending.isEmpty()) {
            cancelStablePendingDrain();
            return;
        }
        if (!pending.equals(stablePendingSnapshot)) {
            scheduleStablePendingDrain(pending, nowMs);
            return;
        }
        if (!translationEnabled || translationControllerConfig == null
                || translationController == null || !translationController.isRunning()) {
            mainHandler.postDelayed(stablePendingDrainRunnable, 250L);
            return;
        }
        long remaining = STABLE_PENDING_DRAIN_MS - Math.max(0L, nowMs - stablePendingSinceMs);
        long forceRemaining = STABLE_PENDING_FORCE_DRAIN_MS
                - Math.max(0L, nowMs - stablePendingFirstSeenMs);
        if (remaining > 0L && forceRemaining > 0L) {
            mainHandler.postDelayed(stablePendingDrainRunnable,
                    Math.min(remaining, forceRemaining));
            return;
        }
        if (!semanticTranslationBuffer.canDrainPending() && forceRemaining > 0L) {
            mainHandler.postDelayed(stablePendingDrainRunnable, forceRemaining);
            return;
        }
        String drained = semanticTranslationBuffer.drainPending();
        stablePendingSnapshot = "";
        stablePendingSinceMs = 0L;
        stablePendingFirstSeenMs = 0L;
        queueRecognizedTranslation(drained, true,
                "stable-drain:" + (++stableDrainSequence), false);
    }

    private void cancelStablePendingDrain() {
        if (mainHandler != null) {
            mainHandler.removeCallbacks(stablePendingDrainRunnable);
        }
        stablePendingSnapshot = "";
        stablePendingSinceMs = 0L;
        stablePendingFirstSeenMs = 0L;
    }

    private void stopRecognition() {
        gracefulStopSequence++;
        pendingGracefulRecognitionStopCompletion = null;
        drainingRecognitionController = null;
        recognitionGeneration++;
        activeForegroundCaptureType = 0;
        consumedRecognitionEvents.clear();
        clearRecognitionPartial();
        partialSequenceGate.reset();
        translationRequestGeneration++;
        mainHandler.removeCallbacks(advanceTranslationRunnable);
        cancelShortEndpointDrain();
        cancelStablePendingDrain();
        translationInFlight = false;
        translationResultReady = false;
        activeTranslationStable = false;
        activeTranslationEndpoint = false;
        activeTranslationRequest = null;
        activeTranslationSource = "";
        previousFinalClause = "";
        translationRequests.clear();
        semanticTranslationBuffer.clear();
        stableSourceBuffer.clear();
        remoteTranslationResultCache.clear();
        droppedStableTranslationRequests = 0L;
        draftTranslationGate.reset();
        RealtimeRecognitionController controller = recognitionController;
        recognitionController = null;
        if (controller != null) {
            controller.close();
        }
    }

    private void requestGracefulRecognitionStop(Runnable completion) {
        pendingGracefulRecognitionStopCompletion = completion;
        RealtimeRecognitionController controller = recognitionController;
        if (controller == null) {
            runPendingGracefulRecognitionStopCompletion();
            return;
        }
        if (drainingRecognitionController == controller) {
            return;
        }
        drainingRecognitionController = controller;
        controller.stopGracefully(() -> mainHandler.post(() -> {
            if (drainingRecognitionController != controller
                    || recognitionController != controller) {
                return;
            }
            recognitionController = null;
            drainingRecognitionController = null;
            recognitionGeneration++;
            activeForegroundCaptureType = 0;
            consumedRecognitionEvents.clear();
            clearRecognitionPartial();
            partialSequenceGate.reset();
            runPendingGracefulRecognitionStopCompletion();
        }));
    }

    private void runPendingGracefulRecognitionStopCompletion() {
        Runnable completion = pendingGracefulRecognitionStopCompletion;
        pendingGracefulRecognitionStopCompletion = null;
        if (completion != null) {
            completion.run();
        }
    }

    private void drainTranslationBeforeStop(Runnable completion) {
        long token = ++gracefulStopSequence;
        flushPendingTranslationForStop();
        long deadline = SystemClock.elapsedRealtime() + GRACEFUL_TRANSLATION_DRAIN_MS;
        Runnable poll = new Runnable() {
            @Override
            public void run() {
                if (token != gracefulStopSequence) {
                    return;
                }
                boolean pending = translationInFlight || translationRequests.hasPending()
                        || !semanticTranslationBuffer.pendingText().isEmpty();
                if (translationEnabled && pending
                        && SystemClock.elapsedRealtime() < deadline) {
                    mainHandler.postDelayed(this, GRACEFUL_TRANSLATION_POLL_MS);
                    return;
                }
                stopTranslation();
                completion.run();
            }
        };
        mainHandler.post(poll);
    }

    private void flushPendingTranslationForStop() {
        String pending = semanticTranslationBuffer.pendingText();
        if (!translationEnabled || pending.isEmpty()) {
            return;
        }
        String source = SubtitlePunctuation.atEndpoint(
                semanticTranslationBuffer.drainPending(), inputLanguage);
        cancelShortEndpointDrain();
        cancelStablePendingDrain();
        queueRecognizedTranslation(source, true,
                "stop-drain:" + (++stableDrainSequence), true);
    }

    private boolean ensureMediaProjection(Intent intent) {
        if (mediaProjection != null) {
            return true;
        }
        if (intent == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return false;
        }
        int resultCode = intent.getIntExtra(EXTRA_MEDIA_PROJECTION_RESULT_CODE, 0);
        Intent permissionData = intent.getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA);
        if (resultCode != Activity.RESULT_OK || permissionData == null) {
            return false;
        }
        MediaProjection projection = null;
        try {
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = manager.getMediaProjection(resultCode, permissionData);
            if (projection == null) {
                return false;
            }
            projection.registerCallback(mediaProjectionCallback, mainHandler);
            mediaProjection = projection;
            return true;
        } catch (RuntimeException ignored) {
            if (projection != null) {
                projection.stop();
            }
            return false;
        }
    }

    private boolean promoteForegroundForCapture(boolean internalAudio) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return true;
        }
        try {
            if (internalAudio) {
                int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
                if (Build.VERSION.SDK_INT >= 34) {
                    type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
                }
                activeForegroundCaptureType = type;
                startForeground(NOTIFICATION_ID, buildNotification(),
                        type);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                if (Build.VERSION.SDK_INT >= 34) {
                    type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
                }
                activeForegroundCaptureType = type;
                startForeground(NOTIFICATION_ID, buildNotification(),
                        type);
            } else {
                // Android 10 does not define the microphone foreground-service type.
                startForeground(NOTIFICATION_ID, buildNotification());
            }
            return true;
        } catch (RuntimeException error) {
            Log.e(SCHEDULE_TAG, "promote_capture_foreground_failed", error);
            return false;
        }
    }

    private boolean startOverlayForeground() {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                int type = activeForegroundCaptureType != 0
                        ? activeForegroundCaptureType
                        : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
                startForeground(NOTIFICATION_ID, buildNotification(),
                        type);
            } else {
                startForeground(NOTIFICATION_ID, buildNotification());
            }
            return true;
        } catch (RuntimeException error) {
            Log.e(SCHEDULE_TAG, "start_overlay_foreground_failed", error);
            return false;
        }
    }

    private void stopMediaProjection() {
        MediaProjection active = mediaProjection;
        mediaProjection = null;
        if (active == null) {
            return;
        }
        try {
            active.unregisterCallback(mediaProjectionCallback);
        } catch (RuntimeException ignored) {
        }
        active.stop();
    }

    private void stopTranslation() {
        translationGeneration++;
        mainHandler.removeCallbacks(advanceTranslationRunnable);
        mainHandler.removeCallbacks(recoverTranslationRunnable);
        cancelShortEndpointDrain();
        cancelStablePendingDrain();
        clearRemoteTranslationPartial();
        clearActiveTranslationAttempt();
        semanticStableBatching = false;
        semanticDraftEnabled = false;
        translationControllerConfig = null;
        translationControllerEpoch++;
        consecutiveTranslationFailures = 0;
        translationCircuitOpenUntilMs = 0L;
        translationProductionControl.onConfigurationChanged();
        translationRequests.clear();
        semanticTranslationBuffer.clear();
        stableSourceBuffer.clear();
        remoteTranslationResultCache.clear();
        droppedStableTranslationRequests = 0L;
        draftTranslationGate.reset();
        activeTranslationSource = "";
        RealtimeTranslationController controller = translationController;
        translationController = null;
        if (controller != null) {
            controller.close();
        }
    }

    private void queueRecognizedTranslation(String text, boolean stable) {
        queueRecognizedTranslation(text, stable, "", stable);
    }

    private void queueRecognizedTranslation(String text, boolean stable, String eventKey) {
        queueRecognizedTranslation(text, stable, eventKey, stable);
    }

    private void queueRecognizedTranslation(String text, boolean stable, String eventKey,
                                             boolean endpoint) {
        boolean shouldProduce = stable
                ? translationProductionControl.shouldProduceStable()
                : translationProductionControl.shouldProduceDraft(
                translationRequests.hasPending());
        if (!shouldProduce) {
            // Permanent failure waits for a new configuration; overload waits for the
            // stable queue to drain. The ASR source subtitle is unaffected either way.
            return;
        }
        if (text == null || !UnicodeText.hasWordContent(text)) {
            return;
        }
        String normalized = text.trim();
        long nowMs = SystemClock.elapsedRealtime();
        if (stable) {
            draftTranslationGate.reset();
        } else if (!draftTranslationGate.shouldSubmit(normalized, nowMs)) {
            return;
        }
        if (stable) {
            if (translationInFlight && activeTranslationStable
                    && normalized.equals(activeTranslationSource)) {
                return;
            }
            if (translationInFlight && !activeTranslationStable) {
                // A complete sentence arrived: the in-flight draft no longer matters.
                // Abort it (remote requests are cancelled outright) and clear its UI
                // partial immediately so the stable translation can advance at once.
                supersededTranslationDraftRequestId = activeTranslationControllerRequestId;
                RealtimeTranslationController controller = translationController;
                if (controller != null) {
                    controller.supersedeInFlightDraft();
                }
                clearRemoteTranslationPartial();
                draftTranslationText = "";
                lastTranslationText = committedTranslationText;
                updateTranslationView();
            }
            translationRequests.offerStable(normalized, nowMs,
                    semanticStableBatching ? stableTranslationMaximumCharacters() : 20,
                    eventKey, endpoint);
        } else {
            translationRequests.offerDraft(normalized, nowMs,
                    semanticStableBatching ? draftTranslationMaximumCharacters() : 20,
                    eventKey);
        }
        handleTranslationQueuePressure();
        if (translationInFlight) {
            if (translationResultReady) {
                schedulePendingTranslationAdvance(translationRequests.hasStable()
                        ? 0L : DRAFT_TRANSLATION_RESULT_HOLD_MS);
            }
            return;
        }
        if (translationController == null || !translationController.isRunning()) {
            translationRequests.clearDraft();
            return;
        }
        TranslationRequestQueue.Request next = translationRequests.poll(nowMs);
        if (next != null) {
            activeTranslationRequest = next;
            beginTranslation(next.text, false, next.stable, next.endpoint, next.queuedAtMs);
        }
    }

    private void handleTranslationQueuePressure() {
        TranslationRequestQueue.DroppedStableSummary dropped =
                translationRequests.consumeDroppedStableSummary();
        if (dropped.count > 0) {
            droppedStableTranslationRequests += dropped.count;
            Log.w(SCHEDULE_TAG, "drop kind=stable reason=bounded_backlog count="
                    + dropped.count + " total=" + droppedStableTranslationRequests);
            DiagnosticTrace.droppedStableTranslations(dropped);
        }
        if (translationRequests.consumeOverload()) {
            translationProductionControl.onOverload();
            translationStatus = droppedStableTranslationRequests > 0
                    ? "翻译正在追赶，已跳过 " + droppedStableTranslationRequests + " 段"
                    : "翻译正在追赶，已暂停临时译文";
            translationRequests.clearDraft();
            updateTranslationView();
        }
    }

    private int stableTranslationMaximumCharacters() {
        return translationControllerConfig != null && translationControllerConfig.remote
                ? REMOTE_STABLE_TRANSLATION_CHARACTERS
                : SemanticTranslationBuffer.MAXIMUM_CHUNK_CHARACTERS;
    }

    private int draftTranslationMaximumCharacters() {
        return translationControllerConfig != null && translationControllerConfig.remote
                ? REMOTE_DRAFT_TRANSLATION_CHARACTERS
                : SemanticTranslationBuffer.MAXIMUM_DRAFT_CHARACTERS;
    }

    private void beginTranslation(String text, boolean replaceSubtitle, boolean stable,
                                  boolean endpoint, long queuedAtMs) {
        RealtimeTranslationController controller = translationController;
        if (controller == null || !controller.isRunning() || text == null || text.trim().isEmpty()) {
            handleRejectedTranslationSubmission();
            return;
        }
        translationInFlight = true;
        translationResultReady = false;
        activeTranslationStable = stable;
        activeTranslationEndpoint = endpoint;
        if (replaceSubtitle) {
            setSubtitleText(text);
        }
        translationStatus = "正在翻译";
        updateTranslationView();
        updateLayout();
        String current = text.trim();
        activeTranslationSource = current;
        activeTranslationRequestGeneration = translationRequestGeneration;
        supersededTranslationDraftRequestId = -1L;
        Log.d(SCHEDULE_TAG, "dispatch kind=" + (stable ? "stable" : "draft")
                + " queue_ms=" + Math.max(0L, SystemClock.elapsedRealtime() - queuedAtMs)
                + " chars=" + current.length());
        String request = !stable || !controller.supportsContext() || previousFinalClause.isEmpty()
                ? current : "Previous context: " + previousFinalClause + "\nCurrent subtitle: " + current;
        long controllerRequestId = controller.submit(current, request, stable);
        if (controllerRequestId <= 0L) {
            handleRejectedTranslationSubmission();
            return;
        }
        activeTranslationControllerRequestId = controllerRequestId;
    }

    private void handleRejectedTranslationSubmission() {
        if (activeTranslationRequest != null && activeTranslationRequest.stable) {
            translationRequests.requeueFirst(activeTranslationRequest);
            handleTranslationQueuePressure();
        }
        clearActiveTranslationAttempt();
        translationRequests.clearDraft();
        disposeTranslationControllerForRecovery();
        consecutiveTranslationFailures++;
        translationStatus = "翻译恢复中：控制器未接收请求";
        scheduleTranslationRecovery(TranslationRecoveryPolicy.backoffMs(
                consecutiveTranslationFailures));
        updateTranslationView();
    }

    private void advancePendingTranslation() {
        if (!translationEnabled || translationController == null
                || !translationController.isRunning()) {
            clearActiveTranslationAttempt();
            return;
        }
        TranslationRequestQueue.Request next = translationRequests.poll(
                SystemClock.elapsedRealtime());
        translationInFlight = false;
        translationResultReady = false;
        activeTranslationStable = false;
        activeTranslationEndpoint = false;
        activeTranslationSource = "";
        activeTranslationRequest = null;
        if (next != null) {
            activeTranslationRequest = next;
            beginTranslation(next.text, false, next.stable, next.endpoint, next.queuedAtMs);
        }
    }

    private void schedulePendingTranslationAdvance(long delayMs) {
        mainHandler.removeCallbacks(advanceTranslationRunnable);
        mainHandler.postDelayed(advanceTranslationRunnable, delayMs);
    }

    private static String compactClause(String value) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        if (text.length() <= 96) {
            return text;
        }
        return UnicodeText.safeSuffix(text, 96);
    }

    private static final class TranslationControllerConfig {
        final File modelDirectory;
        final File modelFile;
        final String engineName;
        final String targetLanguage;
        final String modelTargetLanguage;
        final long cpuMask;
        final boolean remote;
        final String remoteApiUrl;
        final String remoteModel;
        final String remoteApiKey;
        final RemoteApiFormat remoteApiFormat;
        final boolean disableReasoning;
        final String inputLanguage;

        TranslationControllerConfig(File modelDirectory, File modelFile, String engineName,
                                    String targetLanguage, String modelTargetLanguage,
                                    long cpuMask) {
            this.modelDirectory = modelDirectory;
            this.modelFile = modelFile;
            this.engineName = engineName;
            this.targetLanguage = targetLanguage;
            this.modelTargetLanguage = modelTargetLanguage;
            this.cpuMask = cpuMask;
            this.remote = false;
            this.remoteApiUrl = "";
            this.remoteModel = "";
            this.remoteApiKey = "";
            this.remoteApiFormat = RemoteApiFormat.ANTHROPIC_MESSAGES;
            this.disableReasoning = true;
            this.inputLanguage = "auto";
        }

        private TranslationControllerConfig(String remoteApiUrl, String remoteModel,
                                            String remoteApiKey,
                                            RemoteApiFormat remoteApiFormat,
                                            boolean disableReasoning,
                                            String inputLanguage,
                                            String targetLanguage) {
            this.modelDirectory = null;
            this.modelFile = null;
            this.engineName = "anthropic-remote";
            this.targetLanguage = targetLanguage;
            this.modelTargetLanguage = "";
            this.cpuMask = 0L;
            this.remote = true;
            this.remoteApiUrl = remoteApiUrl;
            this.remoteModel = remoteModel;
            this.remoteApiKey = remoteApiKey;
            this.remoteApiFormat = remoteApiFormat;
            this.disableReasoning = disableReasoning;
            this.inputLanguage = inputLanguage;
        }

        static TranslationControllerConfig remote(String remoteApiUrl, String remoteModel,
                                                  String remoteApiKey,
                                                  RemoteApiFormat remoteApiFormat,
                                                  boolean disableReasoning,
                                                  String inputLanguage,
                                                  String targetLanguage) {
            return new TranslationControllerConfig(remoteApiUrl, remoteModel,
                    remoteApiKey, remoteApiFormat, disableReasoning,
                    inputLanguage, targetLanguage);
        }
    }

    private void clearTranslationHistory() {
        lastTranslationText = "";
        committedTranslationText = "";
        latestCommittedTranslationText = "";
        draftTranslationText = "";
        previousFinalClause = "";
        translationRequests.clear();
        semanticTranslationBuffer.clear();
        cancelShortEndpointDrain();
        cancelStablePendingDrain();
        draftTranslationGate.reset();
    }

    private void setSubtitleText(String text) {
        lastRecognitionText = text == null ? "" : text.trim();
        renderSubtitleText();
    }

    private void renderSubtitleText() {
        float fontPixels = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, activeFontSize,
                getResources().getDisplayMetrics());
        int availableTextWidth = Math.max(1, currentOverlayWidth()
                - overlayRoot.getPaddingLeft() - overlayRoot.getPaddingRight());
        int visibleLines = Math.max(1, subtitleView.getMaxLines());
        int maximumCharacters = Math.max(16, Math.min(160,
                Math.round((availableTextWidth / Math.max(1f, fontPixels)) * visibleLines)));
        String display = OverlayCaptionDisplayPolicy.recognitionText(
                lastRecognitionText, maximumCharacters, menuExpanded);
        subtitleView.setText(display);
    }

    private boolean translationFitsPage(String value) {
        if (translationView == null || overlayRoot == null || value == null || value.isEmpty()) {
            return true;
        }
        int availableTextWidth = Math.max(1, currentOverlayWidth()
                - overlayRoot.getPaddingLeft() - overlayRoot.getPaddingRight()
                - translationView.getPaddingLeft() - translationView.getPaddingRight());
        StaticLayout layout = StaticLayout.Builder.obtain(value, 0, value.length(),
                        translationView.getPaint(), availableTextWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(translationView.getIncludeFontPadding())
                .setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
                .build();
        int lineCapacity = menuExpanded
                ? collapsedTranslationLineCapacity() : translationView.getMaxLines();
        return layout.getLineCount() <= Math.max(1, lineCapacity);
    }

    private void reflowTranslationPage() {
        if (translationView == null) {
            return;
        }
        if (!translationEnabled || lastTranslationText.isEmpty()) {
            updateTranslationView();
            return;
        }
        if (menuExpanded) {
            updateTranslationView();
            return;
        }
        if (!committedTranslationText.isEmpty()
                && !translationFitsPage(committedTranslationText)
                && !latestCommittedTranslationText.isEmpty()) {
            committedTranslationText = latestCommittedTranslationText;
        }
        lastTranslationText = draftTranslationText.isEmpty()
                ? committedTranslationText
                : StreamingTranslationHistory.compose(committedTranslationText,
                draftTranslationText, this::translationFitsPage);
        updateTranslationView();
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
        int subtitleBudget = Math.round(available * 0.56f);
        int subtitleLines = Math.max(1, Math.min(10,
                subtitleBudget / subtitleLineHeight));
        int translationBudget = Math.max(translationLineHeight,
                available - subtitleLines * subtitleLineHeight);
        return Math.max(1, Math.min(8, translationBudget / translationLineHeight));
    }

    private static boolean isModelPathSafe(File directory, File entry) {
        if (directory == null || !directory.isDirectory() || entry == null || !entry.isFile()) {
            return false;
        }
        try {
            String root = directory.getCanonicalPath() + File.separator;
            return entry.getCanonicalPath().startsWith(root);
        } catch (java.io.IOException ignored) {
            return false;
        }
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

    private static String conciseRecognitionStatus(String status) {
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

    private static String normalizeInputLanguage(String language) {
        if ("zh".equals(language) || "yue".equals(language) || "en".equals(language)
                || "ja".equals(language) || "ko".equals(language)) {
            return language;
        }
        return "auto";
    }

    private static String conciseTranslationStatus(String status) {
        if (status == null || status.isEmpty()) {
            return "";
        }
        if (status.startsWith("正在加载")) {
            return "加载模型";
        }
        if (status.startsWith("正在翻译")) {
            return "正在翻译";
        }
        return status;
    }

    private static String conciseTranslationError(String message) {
        if (message == null || message.trim().isEmpty()) {
            return "未知错误";
        }
        String trimmed = message.trim();
        if (trimmed.length() <= 96) {
            return trimmed;
        }
        return UnicodeText.safePrefix(trimmed, 96) + "…";
    }

    private boolean showOverlay() {
        if (!overlayAttached) {
            try {
                windowManager.addView(overlayRoot, layoutParams);
                overlayAttached = true;
                overlayRoot.post(this::reconcileOverlayPosition);
            } catch (RuntimeException error) {
                handleOverlayWindowFailure("添加悬浮窗失败", error);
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
            SettingsBridge.putInt(this, "overlay_x", layoutParams.x);
            SettingsBridge.putInt(this, "overlay_y", layoutParams.y);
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

    private void updateLayout() {
        if (overlayAttached) {
            try {
                windowManager.updateViewLayout(overlayRoot, layoutParams);
            } catch (RuntimeException error) {
                handleOverlayWindowFailure("更新悬浮窗失败", error);
            }
        }
    }

    private void hideOverlay() {
        hideOverlayViewOnly();
        requestGracefulRecognitionStop(() -> drainTranslationBeforeStop(() -> {
            stopMediaProjection();
            activeForegroundCaptureType = 0;
            publishRecognitionRuntime(MainActivity.RUNTIME_STOPPED, "", false);
            stopForeground(true);
            stopSelf();
        }));
    }

    private void closeOverlayFromMenu() {
        activeCaptureGeneration = SettingsBridge.updateCaptureState(
                this, false, MainActivity.RUNTIME_STOPPED, "");
        hideOverlay();
    }

    private void handleOverlayWindowFailure(String message, RuntimeException error) {
        Log.e(SCHEDULE_TAG, message, error);
        hideOverlayViewOnly();
        activeCaptureGeneration = SettingsBridge.updateCaptureState(
                this, false, MainActivity.RUNTIME_ERROR, message);
        stopRecognition();
        stopTranslation();
        stopMediaProjection();
        activeForegroundCaptureType = 0;
        recognitionStatus = message;
        translationStatus = "等待本地识别";
        publishRecognitionRuntime(MainActivity.RUNTIME_ERROR, message, false);
        stopForeground(true);
        stopSelf();
    }

    private void hideOverlayViewOnly() {
        if (overlayAttached) {
            try {
                windowManager.removeView(overlayRoot);
            } catch (RuntimeException ignored) {
            }
            overlayAttached = false;
        }
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "实时字幕悬浮窗",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("保持实时字幕悬浮窗服务运行");
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent unlock = new Intent(this, SubtitleOverlayService.class);
        unlock.setAction(ACTION_SET_OVERLAY_LOCK);
        unlock.putExtra(EXTRA_LOCKED, false);
        PendingIntent unlockIntent = PendingIntent.getService(
                this, 1, unlock,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, SubtitleOverlayService.class);
        stop.setAction(ACTION_STOP_CAPTURE);
        PendingIntent stopIntent = PendingIntent.getService(
                this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("实时字幕悬浮窗")
                .setContentText(locked ? "字幕已固定，点击会穿透" : "字幕框正在运行")
                .setContentIntent(pendingIntent)
                .setOngoing(true);
        if (locked) {
            builder.addAction(android.R.drawable.ic_lock_lock, "解锁字幕", unlockIntent);
        }
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止字幕", stopIntent);
        return builder.build();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
