package app.lingualive.caption;

import android.Manifest;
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
import android.content.pm.PackageManager;
import android.content.res.Configuration;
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
import android.util.Log;
import android.view.WindowManager;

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
    public static final String EXTRA_VAD_SENSITIVITY = "vad_sensitivity";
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
    private static final int MAXIMUM_CONSUMED_RECOGNITION_EVENTS = 2_048;
    private OverlayWindow overlayWindow;
    private SharedPreferences preferences;
    private Handler mainHandler;
    private RealtimeRecognitionController recognitionController;
    private RealtimeRecognitionController drainingRecognitionController;
    private Runnable pendingGracefulRecognitionStopCompletion;
    private RealtimeTranslationController translationController;
    private DiagnosticLogCapture diagnosticLogCapture;
    private MediaProjection mediaProjection;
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
    private boolean translationEnabled;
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
    private ExactTranslationCache remoteTranslationResultCache =
            new ExactTranslationCache(64);
    private final StreamingTranslationPolicy.DraftGate draftTranslationGate =
            new StreamingTranslationPolicy.DraftGate();
    private long recognitionGeneration;
    private final CaptureStopGuard captureStopGuard = new CaptureStopGuard();
    private long activeCaptureGeneration;
    private long translationGeneration;
    private long translationRequestGeneration;
    private long activeTranslationRequestGeneration;
    private long translationControllerEpoch;
    private long activeTranslationControllerRequestId = -1L;
    private long supersededTranslationDraftRequestId = -1L;
    private int consecutiveTranslationFailures;
    private long translationCircuitOpenUntilMs;

    private long recognitionUnitId = 1L;
    private long recognitionVersion = 0L;
    private boolean recognitionUnitEnded = false;

    private long translationUnitId = 1L;
    private long translationVersion = 0L;
    private boolean translationUnitEnded = false;
    private final TranslationProductionControl translationProductionControl =
            new TranslationProductionControl();
    private final Set<String> consumedRecognitionEvents =
            Collections.synchronizedSet(new LinkedHashSet<>());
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
    private final MediaProjection.Callback mediaProjectionCallback =
            new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    activeCaptureGeneration = SettingsBridge.updateCaptureState(
                            SubtitleOverlayService.this, false,
                            CaptureState.RUNTIME_ERROR, "内部音频授权已结束");
                    mediaProjection = null;
                    stopRecognition();
                    stopTranslation();
                    recognitionStatus = "内部音频授权已结束";
                    translationStatus = "等待本地识别";
                    refreshHeader();
                    updateTranslationView();
                    publishRecognitionRuntime(CaptureState.RUNTIME_ERROR,
                            "内部音频授权已结束", false);
                    startOverlayForeground();
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        preferences = getSharedPreferences(AppSettings.PREFS, MODE_PRIVATE);
        mainHandler = new Handler(Looper.getMainLooper());
        createNotificationChannel();
        if (!startOverlayForeground()) {
            activeCaptureGeneration = SettingsBridge.updateCaptureState(
                    this, false, CaptureState.RUNTIME_ERROR, "无法启动字幕前台服务");
            stopSelf();
        }
        overlayWindow = new OverlayWindow(getApplicationContext(),
                getSystemService(WindowManager.class), new OverlayWindow.Listener() {
                    @Override
                    public void onCloseRequested() {
                        closeOverlayFromMenu();
                    }

                    @Override
                    public void onSettingsRequested() {
                        openControlApp();
                    }

                    @Override
                    public void onLockChanged(boolean locked) {
                        startOverlayForeground();
                    }

                    @Override
                    public void onCaptionLayoutChanged() {
                        reflowTranslationPage();
                    }

                    @Override
                    public void onWindowFailure(String message, RuntimeException error) {
                        handleOverlayWindowFailure(message, error);
                    }
                });
        diagnosticLogCapture = new DiagnosticLogCapture(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_SHOW : intent.getAction();
        if (intent == null) {
            activeCaptureGeneration = SettingsBridge.updateCaptureState(
                    this, false, CaptureState.RUNTIME_STOPPED, "");
        }
        if (DiagnosticLogCapture.ACTION_SHARE_SNAPSHOT.equals(action)) {
            diagnosticLogCapture.snapshotAsync(
                    intent.getParcelableExtra(DiagnosticLogCapture.EXTRA_SNAPSHOT_RECEIVER),
                    () -> stopIfIdleStart(startId));
            return START_NOT_STICKY;
        }
        if (ACTION_HIDE.equals(action)) {
            long commandGeneration = intent == null ? -1L
                    : intent.getLongExtra(EXTRA_CAPTURE_GENERATION, -1L);
            long currentGeneration = SettingsBridge.getCaptureState(this).generation;
            if (commandGeneration < 0L) {
                activeCaptureGeneration = SettingsBridge.updateCaptureState(
                        this, false, CaptureState.RUNTIME_STOPPED, "");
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
            long currentGeneration = SettingsBridge.getCaptureState(this).generation;
            if (commandGeneration < 0L) {
                commandGeneration = SettingsBridge.updateCaptureState(
                        this, false, CaptureState.RUNTIME_STOPPED, "");
            } else if (commandGeneration != currentGeneration) {
                stopIfIdleStart(startId);
                return START_NOT_STICKY;
            }
            activeCaptureGeneration = commandGeneration;
            final long stopGeneration = commandGeneration;
            requestGracefulRecognitionStop(() -> finishCaptureStop(stopGeneration));
            return START_STICKY;
        }
        if (ACTION_SET_APP_FOREGROUND.equals(action)) {
            appForeground = intent != null && intent.getBooleanExtra(EXTRA_APP_FOREGROUND, false);
            updateAppForegroundToken(intent);
            applyAppForegroundVisibility();
            if (!overlayWindow.isAttached() && recognitionController == null) {
                stopIfIdleStart(startId);
                return START_NOT_STICKY;
            }
            return START_STICKY;
        }
        if (ACTION_SET_OVERLAY_LOCK.equals(action)) {
            if (!overlayWindow.isAttached()) {
                return START_NOT_STICKY;
            }
            boolean locked = intent != null && intent.getBooleanExtra(EXTRA_LOCKED,
                    SettingsBridge.getBoolean(this, AppSettings.PREF_LOCKED, false));
            SettingsBridge.putBoolean(this, AppSettings.PREF_LOCKED, locked);
            overlayWindow.setLocked(locked);
            startOverlayForeground();
            return START_STICKY;
        }
        if (ACTION_UPDATE_APPEARANCE.equals(action)) {
            if (!overlayWindow.isAttached()) {
                stopIfIdleStart(startId);
                return START_NOT_STICKY;
            }
            applyAppearanceIntent(intent);
            return START_STICKY;
        }
        if (ACTION_RESET_OVERLAY_BOUNDS.equals(action)) {
            if (!overlayWindow.isAttached()) {
                return START_NOT_STICKY;
            }
            overlayWindow.resetBounds();
            return START_STICKY;
        }
        if (ACTION_UPDATE_SUBTITLE_ORDER.equals(action)) {
            if (!overlayWindow.isAttached()) {
                return START_NOT_STICKY;
            }
            boolean translationOnTop = intent != null && intent.getBooleanExtra(
                    EXTRA_TRANSLATION_ON_TOP, SettingsBridge.getBoolean(this,
                            AppSettings.PREF_TRANSLATION_ON_TOP, false));
            overlayWindow.setTranslationOnTop(translationOnTop);
            return START_STICKY;
        }
        if (ACTION_UPDATE_DIAGNOSTIC_LOG.equals(action)) {
            boolean enabled = intent != null && intent.getBooleanExtra(
                    EXTRA_DIAGNOSTIC_LOG_ENABLED, SettingsBridge.getBoolean(
                            this, AppSettings.PREF_DIAGNOSTIC_LOG_ENABLED, false));
            if (diagnosticLogCapture != null) {
                diagnosticLogCapture.sync(enabled);
            }
            return START_STICKY;
        }
        if (!Settings.canDrawOverlays(this)) {
            activeCaptureGeneration = SettingsBridge.updateCaptureState(
                    this, false, CaptureState.RUNTIME_ERROR, "悬浮窗权限不可用");
            stopSelf();
            return START_NOT_STICKY;
        }
        long commandGeneration = intent == null ? -1L
                : intent.getLongExtra(EXTRA_CAPTURE_GENERATION, -1L);
        CaptureState captureState = SettingsBridge.getCaptureState(this);
        boolean captureAction = ACTION_START_CAPTURE.equals(action)
                || ACTION_UPDATE_CONFIG.equals(action);
        if (captureAction && !captureState.acceptsStart(commandGeneration)) {
            stopIfIdleStart(startId);
            return START_NOT_STICKY;
        }
        if (ACTION_START_CAPTURE.equals(action) && captureStopGuard.isStopping()) {
            // Invalidate both ASR and translation drain callbacks before configuring
            // the new session. Native cleanup remains owned by the old workers.
            stopRecognition();
            stopTranslation();
            stopMediaProjection();
        }
        activeCaptureGeneration = captureState.generation;
        captureStartAllowed = ACTION_START_CAPTURE.equals(action)
                || (ACTION_UPDATE_CONFIG.equals(action)
                && !captureStopGuard.isStopping()
                && recognitionController != null && recognitionController.isRunning());
        // A share-only service start must restore the previous log session,
        // rather than replacing it with a new empty recording.
        diagnosticLogCapture.sync(SettingsBridge.getBoolean(
                this, AppSettings.PREF_DIAGNOSTIC_LOG_ENABLED, false));
        applyIntent(intent);
        configureTranslation(intent);
        if (ACTION_START_CAPTURE.equals(action)
                || (ACTION_UPDATE_CONFIG.equals(action) && captureStartAllowed)) {
            configureRecognition(intent);
        }
        if (!overlayWindow.show()) {
            return START_NOT_STICKY;
        }
        startOverlayForeground();
        return START_STICKY;
    }

    private void stopIfIdleStart(int startId) {
        if ((overlayWindow != null && overlayWindow.isAttached())
                || recognitionController != null || mediaProjection != null) {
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
        if (overlayWindow != null) {
            overlayWindow.hide();
        }
        if (diagnosticLogCapture != null) {
            diagnosticLogCapture.stop();
            diagnosticLogCapture = null;
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlayWindow != null) {
            overlayWindow.onConfigurationChanged();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void openControlApp() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    private void toggleAudioSource() {
        audioSource = "internal".equals(audioSource) ? "microphone" : "internal";
        SettingsBridge.putString(this, AppSettings.PREF_AUDIO_SOURCE, audioSource);
        recognitionStatus = "音源已切换，请在 App 中重新开始识别";
        stopRecognition();
        stopTranslation();
        stopMediaProjection();
        publishRecognitionRuntime(CaptureState.RUNTIME_STOPPED, "", false);
        startOverlayForeground();
        refreshHeader();
    }

    private void applyIntent(Intent intent) {
        appForeground = intent != null
                && intent.getBooleanExtra(EXTRA_APP_FOREGROUND, appForeground);
        updateAppForegroundToken(intent);
        String fallbackText = preferences.getString(AppSettings.PREF_PREVIEW_TEXT, "现在开始说话，识别结果会显示在这里。");
        String subtitle = intent == null ? fallbackText : intent.getStringExtra(EXTRA_TEXT);
        if (subtitle == null || subtitle.trim().isEmpty()) {
            subtitle = fallbackText;
        }
        int size = intent == null
                ? preferences.getInt(AppSettings.PREF_FONT_SIZE, 18)
                : intent.getIntExtra(EXTRA_FONT_SIZE, preferences.getInt(AppSettings.PREF_FONT_SIZE, 18));
        int persistedColorIndex = SettingsBridge.getInt(this,
                SubtitleColorPalette.PREF_INDEX, 0);
        int fallbackColor = SettingsBridge.getInt(this, SubtitleColorPalette.PREF_COLOR,
                SubtitleColorPalette.colorForIndex(persistedColorIndex));
        int color = intent == null ? fallbackColor : intent.getIntExtra(EXTRA_COLOR, fallbackColor);
        boolean customColor = SettingsBridge.getBoolean(this,
                SubtitleColorPalette.PREF_IS_CUSTOM, false);
        boolean textShadow = intent == null
                ? SettingsBridge.getBoolean(this, AppSettings.PREF_TEXT_SHADOW_ENABLED, true)
                : intent.getBooleanExtra(EXTRA_TEXT_SHADOW_ENABLED,
                SettingsBridge.getBoolean(this, AppSettings.PREF_TEXT_SHADOW_ENABLED, true));
        boolean locked = intent == null
                ? preferences.getBoolean(AppSettings.PREF_LOCKED, false)
                : intent.getBooleanExtra(EXTRA_LOCKED, preferences.getBoolean(AppSettings.PREF_LOCKED, false));
        translationEnabled = intent == null
                ? preferences.getBoolean(AppSettings.PREF_TRANSLATION_ENABLED, false)
                : intent.getBooleanExtra(EXTRA_TRANSLATION_ENABLED,
                preferences.getBoolean(AppSettings.PREF_TRANSLATION_ENABLED, false));
        boolean persistedTranslationOnTop = SettingsBridge.getBoolean(this,
                AppSettings.PREF_TRANSLATION_ON_TOP, false);
        boolean translationOnTop = intent == null
                ? persistedTranslationOnTop
                : intent.getBooleanExtra(EXTRA_TRANSLATION_ON_TOP,
                persistedTranslationOnTop);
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
                ? preferences.getString(AppSettings.PREF_TRANSLATION_MODEL, "") : requestedTranslationModel;
        String requestedInputLanguage = intent == null ? null
                : intent.getStringExtra(EXTRA_INPUT_LANGUAGE);
        inputLanguage = normalizeInputLanguage(requestedInputLanguage == null
                ? preferences.getString(AppSettings.PREF_INPUT_LANGUAGE, "auto") : requestedInputLanguage);
        String requestedTargetLanguage = intent == null ? null
                : intent.getStringExtra(EXTRA_TARGET_LANGUAGE);
        targetLanguage = requestedTargetLanguage == null
                ? preferences.getString(AppSettings.PREF_TARGET_LANGUAGE, "zh-CN") : requestedTargetLanguage;
        String requestedAudioSource = intent == null ? null
                : intent.getStringExtra(EXTRA_AUDIO_SOURCE);
        audioSource = requestedAudioSource == null
                ? preferences.getString(AppSettings.PREF_AUDIO_SOURCE, "microphone") : requestedAudioSource;
        if (targetLanguage == null || targetLanguage.trim().isEmpty()) {
            targetLanguage = "zh-CN";
        }
        if (audioSource == null || audioSource.trim().isEmpty()) {
            audioSource = "microphone";
        }

        if (!translationInFlight) {
            setSubtitleText(subtitle);
        }
        updateTranslationView();
        overlayWindow.setAppearance(size, persistedColorIndex, color, customColor, textShadow);
        overlayWindow.setLocked(locked);
        overlayWindow.setTranslationOnTop(translationOnTop);
        applyAppForegroundVisibility();
        refreshHeader();
    }

    /** Applies appearance and, while idle, the user's preview text. */
    private void applyAppearanceIntent(Intent intent) {
        int persistedColorIndex = SettingsBridge.getInt(this,
                SubtitleColorPalette.PREF_INDEX, 0);
        int fallbackColor = SettingsBridge.getInt(this, SubtitleColorPalette.PREF_COLOR,
                SubtitleColorPalette.colorForIndex(persistedColorIndex));
        int size = intent == null ? overlayWindow.fontSize()
                : intent.getIntExtra(EXTRA_FONT_SIZE, overlayWindow.fontSize());
        int color = intent == null ? fallbackColor
                : intent.getIntExtra(EXTRA_COLOR, fallbackColor);
        boolean textShadow = intent == null
                ? overlayWindow.textShadowEnabled()
                : intent.getBooleanExtra(EXTRA_TEXT_SHADOW_ENABLED,
                SettingsBridge.getBoolean(this, AppSettings.PREF_TEXT_SHADOW_ENABLED, true));
        boolean customColor = SettingsBridge.getBoolean(this,
                SubtitleColorPalette.PREF_IS_CUSTOM, false);
        if (recognitionController == null && !captureStopGuard.isStopping()
                && intent != null && intent.hasExtra(EXTRA_TEXT)) {
            setSubtitleText(intent.getStringExtra(EXTRA_TEXT));
        }
        overlayWindow.setAppearance(size, persistedColorIndex, color, customColor, textShadow);
        refreshHeader();
    }

    private void updateTranslationView() {
        updateTranslationView(translationUnitId, translationVersion);
    }

    private void updateTranslationView(long unitId, long version) {
        if (overlayWindow == null) {
            return;
        }
        String placeholder;
        if (!translationStatus.isEmpty()) {
            placeholder = "翻译 · " + translationStatus;
        } else if (translationModel != null && !translationModel.trim().isEmpty()) {
            placeholder = "翻译已开启 · 等待本地识别（目标：" + targetLanguage + "）";
        } else {
            placeholder = "翻译已开启 · 尚未选择可用翻译模型（目标：" + targetLanguage + "）";
        }
        overlayWindow.setTranslation(translationEnabled, unitId, version, lastTranslationText, placeholder);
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
        restoreRecognitionPrefixForTranslation();
        createTranslationController();
    }

    private void configureRemoteTranslation(RemoteApiFormat apiFormat) {
        boolean openAi = apiFormat == RemoteApiFormat.OPENAI_RESPONSES;
        String apiUrl = SettingsBridge.getString(this, openAi
                        ? AppSettings.PREF_OPENAI_TRANSLATION_BASE_URL
                        : AppSettings.PREF_REMOTE_TRANSLATION_API_URL,
                openAi ? AppSettings.DEFAULT_OPENAI_TRANSLATION_BASE_URL
                        : AppSettings.DEFAULT_REMOTE_TRANSLATION_API_URL);
        String model = SettingsBridge.getString(this, openAi
                        ? AppSettings.PREF_OPENAI_TRANSLATION_MODEL
                        : AppSettings.PREF_REMOTE_TRANSLATION_MODEL,
                openAi ? AppSettings.DEFAULT_OPENAI_TRANSLATION_MODEL
                        : AppSettings.DEFAULT_REMOTE_TRANSLATION_MODEL);
        String apiKey = SettingsBridge.getString(this, openAi
                ? AppSettings.PREF_OPENAI_TRANSLATION_API_KEY
                : AppSettings.PREF_REMOTE_TRANSLATION_API_KEY, "");
        boolean disableReasoning = SettingsBridge.getBoolean(this, openAi
                        ? AppSettings.PREF_OPENAI_TRANSLATION_DISABLE_REASONING
                        : AppSettings.PREF_REMOTE_TRANSLATION_DISABLE_REASONING,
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
        restoreRecognitionPrefixForTranslation();
        createTranslationController();
    }

    private void restoreRecognitionPrefixForTranslation() {
        if (!semanticStableBatching || stableSourceBuffer.stableText().isEmpty()) {
            return;
        }
        // ASR keeps its session when only translation changes. Its promoted
        // prefix will not be emitted again, so seed the new semantic buffer.
        List<String> ready = semanticTranslationBuffer.offerStable(
                stableSourceBuffer.stableText(), false, stableTranslationMaximumCharacters());
        for (int index = 0; index < ready.size(); index++) {
            queueRecognizedTranslation(ready.get(index), true,
                    "translation-prefix:" + translationGeneration + ":" + index, false);
        }
        if (!semanticTranslationBuffer.pendingText().isEmpty()) {
            scheduleStablePendingDrain(semanticTranslationBuffer.pendingText(),
                    SystemClock.elapsedRealtime());
        }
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
                                overlayWindow.updateLayout();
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
                            } else {
                                if (translationUnitEnded) {
                                    translationUnitId++;
                                    translationVersion = 0L;
                                    translationUnitEnded = false;
                                    committedTranslationText = "";
                                    draftTranslationText = "";
                                }
                                translationVersion++;
                                if (stable) {
                                    previousFinalClause = compactClause(source);
                                    latestCommittedTranslationText = displayedTranslation;
                                    committedTranslationText = displayedTranslation;
                                    draftTranslationText = "";
                                    lastTranslationText = committedTranslationText;
                                    translationUnitEnded = true;
                                } else {
                                    draftTranslationText = displayedTranslation;
                                    lastTranslationText = draftTranslationText;
                                }
                            }
                            translationStatus = "翻译就绪";
                            consecutiveTranslationFailures = 0;
                            translationCircuitOpenUntilMs = 0L;
                            activeTranslationControllerRequestId = -1L;
                            supersededTranslationDraftRequestId = -1L;
                            updateTranslationView(translationUnitId, translationVersion);
                            overlayWindow.updateLayout();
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
        if (translationUnitEnded) {
            translationUnitId++;
            translationVersion = 0L;
            translationUnitEnded = false;
            committedTranslationText = "";
            draftTranslationText = "";
        }
        translationVersion++;
        draftTranslationText = partial;
        lastTranslationText = draftTranslationText;
        translationStatus = "正在接收译文";
        updateTranslationView(translationUnitId, translationVersion);
        overlayWindow.updateLayout();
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
        overlayWindow.updateLayout();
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
            stopTranslation();
            stopMediaProjection();
            publishRecognitionRuntime(CaptureState.RUNTIME_STOPPED, "", false);
            startOverlayForeground();
            recognitionStatus = "";
            refreshHeader();
            return;
        }
        boolean internalAudio = "internal".equals(audioSource);
        if (internalAudio && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            rejectRecognitionConfiguration("内部音频需要 Android 10 或更高版本",
                    "内部音频需要 Android 10+");
            return;
        }
        String modelPath = intent.getStringExtra(EXTRA_ASR_MODEL_PATH);
        if (modelPath == null || modelPath.trim().isEmpty()) {
            rejectRecognitionConfiguration("未选择可用的识别模型", "未选择模型");
            return;
        }
        File modelFile = new File(modelPath);
        String directoryPath = intent.getStringExtra(EXTRA_ASR_MODEL_DIRECTORY);
        File modelDirectory = directoryPath == null ? null : new File(directoryPath);
        String engineName = intent.getStringExtra(EXTRA_ASR_ENGINE);
        String format = intent.getStringExtra(EXTRA_ASR_FORMAT);
        VoiceActivityPolicy.Sensitivity vadSensitivity = VoiceActivityPolicy.sensitivity(
                intent.getStringExtra(EXTRA_VAD_SENSITIVITY));
        String asrSourceLanguage = intent.getStringExtra(EXTRA_ASR_SOURCE_LANGUAGE);
        List<String> asrLanguages = intent.getStringArrayListExtra(EXTRA_ASR_LANGUAGES);
        long asrCpuMask = CpuCoreSelection.sanitize(
                intent.getLongExtra(EXTRA_ASR_CPU_MASK,
                        CpuCoreSelection.defaultMask(
                                CpuCoreSelection.ROLE_ASR, engineName)),
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, engineName));
        if (!SpeechRecognitionEngine.supports(engineName, format)) {
            rejectRecognitionConfiguration("不支持的识别模型引擎", "不支持的识别引擎");
            return;
        }
        if (!TranslationModelCompatibility.matchesCapabilities(inputLanguage,
                asrSourceLanguage, asrLanguages)) {
            rejectRecognitionConfiguration("识别模型不支持输入语言 " + inputLanguage,
                    "模型语言不兼容");
            return;
        }
        if (!modelFile.isFile() || !isModelPathSafe(modelDirectory, modelFile)) {
            rejectRecognitionConfiguration("识别模型文件不可用", "模型文件不可用");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            rejectRecognitionConfiguration("麦克风权限不可用，请回到设置重新授权",
                    "需要麦克风权限");
            return;
        }
        if (internalAudio && mediaProjection == null
                && (intent.getIntExtra(EXTRA_MEDIA_PROJECTION_RESULT_CODE, 0) != Activity.RESULT_OK
                || intent.getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA) == null)) {
            rejectRecognitionConfiguration("缺少系统内部音频授权，请重新开始字幕",
                    "需要系统内部音频授权");
            return;
        }
        if (!captureStopGuard.isStopping()
                && recognitionController != null && recognitionController.isRunning()
                && recognitionController.uses(
                modelDirectory, modelFile, engineName, format, audioSource,
                inputLanguage, asrCpuMask)) {
            recognitionController.setVadSensitivity(vadSensitivity);
            publishRecognitionRuntime(CaptureState.RUNTIME_RUNNING,
                    "本地识别正在运行", true);
            return;
        }
        // Retire the previous recognizer before publishing the new FGS type:
        // stopRecognition resets activeForegroundCaptureType.
        stopRecognition();
        if (!promoteForegroundForCapture(internalAudio)) {
            rejectRecognitionConfiguration("无法启动音频前台服务", "无法启动音频前台服务");
            return;
        }
        if (internalAudio) {
            if (!ensureMediaProjection(intent)) {
                rejectRecognitionConfiguration("缺少系统内部音频授权", "需要系统内部音频授权");
                return;
            }
        } else {
            stopMediaProjection();
        }
        final long controllerGeneration = recognitionGeneration;
        publishRecognitionRuntime(CaptureState.RUNTIME_STARTING,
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
                            recognitionStatus = OverlayWindow.conciseRecognitionStatus(status);
                            boolean loading = status != null && status.startsWith("正在加载");
                            publishRecognitionRuntime(loading
                                            ? CaptureState.RUNTIME_STARTING
                                            : CaptureState.RUNTIME_RUNNING,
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
                                recognitionVersion++;
                                setSubtitleText(recognitionUnitId, recognitionVersion, finalDisplay);
                                if (endpointReason.isSemanticBoundary() || endpointReason == EndpointReason.STOP) {
                                    recognitionUnitEnded = true;
                                } else {
                                    recognitionUnitEnded = false;
                                }
                                overlayWindow.updateLayout();
                            } else {
                                stableSourceBuffer.append(stableDelta);
                                completeSource = "";
                                recognitionVersion++;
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
                            publishRecognitionRuntime(CaptureState.RUNTIME_ERROR,
                                    "识别失败：" + message, false);
                            startOverlayForeground();
                            recognitionStatus = "识别失败";
                            translationStatus = "等待本地识别";
                            clearTranslationHistory();
                            refreshHeader();
                            setSubtitleText("识别失败：" + message);
                            updateTranslationView();
                            overlayWindow.updateLayout();
                        });
                    }
                });
        recognitionController.setVadSensitivity(vadSensitivity);
        recognitionController.start();
    }

    private void rejectRecognitionConfiguration(String message, String status) {
        stopRecognition();
        stopTranslation();
        stopMediaProjection();
        publishRecognitionRuntime(CaptureState.RUNTIME_ERROR, message, false);
        recognitionStatus = status;
        translationStatus = "等待本地识别";
        clearTranslationHistory();
        updateTranslationView();
        startOverlayForeground();
        refreshHeader();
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
        recognitionUnitEnded = true;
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
        if (recognitionUnitEnded) {
            recognitionUnitId++;
            recognitionVersion = 0L;
            recognitionUnitEnded = false;
        }
        recognitionVersion++;
        setSubtitleText(recognitionUnitId, recognitionVersion, text);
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
            if (!isRemoteTranslationSelected() || hasSubstantialDraftContent(requestText)) {
                queueRecognizedTranslation(requestText, false, eventKey);
            }
        }
        overlayWindow.updateLayout();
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
        captureStopGuard.cancel();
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
        long token = captureStopGuard.begin(activeCaptureGeneration);
        pendingGracefulRecognitionStopCompletion = captureStopGuard.guard(
                token, this::currentCaptureGeneration,
                () -> drainTranslationBeforeStop(token, completion));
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

    private long currentCaptureGeneration() {
        return SettingsBridge.getCaptureState(this).generation;
    }

    private void drainTranslationBeforeStop(long token, Runnable completion) {
        flushPendingTranslationForStop();
        long deadline = SystemClock.elapsedRealtime() + GRACEFUL_TRANSLATION_DRAIN_MS;
        Runnable poll = new Runnable() {
            @Override
            public void run() {
                boolean pending = translationInFlight || translationRequests.hasPending()
                        || !semanticTranslationBuffer.pendingText().isEmpty();
                if (translationEnabled && pending
                        && SystemClock.elapsedRealtime() < deadline) {
                    mainHandler.postDelayed(captureStopGuard.guard(
                            token, SubtitleOverlayService.this::currentCaptureGeneration, this),
                            GRACEFUL_TRANSLATION_POLL_MS);
                    return;
                }
                stopTranslation();
                captureStopGuard.cancel();
                completion.run();
            }
        };
        mainHandler.post(captureStopGuard.guard(token, this::currentCaptureGeneration, poll));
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
        // A closing worker may still return a result. Keep its cache isolated
        // from controllers created for the next model/language configuration.
        remoteTranslationResultCache = new ExactTranslationCache(64);
        droppedStableTranslationRequests = 0L;
        draftTranslationGate.reset();
        translationUnitEnded = true;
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

    private boolean isRemoteTranslationSelected() {
        return translationControllerConfig != null && translationControllerConfig.remote;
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
        overlayWindow.updateLayout();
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
        translationUnitEnded = true;
        updateTranslationView(translationUnitId, ++translationVersion);
    }

    private void setSubtitleText(String text) {
        setSubtitleText(recognitionUnitId, recognitionVersion, text);
    }

    private void setSubtitleText(long unitId, long version, String text) {
        lastRecognitionText = text == null ? "" : text.trim();
        if (overlayWindow != null) {
            overlayWindow.setRecognitionText(unitId, version, lastRecognitionText);
        }
    }

    private boolean translationFitsPage(String text) {
        return overlayWindow.translationFitsPage(text);
    }

    private void reflowTranslationPage() {
        if (overlayWindow == null) {
            return;
        }
        if (!translationEnabled || lastTranslationText.isEmpty()) {
            updateTranslationView();
            return;
        }
        if (overlayWindow.isMenuExpanded()) {
            updateTranslationView();
            return;
        }
        committedTranslationText = StreamingTranslationHistory.reflowCommitted(
                committedTranslationText, latestCommittedTranslationText, this::translationFitsPage);
        lastTranslationText = draftTranslationText.isEmpty()
                ? committedTranslationText
                : draftTranslationText;
        updateTranslationView();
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

    private static String normalizeInputLanguage(String language) {
        if ("zh".equals(language) || "yue".equals(language) || "en".equals(language)
                || "ja".equals(language) || "ko".equals(language)) {
            return language;
        }
        return "auto";
    }

    private void refreshHeader() {
        if (overlayWindow != null) {
            overlayWindow.setStatus(recognitionStatus, audioSource);
        }
    }

    private void applyAppForegroundVisibility() {
        if (overlayWindow != null) {
            overlayWindow.setAppForeground(appForeground);
        }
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

    private void hideOverlay() {
        overlayWindow.hide();
        final long stopGeneration = activeCaptureGeneration;
        requestGracefulRecognitionStop(() -> finishCaptureStop(stopGeneration));
    }

    private void finishCaptureStop(long stopGeneration) {
        stopMediaProjection();
        activeForegroundCaptureType = 0;
        SettingsBridge.publishCaptureRuntime(this, stopGeneration,
                false, CaptureState.RUNTIME_STOPPED, "");
        if (!overlayWindow.isAttached()) {
            stopForeground(true);
            stopSelf();
            return;
        }
        // SHOW may have attached a new preview while the old capture drained.
        recognitionStatus = "";
        refreshHeader();
        startOverlayForeground();
    }

    private void closeOverlayFromMenu() {
        activeCaptureGeneration = SettingsBridge.updateCaptureState(
                this, false, CaptureState.RUNTIME_STOPPED, "");
        hideOverlay();
    }

    private void handleOverlayWindowFailure(String message, RuntimeException error) {
        Log.e(SCHEDULE_TAG, message, error);
        overlayWindow.hide();
        activeCaptureGeneration = SettingsBridge.updateCaptureState(
                this, false, CaptureState.RUNTIME_ERROR, message);
        stopRecognition();
        stopTranslation();
        stopMediaProjection();
        activeForegroundCaptureType = 0;
        recognitionStatus = message;
        translationStatus = "等待本地识别";
        publishRecognitionRuntime(CaptureState.RUNTIME_ERROR, message, false);
        stopForeground(true);
        stopSelf();
    }

    private static boolean hasSubstantialDraftContent(String text) {
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        int cjk = 0;
        int words = 0;
        boolean inWord = false;
        boolean hasBoundary = false;
        String trimmed = text.trim();
        for (int index = 0; index < trimmed.length();) {
            int codePoint = trimmed.codePointAt(index);
            index += Character.charCount(codePoint);
            if (UnicodeText.isCjkCodePoint(codePoint)) {
                cjk++;
            }
            boolean word = UnicodeText.isWordCodePoint(codePoint);
            if (word && !inWord) {
                words++;
            }
            inWord = word;
            if (UnicodeText.isSoftBoundary(codePoint) || UnicodeText.isTerminal(codePoint)) {
                hasBoundary = true;
            }
        }
        return cjk >= 12 || words >= 5 || (hasBoundary && (cjk >= 6 || words >= 3));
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
        boolean locked = overlayWindow != null && overlayWindow.isLocked();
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

}
