package app.lingualive.caption;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The user-facing control surface. Model files remain outside the APK. */
public final class MainActivity extends Activity implements ModelOperationCoordinator.Listener {
    public static final String PREFS = "subtitle_settings";

    private static final int COLOR_BACKGROUND = Color.rgb(242, 242, 247);
    private static final int COLOR_SURFACE = Color.WHITE;
    private static final int COLOR_CONTROL = Color.rgb(248, 248, 250);
    private static final int COLOR_TEXT = Color.rgb(28, 28, 30);
    private static final int COLOR_TEXT_SECONDARY = Color.rgb(110, 110, 115);
    private static final int COLOR_ACCENT = Color.rgb(0, 122, 102);
    private static final int COLOR_ACCENT_SOFT = Color.rgb(229, 246, 241);
    private static final int COLOR_BLUE = Color.rgb(10, 112, 230);
    private static final int COLOR_BORDER = Color.rgb(209, 209, 214);
    private static final int COLOR_WARNING = Color.rgb(168, 91, 0);
    private static final int COLOR_LIVE = Color.rgb(215, 0, 21);
    private static final int COLOR_SUCCESS = Color.rgb(22, 132, 86);
    private static final int NAVIGATION_HEIGHT_DP = 64;
    private static final int MAX_PAGE_WIDTH_DP = 640;

    private static final int IMPORT_MODEL_FILE_REQUEST = 1001;
    private static final int MICROPHONE_REQUEST = 1002;
    private static final int IMPORT_MODEL_DIRECTORY_REQUEST = 1003;
    private static final int MEDIA_PROJECTION_REQUEST = 1004;
    private static final int IMPORT_TRANSLATION_DIRECTORY_REQUEST = 1005;
    private static final int NOTIFICATION_REQUEST = 1006;
    private static final int MIN_FONT_SIZE_SP = 18;
    private static final int MAX_FONT_SIZE_SP = 42;
    private static final String STATE_SELECTED_MAIN_PAGE = "selected_main_page";
    private static final String PREF_ASR_MODEL = "asr_model_id";
    private static final String PREF_TRANSLATION_MODEL = "translation_model_id";
    private static final String PREF_TRANSLATION_ENABLED = "translation_enabled";
    private static final String PREF_INPUT_LANGUAGE = "input_language";
    private static final String PREF_TARGET_LANGUAGE = "target_language";
    private static final String PREF_AUDIO_SOURCE = "audio_source";
    private static final String PREF_RECOGNITION_ENABLED = "recognition_enabled";
    private static final String PREF_MICROPHONE_PERMISSION_REQUESTED =
            "microphone_permission_requested";
    private static final String PREF_NOTIFICATION_PERMISSION_REQUESTED =
            "notification_permission_requested";
    static final String PREF_RECOGNITION_RUNTIME_STATE = "recognition_runtime_state";
    static final String PREF_RECOGNITION_RUNTIME_MESSAGE = "recognition_runtime_message";
    static final String RUNTIME_STOPPED = "stopped";
    static final String RUNTIME_STARTING = "starting";
    static final String RUNTIME_RUNNING = "running";
    static final String RUNTIME_ERROR = "error";
    static final String PREF_TRANSLATION_ON_TOP = "translation_on_top";
    static final String PREF_TEXT_SHADOW_ENABLED = "text_shadow_enabled";
    private static final String AUDIO_MICROPHONE = "microphone";
    private static final String AUDIO_INTERNAL = "internal";
    private static final String MODELSCOPE_RESOLVE =
            "https://modelscope.cn/models/%s/resolve/master/%s";
    private static final String HUGGING_FACE_RESOLVE =
            "https://huggingface.co/%s/resolve/main/%s";
    private static final String[] SENSEVOICE_FILES = {
            "model_quant.onnx", "am.mvn", "config.yaml", "configuration.json", "tokens.json"
    };
    private static final String[] SENSEVOICE_SHA256 = {
            "21dc965f689a78d1604717bf561e40d5a236087c85a95584567835750549e822",
            "", "", "", ""
    };
    private static final String[] OPUS_EN_ZH_FILES = {
            "onnx/encoder_model_quantized.onnx",
            "onnx/decoder_model_merged_quantized.onnx",
            "config.json", "source.spm", "target.spm", "vocab.json"
    };
    private static final String[] OPUS_EN_ZH_SHA256 = {
            "d3b7912bf6a9bd27e4c074c2df91d4ff3d5b4bc5f7f6c8d7cc9c805c98fbafee",
            "023be4f841f4c47cd65fffcbaa81c0d99d7f7e0138f7ba0e03fa220a4e688aff",
            "", "", "", ""
    };
    private static final String[] HY_MT_Q4_FILES = {
            "HY-MT1.5-1.8B-Q4_K_M.gguf"
    };
    private static final String[] HY_MT_Q4_SHA256 = {
            "4383ac0c3c8e476de98ff979c2a3f069f8c4fb385e7860cf2d28da896cc477c7"
    };

    private static final String[] INPUT_LANGUAGE_CODES = {"auto", "zh", "yue", "en", "ja", "ko"};
    private static final String[] INPUT_LANGUAGE_LABELS = {
            "自动检测", "中文（普通话）", "粤语", "英语", "日语", "韩语"
    };
    private static final String[] TARGET_LANGUAGE_CODES = {"zh-CN", "en", "ja", "ko"};
    private static final String[] TARGET_LANGUAGE_LABELS = {
            "简体中文", "英语", "日语", "韩语"
    };

    private SharedPreferences preferences;
    private TextView sessionStatus;
    private TextView sessionDetail;
    private TextView overlayStatus;
    private TextView fontSizeValue;
    private TextView colorValue;
    private View colorPreview;
    private LinearLayout colorOptions;
    private LinearLayout colorPresetGrid;
    private Button colorOptionsButton;
    private TextView modelPathValue;
    private TextView modelDiscoveryValue;
    private TextView asrRuntimeValue;
    private TextView translationRuntimeValue;
    private TextView configurationValue;
    private TextView audioSourceHint;
    private TextView asrModelValue;
    private TextView translationModelValue;
    private TextView inputLanguageValue;
    private TextView targetLanguageValue;
    private TextView translationDirectionValue;
    private TextView styleOriginalPreview;
    private TextView styleTranslationPreview;
    private EditText subtitleInput;
    private Button recognitionButton;
    private Button overlayPermissionButton;
    private Button settingsOverlayPermissionButton;
    private Button recordingPermissionButton;
    private Button notificationPermissionButton;
    private Button recognitionProbeButton;
    private Button translationProbeButton;
    private Button downloadRecognitionButton;
    private Button downloadTranslationButton;
    private Button importRecognitionButton;
    private Button importTranslationButton;
    private ProgressBar asrDownloadProgress;
    private ProgressBar translationDownloadProgress;
    private Switch lockedSwitch;
    private Switch translationSwitch;
    private Switch autoShowSwitch;
    private Switch textShadowSwitch;
    private SeekBar fontSizeSeekBar;
    private Spinner asrModelSpinner;
    private Spinner inputLanguageSpinner;
    private Spinner translationModelSpinner;
    private Spinner targetLanguageSpinner;
    private LinearLayout asrCpuCoreSection;
    private LinearLayout asrCpuCoreOptions;
    private TextView asrCpuCoreSummary;
    private LinearLayout translationCpuCoreSection;
    private LinearLayout translationCpuCoreOptions;
    private TextView translationCpuCoreSummary;
    private RadioGroup audioSourceGroup;
    private RadioGroup subtitleOrderGroup;
    private LinearLayout translationControls;
    private LinearLayout stylePreviewStack;
    private int microphoneRadioId;
    private int internalAudioRadioId;
    private int originalTopRadioId;
    private int translationTopRadioId;
    private View translationModelRow;
    private View targetLanguageRow;
    private View[] mainPages;
    private TextView[] navigationItems;
    private int selectedMainPage;
    private int colorIndex;
    private int subtitleColor;
    private boolean customSubtitleColor;
    private boolean colorOptionsExpanded;
    private boolean populatingModels;
    private boolean populatingCpuCores;
    private boolean uiReady;
    private boolean pendingRecognitionStart;
    private boolean pendingOverlayPermissionStart;
    private boolean changingAudioSource;
    private boolean changingSubtitleOrder;
    private boolean appForeground;
    private int mediaProjectionResultCode;
    private Intent mediaProjectionData;
    private long renderedModelRevision = -1L;
    private long renderedModelCompletionId = -1L;
    private final Handler coreConfigurationHandler = new Handler(Looper.getMainLooper());
    private final Runnable applyCoreConfiguration = () -> {
        if (uiReady && !isFinishing() && !isDestroyed()) {
            updateOverlay();
        }
    };

    private final List<ModelRepository.ModelInfo> allModels = new ArrayList<>();
    private final List<ModelRepository.ModelInfo> asrModels = new ArrayList<>();
    private final List<ModelRepository.ModelInfo> translationModels = new ArrayList<>();
    private final SharedPreferences.OnSharedPreferenceChangeListener capturePreferenceListener =
            (sharedPreferences, key) -> {
                if (PREF_RECOGNITION_ENABLED.equals(key)
                        && !sharedPreferences.getBoolean(PREF_RECOGNITION_ENABLED, false)) {
                    runOnUiThread(this::synchronizeStoppedCaptureState);
                }
                if (PREF_RECOGNITION_RUNTIME_STATE.equals(key)
                        || PREF_RECOGNITION_RUNTIME_MESSAGE.equals(key)) {
                    runOnUiThread(this::updateConfigurationSummary);
                }
                if (SubtitleColorPalette.PREF_INDEX.equals(key)
                        || SubtitleColorPalette.PREF_COLOR.equals(key)
                        || SubtitleColorPalette.PREF_IS_CUSTOM.equals(key)) {
                    runOnUiThread(() -> {
                        reloadSubtitleColor();
                        refreshStyleLabels();
                    });
                }
                if (PREF_TRANSLATION_ON_TOP.equals(key)) {
                    runOnUiThread(this::synchronizeTranslationOrderState);
                }
                if ("locked".equals(key)) {
                    runOnUiThread(this::synchronizeLockState);
                }
                if ("font_size".equals(key)) {
                    runOnUiThread(this::synchronizeFontSizeState);
                }
                if (PREF_TEXT_SHADOW_ENABLED.equals(key)) {
                    runOnUiThread(this::synchronizeTextShadowState);
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureEdgeToEdgeWindow();
        selectedMainPage = savedInstanceState == null
                ? 0 : savedInstanceState.getInt(STATE_SELECTED_MAIN_PAGE, 0);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        Boolean captionProcessRunning = captionProcessRunningState();
        boolean clearStaleCapture = savedInstanceState == null
                && preferences.getBoolean(PREF_RECOGNITION_ENABLED, false)
                && Boolean.FALSE.equals(captionProcessRunning);
        if (clearStaleCapture) {
            preferences.edit()
                    .putBoolean(PREF_RECOGNITION_ENABLED, false)
                    .putString(PREF_RECOGNITION_RUNTIME_STATE, RUNTIME_STOPPED)
                    .putString(PREF_RECOGNITION_RUNTIME_MESSAGE, "")
                    .apply();
        }
        // Keep Activity startup cheap: no Service, native runtime, or model is loaded here.
        reloadSubtitleColor();
        setContentView(createContentView());
        uiReady = true;
        preferences.registerOnSharedPreferenceChangeListener(capturePreferenceListener);
        refreshModels();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt(STATE_SELECTED_MAIN_PAGE, selectedMainPage);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ModelOperationCoordinator.registerListener(this);
        appForeground = true;
        reloadSubtitleColor();
        refreshStyleLabels();
        synchronizeTranslationOrderState();
        synchronizeLockState();
        synchronizeFontSizeState();
        refreshPermissionState();
        ModelOperationCoordinator.Snapshot modelSnapshot =
                ModelOperationCoordinator.snapshot();
        refreshModels();
        renderedModelCompletionId = modelSnapshot.completionId;
        renderModelOperationSnapshot(modelSnapshot);
        synchronizeStoppedCaptureState();
        setOverlayAppForeground(true);
        if (pendingOverlayPermissionStart && Settings.canDrawOverlays(this)) {
            pendingOverlayPermissionStart = false;
            beginRecognitionFromPrimaryAction();
        }
    }

    @Override
    protected void onPause() {
        ModelOperationCoordinator.unregisterListener(this);
        if (subtitleInput != null) {
            preferences.edit().putString("preview_text", subtitleInput.getText().toString()).apply();
        }
        appForeground = false;
        setOverlayAppForeground(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ModelOperationCoordinator.unregisterListener(this);
        coreConfigurationHandler.removeCallbacks(applyCoreConfiguration);
        preferences.unregisterOnSharedPreferenceChangeListener(capturePreferenceListener);
        super.onDestroy();
    }

    @Override
    public void onModelOperationChanged(ModelOperationCoordinator.Snapshot snapshot) {
        runOnUiThread(() -> {
            if (!appForeground || isFinishing() || isDestroyed()) {
                return;
            }
            renderModelOperationSnapshot(snapshot);
        });
    }

    private View createContentView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BACKGROUND);

        FrameLayout pageHost = new FrameLayout(this);
        ScrollView captionsPage = pageScroll(R.id.page_captions);
        ScrollView modelsPage = pageScroll(R.id.page_models);
        ScrollView settingsPage = pageScroll(R.id.page_settings);
        LinearLayout captionsContent = (LinearLayout) captionsPage.getChildAt(0);
        LinearLayout modelsContent = (LinearLayout) modelsPage.getChildAt(0);
        LinearLayout settingsContent = (LinearLayout) settingsPage.getChildAt(0);
        addPageHeader(captionsContent, "实时字幕", "本机识别与翻译");
        addPageHeader(modelsContent, "模型", "管理本地识别与翻译模型");
        addPageHeader(settingsContent, "设置", "悬浮字幕、外观与权限");
        pageHost.addView(captionsPage);
        pageHost.addView(modelsPage);
        pageHost.addView(settingsPage);
        mainPages = new View[]{captionsPage, modelsPage, settingsPage};
        root.addView(pageHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout content = captionsContent;

        LinearLayout statusCard = card();
        sessionStatus = text("正在检查运行状态", 20, COLOR_TEXT);
        sessionStatus.setId(R.id.value_session_status);
        sessionStatus.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        statusCard.addView(sessionStatus);
        sessionDetail = text("正在读取本地模型与权限。", 14, COLOR_TEXT_SECONDARY);
        sessionDetail.setId(R.id.value_session_detail);
        sessionDetail.setPadding(0, dp(6), 0, 0);
        sessionDetail.setLineSpacing(dp(2), 1f);
        statusCard.addView(sessionDetail);
        overlayStatus = text("正在检查悬浮窗权限", 13, COLOR_TEXT_SECONDARY);
        overlayStatus.setId(R.id.value_overlay_status);
        overlayStatus.setPadding(0, dp(10), 0, 0);
        statusCard.addView(overlayStatus);
        content.addView(statusCard, margins(0, dp(18), 0, 0));

        overlayPermissionButton = secondaryButton("授权悬浮窗");
        overlayPermissionButton.setId(R.id.action_overlay_permission);
        overlayPermissionButton.setOnClickListener(v -> requestOverlayPermission());
        content.addView(overlayPermissionButton, margins(0, dp(12), 0, 0));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        Button showButton = secondaryButton("显示悬浮窗");
        showButton.setId(R.id.action_show_overlay);
        showButton.setContentDescription("显示悬浮字幕");
        showButton.setOnClickListener(v -> showOverlay());
        actions.addView(showButton, weightedMargins(1f, 0, 0, dp(6), 0));

        Button hideButton = secondaryButton("停止并隐藏");
        hideButton.setId(R.id.action_hide_overlay);
        hideButton.setContentDescription("隐藏并停止悬浮字幕");
        hideButton.setTextColor(COLOR_LIVE);
        hideButton.setOnClickListener(v -> hideOverlay());
        actions.addView(hideButton, weightedMargins(1f, dp(6), 0, 0, 0));
        content.addView(actions, margins(0, dp(8), 0, 0));

        autoShowSwitch = new Switch(this);
        autoShowSwitch.setText("开机后恢复字幕悬浮窗");
        autoShowSwitch.setId(R.id.switch_auto_show_overlay);
        configureSwitch(autoShowSwitch);
        autoShowSwitch.setChecked(preferences.getBoolean("auto_show_overlay", false));
        autoShowSwitch.setOnCheckedChangeListener((button, enabled) -> {
            preferences.edit().putBoolean("auto_show_overlay", enabled).apply();
            updateConfigurationSummary();
        });
        content.addView(sectionTitle("会话"), margins(0, dp(24), 0, dp(8)));
        modelsContent.addView(sectionTitle("语音识别"), margins(0, dp(18), 0, dp(8)));
        modelsContent.addView(sectionDescription("将音频转换为原文字幕。"));
        modelsContent.addView(fieldLabel("识别模型"), margins(0, dp(10), 0, 0));
        asrModelSpinner = createSpinner();
        asrModelSpinner.setId(R.id.picker_asr_model);
        asrModelSpinner.setContentDescription("选择语音识别模型");
        modelsContent.addView(asrModelSpinner);
        asrCpuCoreSection = createCpuCoreSection(CpuCoreSelection.ROLE_ASR);
        modelsContent.addView(asrCpuCoreSection, margins(0, dp(10), 0, 0));
        recognitionProbeButton = compactButton("检查");
        recognitionProbeButton.setId(R.id.action_probe_asr_model);
        recognitionProbeButton.setContentDescription("检查当前识别模型");
        recognitionProbeButton.setOnClickListener(view -> probeSelectedRecognitionModel());
        downloadRecognitionButton = compactButton("下载");
        downloadRecognitionButton.setId(R.id.action_download_asr_model);
        downloadRecognitionButton.setContentDescription("从魔搭优先下载推荐识别模型");
        downloadRecognitionButton.setOnClickListener(v -> confirmRecommendedDownload(false));
        importRecognitionButton = compactButton("导入");
        importRecognitionButton.setId(R.id.action_import_asr_model);
        importRecognitionButton.setContentDescription("导入识别模型目录");
        importRecognitionButton.setOnClickListener(v -> importModelDirectory(false));
        modelsContent.addView(actionRow(recognitionProbeButton,
                downloadRecognitionButton, importRecognitionButton), margins(0, dp(8), 0, 0));
        asrRuntimeValue = modelStatusText(R.id.value_asr_runtime);
        modelsContent.addView(asrRuntimeValue, margins(0, dp(8), 0, 0));
        asrDownloadProgress = modelDownloadProgress();
        modelsContent.addView(asrDownloadProgress, modelProgressMargins());

        content.addView(fieldLabel("输入语言"), margins(0, dp(12), 0, 0));
        inputLanguageSpinner = createSpinner();
        inputLanguageSpinner.setId(R.id.picker_input_language);
        inputLanguageSpinner.setContentDescription("选择输入语言");
        ArrayAdapter<String> inputLanguageAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, INPUT_LANGUAGE_LABELS);
        inputLanguageAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        inputLanguageSpinner.setAdapter(inputLanguageAdapter);
        inputLanguageSpinner.setSelection(indexOfInputLanguage(
                preferences.getString(PREF_INPUT_LANGUAGE, "auto")));
        inputLanguageSpinner.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                preferences.edit().putString(PREF_INPUT_LANGUAGE, INPUT_LANGUAGE_CODES[
                        clamp(position, 0, INPUT_LANGUAGE_CODES.length - 1)]).apply();
                onConfigurationChanged();
            }
        });
        content.addView(inputLanguageSpinner);

        translationSwitch = new Switch(this);
        translationSwitch.setText("开启翻译输出");
        translationSwitch.setId(R.id.switch_translation);
        configureSwitch(translationSwitch);
        translationSwitch.setChecked(preferences.getBoolean(PREF_TRANSLATION_ENABLED, false));
        translationSwitch.setOnCheckedChangeListener((button, enabled) -> {
            preferences.edit().putBoolean(PREF_TRANSLATION_ENABLED, enabled).apply();
            onConfigurationChanged();
        });
        content.addView(translationSwitch, margins(0, dp(14), 0, 0));

        modelsContent.addView(sectionTitle("翻译"), margins(0, dp(24), 0, dp(8)));
        modelsContent.addView(sectionDescription("将识别结果持续翻译为目标语言。"));
        modelsContent.addView(fieldLabel("翻译模型"), margins(0, dp(10), 0, 0));
        translationModelSpinner = createSpinner();
        translationModelSpinner.setId(R.id.picker_translation_model);
        translationModelSpinner.setContentDescription("选择翻译模型");
        modelsContent.addView(translationModelSpinner);
        translationCpuCoreSection = createCpuCoreSection(CpuCoreSelection.ROLE_TRANSLATION);
        modelsContent.addView(translationCpuCoreSection, margins(0, dp(10), 0, 0));
        translationProbeButton = compactButton("检查");
        translationProbeButton.setId(R.id.action_probe_translation_model);
        translationProbeButton.setContentDescription("检查当前翻译模型");
        translationProbeButton.setOnClickListener(view -> probeSelectedTranslationModel());
        downloadTranslationButton = compactButton("下载");
        downloadTranslationButton.setId(R.id.action_download_translation_model);
        downloadTranslationButton.setContentDescription("从魔搭或 Hugging Face 下载英中翻译模型");
        downloadTranslationButton.setOnClickListener(v -> confirmRecommendedDownload(true));
        importTranslationButton = compactButton("导入");
        importTranslationButton.setId(R.id.action_import_translation_model);
        importTranslationButton.setContentDescription("导入翻译模型目录");
        importTranslationButton.setOnClickListener(v -> importModelDirectory(true));
        modelsContent.addView(actionRow(translationProbeButton,
                downloadTranslationButton, importTranslationButton),
                margins(0, dp(8), 0, 0));
        translationRuntimeValue = modelStatusText(R.id.value_translation_runtime);
        modelsContent.addView(translationRuntimeValue, margins(0, dp(8), 0, 0));
        translationDownloadProgress = modelDownloadProgress();
        modelsContent.addView(translationDownloadProgress, modelProgressMargins());

        translationControls = new LinearLayout(this);
        translationControls.setOrientation(LinearLayout.VERTICAL);
        translationControls.addView(fieldLabel("翻译目标语言"), margins(0, dp(12), 0, 0));
        targetLanguageSpinner = createSpinner();
        targetLanguageSpinner.setId(R.id.picker_target_language);
        targetLanguageSpinner.setContentDescription("选择翻译目标语言");
        ArrayAdapter<String> languageAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, TARGET_LANGUAGE_LABELS);
        languageAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        targetLanguageSpinner.setAdapter(languageAdapter);
        targetLanguageSpinner.setSelection(indexOfTargetLanguage(preferences.getString(PREF_TARGET_LANGUAGE, "zh-CN")));
        targetLanguageSpinner.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                preferences.edit().putString(PREF_TARGET_LANGUAGE, TARGET_LANGUAGE_CODES[
                        clamp(position, 0, TARGET_LANGUAGE_CODES.length - 1)]).apply();
                onConfigurationChanged();
            }
        });
        translationControls.addView(targetLanguageSpinner);
        translationDirectionValue = sectionDescription("");
        translationDirectionValue.setVisibility(View.GONE);
        translationControls.addView(translationDirectionValue, margins(0, dp(8), 0, 0));
        content.addView(translationControls);

        content.addView(fieldLabel("音频来源"), margins(0, dp(14), 0, 0));
        audioSourceGroup = new RadioGroup(this);
        audioSourceGroup.setOrientation(RadioGroup.HORIZONTAL);
        audioSourceGroup.setPadding(dp(3), dp(3), dp(3), dp(3));
        audioSourceGroup.setBackground(segmentedContainerBackground());
        RadioButton microphone = new RadioButton(this);
        microphoneRadioId = R.id.audio_microphone;
        microphone.setId(microphoneRadioId);
        microphone.setText("麦克风");
        configureSegmentButton(microphone);
        audioSourceGroup.addView(microphone, new RadioGroup.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        RadioButton internalAudio = new RadioButton(this);
        internalAudioRadioId = R.id.audio_internal;
        internalAudio.setId(internalAudioRadioId);
        internalAudio.setText("内部音频");
        configureSegmentButton(internalAudio);
        audioSourceGroup.addView(internalAudio, new RadioGroup.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String savedAudioSource = preferences.getString(PREF_AUDIO_SOURCE, AUDIO_MICROPHONE);
        audioSourceGroup.check(AUDIO_INTERNAL.equals(savedAudioSource) ? internalAudioRadioId : microphoneRadioId);
        refreshSegmentedGroup(audioSourceGroup);
        audioSourceGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (changingAudioSource) {
                return;
            }
            refreshSegmentedGroup(group);
            preferences.edit().putString(PREF_AUDIO_SOURCE,
                    checkedId == internalAudioRadioId ? AUDIO_INTERNAL : AUDIO_MICROPHONE).apply();
            pendingRecognitionStart = false;
            mediaProjectionResultCode = 0;
            mediaProjectionData = null;
            if (isRecognitionRequested()) {
                stopRecognition();
            } else {
                onConfigurationChanged();
            }
        });
        content.addView(audioSourceGroup);

        audioSourceHint = text("内部音频启动时会请求录屏授权，音频始终在本机处理。",
                13, COLOR_TEXT_SECONDARY);
        audioSourceHint.setLineSpacing(dp(2), 1f);
        content.addView(audioSourceHint, margins(0, dp(6), 0, 0));

        recognitionButton = button("开始实时字幕");
        recognitionButton.setId(R.id.action_start_stop);
        recognitionButton.setContentDescription("开始或停止实时字幕");
        recognitionButton.setOnClickListener(view -> {
            if (isRecognitionRequested()) {
                stopRecognition();
            } else {
                beginRecognitionFromPrimaryAction();
            }
        });
        content.addView(recognitionButton, content.indexOfChild(actions),
                margins(0, dp(18), 0, 0));
        updateRecognitionControlText();

        LinearLayout configurationCard = card();
        configurationValue = text("正在读取本地模型…", 14, Color.rgb(23, 39, 31));
        configurationValue.setLineSpacing(dp(3), 1f);
        configurationCard.addView(configurationValue);
        configurationCard.setVisibility(View.GONE);
        Button configurationButton = secondaryButton("查看当前配置");
        configurationButton.setId(R.id.action_configuration_details);
        configurationButton.setOnClickListener(view -> {
            boolean show = configurationCard.getVisibility() != View.VISIBLE;
            configurationCard.setVisibility(show ? View.VISIBLE : View.GONE);
            configurationButton.setText(show ? "收起当前配置" : "查看当前配置");
        });
        content.addView(configurationButton, margins(0, dp(10), 0, 0));
        content.addView(configurationCard, margins(0, dp(8), 0, 0));

        content = settingsContent;
        content.addView(sectionTitle("悬浮窗"), margins(0, dp(18), 0, dp(8)));
        content.addView(autoShowSwitch);
        content.addView(settingDivider());

        lockedSwitch = new Switch(this);
        lockedSwitch.setText("锁定并允许点击穿透");
        lockedSwitch.setId(R.id.switch_overlay_locked);
        configureSwitch(lockedSwitch);
        lockedSwitch.setChecked(preferences.getBoolean("locked", false));
        lockedSwitch.setOnCheckedChangeListener((button, locked) -> {
            preferences.edit().putBoolean("locked", locked).apply();
            if (uiReady) {
                sendOverlayLockCommand(locked);
            }
        });
        content.addView(lockedSwitch);

        Button resetOverlayBoundsButton = compactButton("重置位置与大小");
        resetOverlayBoundsButton.setId(R.id.action_reset_overlay_bounds);
        resetOverlayBoundsButton.setContentDescription("将悬浮字幕恢复到默认位置和大小");
        resetOverlayBoundsButton.setOnClickListener(view -> resetOverlayBounds());
        content.addView(trailingAction(resetOverlayBoundsButton),
                margins(0, dp(4), 0, 0));

        content.addView(sectionTitle("字幕外观"), margins(0, dp(24), 0, dp(8)));

        content.addView(fieldLabel("显示顺序"), margins(0, dp(14), 0, dp(4)));
        subtitleOrderGroup = new RadioGroup(this);
        subtitleOrderGroup.setOrientation(RadioGroup.HORIZONTAL);
        subtitleOrderGroup.setPadding(dp(3), dp(3), dp(3), dp(3));
        subtitleOrderGroup.setBackground(segmentedContainerBackground());
        RadioButton originalTop = new RadioButton(this);
        originalTopRadioId = R.id.order_original_top;
        originalTop.setId(originalTopRadioId);
        originalTop.setText("原文在上");
        configureSegmentButton(originalTop);
        subtitleOrderGroup.addView(originalTop, new RadioGroup.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        RadioButton translationTop = new RadioButton(this);
        translationTopRadioId = R.id.order_translation_top;
        translationTop.setId(translationTopRadioId);
        translationTop.setText("译文在上");
        configureSegmentButton(translationTop);
        subtitleOrderGroup.addView(translationTop, new RadioGroup.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        subtitleOrderGroup.check(preferences.getBoolean(PREF_TRANSLATION_ON_TOP, false)
                ? translationTopRadioId : originalTopRadioId);
        refreshSegmentedGroup(subtitleOrderGroup);
        subtitleOrderGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (changingSubtitleOrder) {
                return;
            }
            boolean translationOnTop = checkedId == translationTopRadioId;
            refreshSegmentedGroup(group);
            preferences.edit().putBoolean(PREF_TRANSLATION_ON_TOP, translationOnTop).apply();
            refreshStylePreviewOrder(translationOnTop);
            updateConfigurationSummary();
            if (uiReady) {
                sendSubtitleOrderCommand(translationOnTop);
            }
        });
        content.addView(subtitleOrderGroup);

        LinearLayout fontRow = new LinearLayout(this);
        fontRow.setOrientation(LinearLayout.HORIZONTAL);
        fontRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView fontLabel = text("文字大小", 16, COLOR_TEXT);
        fontRow.addView(fontLabel, weightedMargins(1f, 0, dp(8), 0, 0));
        fontSizeValue = text("", 14, COLOR_TEXT_SECONDARY);
        fontSizeValue.setId(R.id.value_subtitle_size);
        fontRow.addView(fontSizeValue);
        content.addView(fontRow, margins(0, dp(14), 0, 0));

        fontSizeSeekBar = new SeekBar(this);
        fontSizeSeekBar.setId(R.id.slider_subtitle_size);
        fontSizeSeekBar.setContentDescription("调整字幕文字大小");
        fontSizeSeekBar.setMinHeight(dp(48));
        fontSizeSeekBar.setMax(MAX_FONT_SIZE_SP - MIN_FONT_SIZE_SP);
        fontSizeSeekBar.setProgress(currentFontSize() - MIN_FONT_SIZE_SP);
        fontSizeSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int size = MIN_FONT_SIZE_SP + progress;
                preferences.edit().putInt("font_size", size).apply();
                refreshStyleLabels();
                if (fromUser && uiReady) {
                    updateOverlayAppearance();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (uiReady) {
                    updateOverlayAppearance();
                }
            }
        });
        content.addView(fontSizeSeekBar);

        textShadowSwitch = new Switch(this);
        textShadowSwitch.setText("文字阴影");
        textShadowSwitch.setId(R.id.switch_text_shadow);
        configureSwitch(textShadowSwitch);
        textShadowSwitch.setChecked(isTextShadowEnabled());
        textShadowSwitch.setOnCheckedChangeListener((button, enabled) -> {
            preferences.edit().putBoolean(PREF_TEXT_SHADOW_ENABLED, enabled).apply();
            applyPreviewTextShadow();
            if (uiReady) {
                updateOverlayAppearance();
            }
        });
        content.addView(textShadowSwitch, margins(0, dp(4), 0, 0));

        LinearLayout colorSection = new LinearLayout(this);
        colorSection.setOrientation(LinearLayout.VERTICAL);

        LinearLayout colorRow = new LinearLayout(this);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView colorLabel = text("字幕颜色", 16, COLOR_TEXT);
        colorRow.addView(colorLabel, weightedMargins(1f, 0, 0, dp(8), 0));
        colorPreview = new View(this);
        LinearLayout.LayoutParams colorPreviewParams = new LinearLayout.LayoutParams(dp(30), dp(30));
        colorPreviewParams.setMargins(0, 0, dp(10), 0);
        colorRow.addView(colorPreview, colorPreviewParams);
        colorValue = text("", 14, COLOR_TEXT_SECONDARY);
        colorValue.setId(R.id.value_subtitle_color);
        LinearLayout.LayoutParams colorValueParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        colorValueParams.setMargins(0, 0, dp(10), 0);
        colorRow.addView(colorValue, colorValueParams);
        colorOptionsButton = compactButton("更改");
        colorOptionsButton.setId(R.id.action_subtitle_color);
        colorOptionsButton.setContentDescription("展开字幕颜色选项");
        colorOptionsButton.setOnClickListener(v -> toggleColorOptions());
        colorRow.addView(colorOptionsButton);
        colorSection.addView(colorRow);

        colorOptions = new LinearLayout(this);
        colorOptions.setOrientation(LinearLayout.VERTICAL);
        colorOptions.setPadding(0, dp(10), 0, 0);
        colorOptions.setVisibility(View.GONE);
        colorOptions.addView(text("鲜艳预设", 14, COLOR_TEXT_SECONDARY));
        colorPresetGrid = new LinearLayout(this);
        colorPresetGrid.setOrientation(LinearLayout.VERTICAL);
        colorOptions.addView(colorPresetGrid, margins(0, dp(6), 0, 0));
        Button paletteButton = secondaryButton("打开调色板");
        paletteButton.setId(R.id.action_open_color_palette);
        paletteButton.setOnClickListener(v -> showColorPaletteDialog());
        colorOptions.addView(paletteButton, margins(0, dp(10), 0, 0));
        colorSection.addView(colorOptions);
        content.addView(colorSection, margins(0, dp(10), 0, 0));

        content.addView(sectionTitle("字幕预览"), margins(0, dp(28), 0, dp(8)));
        stylePreviewStack = new LinearLayout(this);
        stylePreviewStack.setOrientation(LinearLayout.VERTICAL);
        stylePreviewStack.setGravity(Gravity.CENTER);
        stylePreviewStack.setPadding(dp(16), dp(18), dp(16), dp(18));
        stylePreviewStack.setMinimumHeight(dp(132));
        stylePreviewStack.setBackground(previewBackground());
        styleOriginalPreview = text("现在开始说话，识别结果会显示在这里。", currentFontSize(), subtitleColor);
        styleOriginalPreview.setId(R.id.value_preview_original);
        styleOriginalPreview.setGravity(Gravity.CENTER);
        styleOriginalPreview.setMaxLines(2);
        styleTranslationPreview = text("Real-time translation appears here.", 15, Color.rgb(218, 226, 221));
        styleTranslationPreview.setId(R.id.value_preview_translation);
        styleTranslationPreview.setGravity(Gravity.CENTER);
        styleTranslationPreview.setPadding(0, dp(8), 0, 0);
        styleTranslationPreview.setMaxLines(2);
        applyPreviewTextShadow();
        stylePreviewStack.addView(styleOriginalPreview, margins(0, 0, 0, 0));
        stylePreviewStack.addView(styleTranslationPreview, margins(0, 0, 0, 0));
        content.addView(stylePreviewStack);

        subtitleInput = new EditText(this);
        subtitleInput.setId(R.id.input_preview_subtitle);
        subtitleInput.setText(preferences.getString("preview_text", "现在开始说话，识别结果会显示在这里。"));
        subtitleInput.setTextSize(16);
        subtitleInput.setMinLines(2);
        subtitleInput.setGravity(Gravity.TOP | Gravity.START);
        subtitleInput.setBackground(cardBackground());
        subtitleInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        subtitleInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence value, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence value, int start, int before, int count) {
                if (styleOriginalPreview != null) {
                    String preview = value == null ? "" : value.toString().trim();
                    styleOriginalPreview.setText(preview.isEmpty()
                            ? "现在开始说话，识别结果会显示在这里。" : preview);
                }
            }

            @Override
            public void afterTextChanged(Editable value) {
            }
        });
        content.addView(fieldLabel("预览文本"), margins(0, dp(12), 0, dp(4)));
        content.addView(subtitleInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button updateButton = button("应用到悬浮字幕");
        updateButton.setId(R.id.action_update_preview);
        updateButton.setOnClickListener(v -> {
            preferences.edit().putString("preview_text", subtitleInput.getText().toString()).apply();
            refreshStyleLabels();
            updateOverlay();
        });
        content.addView(updateButton, margins(0, dp(12), 0, 0));

        content = modelsContent;
        content.addView(sectionTitle("本地模型库"), margins(0, dp(24), 0, dp(8)));
        modelPathValue = text("", 14, COLOR_TEXT_SECONDARY);
        modelPathValue.setLineSpacing(dp(2), 1f);
        modelPathValue.setVisibility(View.GONE);
        content.addView(modelPathValue);

        modelDiscoveryValue = text("", 14, COLOR_TEXT);
        modelDiscoveryValue.setLineSpacing(dp(3), 1f);
        modelDiscoveryValue.setVisibility(View.GONE);
        content.addView(modelDiscoveryValue, margins(0, dp(10), 0, 0));

        Button modelDetailsButton = secondaryButton("显示存储详情");
        modelDetailsButton.setId(R.id.action_model_details);
        modelDetailsButton.setOnClickListener(view -> {
            boolean show = modelPathValue.getVisibility() != View.VISIBLE;
            modelPathValue.setVisibility(show ? View.VISIBLE : View.GONE);
            modelDiscoveryValue.setVisibility(show ? View.VISIBLE : View.GONE);
            modelDetailsButton.setText(show ? "收起存储详情" : "显示存储详情");
        });
        Button refreshModelsButton = secondaryButton("刷新本地模型");
        refreshModelsButton.setId(R.id.action_refresh_models);
        refreshModelsButton.setOnClickListener(v -> refreshModels());
        content.addView(actionRow(modelDetailsButton, refreshModelsButton),
                margins(0, dp(10), 0, 0));

        settingsContent.addView(sectionTitle("权限"), margins(0, dp(24), 0, dp(8)));
        settingsOverlayPermissionButton = permissionStatusButton("悬浮窗 · 正在检查");
        settingsOverlayPermissionButton.setId(R.id.action_manage_overlay_permission);
        settingsOverlayPermissionButton.setContentDescription("管理悬浮窗权限");
        settingsOverlayPermissionButton.setOnClickListener(v -> openOverlayPermissionSettings());
        settingsContent.addView(settingsOverlayPermissionButton, margins(0, dp(4), 0, 0));
        recordingPermissionButton = permissionStatusButton("麦克风 · 正在检查");
        recordingPermissionButton.setId(R.id.action_recording_permission);
        recordingPermissionButton.setOnClickListener(v -> manageMicrophonePermission());
        settingsContent.addView(recordingPermissionButton, margins(0, dp(8), 0, 0));
        notificationPermissionButton = permissionStatusButton("通知 · 正在检查");
        notificationPermissionButton.setId(R.id.action_notification_permission);
        notificationPermissionButton.setOnClickListener(v -> requestNotificationPermission());
        settingsContent.addView(notificationPermissionButton, margins(0, dp(8), 0, 0));
        TextView permissionNote = text(
                "录音权限只在识别时使用；通知用于在字幕固定并点击穿透后提供解锁和停止入口。",
                13, COLOR_TEXT_SECONDARY);
        permissionNote.setLineSpacing(dp(2), 1f);
        settingsContent.addView(permissionNote, margins(0, dp(8), 0, 0));

        TextView note = text("识别模型存放在 models/asr，翻译模型存放在 models/translation；每个模型使用独立目录和 manifest.json。",
                13, COLOR_TEXT_SECONDARY);
        note.setLineSpacing(dp(3), 1f);
        content.addView(note, margins(0, dp(24), 0, 0));

        refreshStyleLabels();
        refreshPermissionState();
        renderModelActionControls(ModelOperationCoordinator.snapshot());
        View bottomNavigation = createBottomNavigation();
        root.addView(bottomNavigation, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(NAVIGATION_HEIGHT_DP)));
        applyWindowInsets(root, pageHost, bottomNavigation);
        selectMainPage(selectedMainPage);
        return root;
    }

    private void configureEdgeToEdgeWindow() {
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            return;
        }
        View decorView = getWindow().getDecorView();
        decorView.setSystemUiVisibility(decorView.getSystemUiVisibility()
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void applyWindowInsets(LinearLayout root, FrameLayout pageHost,
                                   View bottomNavigation) {
        int rootTopPadding = root.getPaddingTop();
        int pageLeftPadding = pageHost.getPaddingLeft();
        int pageRightPadding = pageHost.getPaddingRight();
        int navigationLeftPadding = bottomNavigation.getPaddingLeft();
        int navigationTopPadding = bottomNavigation.getPaddingTop();
        int navigationRightPadding = bottomNavigation.getPaddingRight();
        int navigationBottomPadding = bottomNavigation.getPaddingBottom();
        int navigationHeight = dp(NAVIGATION_HEIGHT_DP);

        root.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            int leftInset;
            int topInset;
            int rightInset;
            int bottomInset;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets safeInsets = windowInsets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets imeInsets = windowInsets.getInsets(WindowInsets.Type.ime());
                leftInset = safeInsets.left;
                topInset = safeInsets.top;
                rightInset = safeInsets.right;
                bottomInset = Math.max(safeInsets.bottom, imeInsets.bottom);
            } else {
                leftInset = windowInsets.getSystemWindowInsetLeft();
                topInset = windowInsets.getSystemWindowInsetTop();
                rightInset = windowInsets.getSystemWindowInsetRight();
                bottomInset = windowInsets.getSystemWindowInsetBottom();
                if (windowInsets.getDisplayCutout() != null) {
                    leftInset = Math.max(leftInset,
                            windowInsets.getDisplayCutout().getSafeInsetLeft());
                    topInset = Math.max(topInset,
                            windowInsets.getDisplayCutout().getSafeInsetTop());
                    rightInset = Math.max(rightInset,
                            windowInsets.getDisplayCutout().getSafeInsetRight());
                    bottomInset = Math.max(bottomInset,
                            windowInsets.getDisplayCutout().getSafeInsetBottom());
                }
            }

            root.setPadding(0, rootTopPadding + topInset, 0, 0);
            pageHost.setPadding(pageLeftPadding + leftInset, 0,
                    pageRightPadding + rightInset, 0);
            bottomNavigation.setPadding(
                    navigationLeftPadding + leftInset,
                    navigationTopPadding,
                    navigationRightPadding + rightInset,
                    navigationBottomPadding + bottomInset);
            ViewGroup.LayoutParams layoutParams = bottomNavigation.getLayoutParams();
            if (layoutParams.height != navigationHeight + bottomInset) {
                layoutParams.height = navigationHeight + bottomInset;
                bottomNavigation.setLayoutParams(layoutParams);
            }
            return windowInsets;
        });
        root.post(root::requestApplyInsets);
    }

    private Spinner createSpinner() {
        Spinner spinner = new Spinner(this);
        spinner.setPadding(dp(12), dp(4), dp(40), dp(4));
        spinner.setMinimumHeight(dp(52));
        Drawable pickerBackground = getResources().getDrawable(
                R.drawable.bg_picker, getTheme());
        spinner.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Color.argb(30, 0, 0, 0)),
                pickerBackground,
                roundedBackground(Color.WHITE, 8, 0, Color.TRANSPARENT)));
        return spinner;
    }

    private ScrollView pageScroll(int id) {
        ScrollView page = new ScrollView(this);
        page.setId(id);
        page.setFillViewport(true);
        page.setClipToPadding(false);
        page.setBackgroundColor(COLOR_BACKGROUND);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(16), dp(20), dp(32));
        int availableWidth = getResources().getDisplayMetrics().widthPixels;
        int contentWidth = availableWidth > dp(MAX_PAGE_WIDTH_DP)
                ? dp(MAX_PAGE_WIDTH_DP) : ViewGroup.LayoutParams.MATCH_PARENT;
        ScrollView.LayoutParams contentParams = new ScrollView.LayoutParams(
                contentWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        contentParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        page.addView(content, contentParams);
        return page;
    }

    private void addPageHeader(LinearLayout content, String titleValue, String subtitleValue) {
        TextView title = text(titleValue, 28, COLOR_TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        content.addView(title);
        TextView subtitle = text(subtitleValue, 14, COLOR_TEXT_SECONDARY);
        subtitle.setPadding(0, dp(4), 0, 0);
        subtitle.setLineSpacing(dp(2), 1f);
        content.addView(subtitle);
    }

    private View createBottomNavigation() {
        FrameLayout navigation = new FrameLayout(this);
        navigation.setPadding(dp(8), dp(4), dp(8), dp(4));
        navigation.setBackgroundColor(COLOR_SURFACE);
        navigation.setElevation(dp(6));
        LinearLayout items = new LinearLayout(this);
        items.setOrientation(LinearLayout.HORIZONTAL);
        items.setGravity(Gravity.CENTER_VERTICAL);
        TextView captions = navigationItem("字幕", R.drawable.ic_nav_subtitles,
                R.id.nav_captions, "打开实时字幕页");
        TextView models = navigationItem("模型", R.drawable.ic_nav_models,
                R.id.nav_models, "打开模型页");
        TextView settings = navigationItem("设置", R.drawable.ic_nav_settings,
                R.id.nav_settings, "打开设置页");
        navigationItems = new TextView[]{captions, models, settings};
        captions.setOnClickListener(view -> selectMainPage(0));
        models.setOnClickListener(view -> selectMainPage(1));
        settings.setOnClickListener(view -> selectMainPage(2));
        items.addView(captions, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        items.addView(models, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        items.addView(settings, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        int availableWidth = getResources().getDisplayMetrics().widthPixels;
        int itemWidth = availableWidth > dp(MAX_PAGE_WIDTH_DP)
                ? dp(MAX_PAGE_WIDTH_DP) : ViewGroup.LayoutParams.MATCH_PARENT;
        FrameLayout.LayoutParams itemParams = new FrameLayout.LayoutParams(
                itemWidth, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        navigation.addView(items, itemParams);
        return navigation;
    }

    private TextView navigationItem(String label, int icon, int id, String description) {
        TextView item = text(label, 12, COLOR_TEXT_SECONDARY);
        item.setId(id);
        item.setContentDescription(description);
        item.setGravity(Gravity.CENTER);
        item.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        item.setCompoundDrawablePadding(dp(2));
        item.setClickable(true);
        item.setFocusable(true);
        item.setPadding(dp(5), dp(3), dp(5), dp(3));
        return item;
    }

    private void selectMainPage(int index) {
        if (mainPages == null || navigationItems == null) {
            return;
        }
        int selected = clamp(index, 0, mainPages.length - 1);
        selectedMainPage = selected;
        for (int pageIndex = 0; pageIndex < mainPages.length; pageIndex++) {
            boolean active = pageIndex == selected;
            mainPages[pageIndex].setVisibility(active ? View.VISIBLE : View.GONE);
            TextView item = navigationItems[pageIndex];
            item.setSelected(active);
            item.setTextColor(active ? COLOR_ACCENT : COLOR_TEXT_SECONDARY);
            item.setCompoundDrawableTintList(ColorStateList.valueOf(
                    active ? COLOR_ACCENT : COLOR_TEXT_SECONDARY));
            item.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            item.setBackground(navigationItemBackground(active));
        }
        if (selected == 1 && uiReady) {
            refreshModels();
        }
    }

    private void configureSegmentButton(RadioButton button) {
        button.setButtonDrawable(null);
        button.setGravity(Gravity.CENTER);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        button.setTextColor(COLOR_TEXT_SECONDARY);
        button.setAllCaps(false);
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
    }

    private void configureSwitch(Switch control) {
        control.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        control.setTextColor(COLOR_TEXT);
        control.setGravity(Gravity.CENTER_VERTICAL);
        control.setMinHeight(dp(52));
        control.setMinimumHeight(dp(52));
        control.setPadding(0, 0, 0, 0);
    }

    private void refreshSegmentedGroup(RadioGroup group) {
        if (group == null) {
            return;
        }
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (!(child instanceof RadioButton)) {
                continue;
            }
            RadioButton button = (RadioButton) child;
            boolean checked = button.isChecked();
            button.setTextColor(checked ? COLOR_ACCENT : COLOR_TEXT_SECONDARY);
            button.setTypeface(Typeface.DEFAULT, checked ? Typeface.BOLD : Typeface.NORMAL);
            button.setBackground(segmentBackground(checked));
        }
    }

    private GradientDrawable segmentedContainerBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.rgb(232, 232, 237));
        background.setCornerRadius(dp(8));
        return background;
    }

    private Drawable segmentBackground(boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(selected ? COLOR_SURFACE : Color.TRANSPARENT);
        background.setCornerRadius(dp(6));
        if (selected) {
            background.setStroke(dp(1), COLOR_BORDER);
        }
        return rippleBackground(background, 6, Color.argb(32, 0, 0, 0));
    }

    private Drawable navigationItemBackground(boolean selected) {
        GradientDrawable background = roundedBackground(
                Color.TRANSPARENT, 6, 0, Color.TRANSPARENT);
        return rippleBackground(background, 6, Color.argb(32, 0, 0, 0));
    }

    private GradientDrawable previewBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.rgb(34, 39, 37));
        background.setCornerRadius(dp(8));
        return background;
    }

    private TextView fieldLabel(String value) {
        TextView label = text(value, 14, COLOR_TEXT_SECONDARY);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setPadding(0, dp(4), 0, dp(2));
        return label;
    }

    private void requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "悬浮窗权限已授予", Toast.LENGTH_SHORT).show();
            return;
        }
        openOverlayPermissionSettings();
    }

    private void openOverlayPermissionSettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private void beginRecognitionFromPrimaryAction() {
        ModelRepository.ModelInfo model = selectedModel(asrModels, asrModelSpinner);
        if (model == null) {
            Toast.makeText(this, "请先在模型页选择可用的识别模型", Toast.LENGTH_LONG).show();
            selectMainPage(1);
            return;
        }
        String translationError = translationConfigurationError();
        if (translationError != null) {
            Toast.makeText(this, translationError, Toast.LENGTH_LONG).show();
            if (selectedModel(translationModels, translationModelSpinner) == null) {
                selectMainPage(1);
            }
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            pendingOverlayPermissionStart = true;
            requestOverlayPermission();
            return;
        }
        requestRecognitionStart();
    }

    private boolean isRecognitionRequested() {
        return preferences.getBoolean(PREF_RECOGNITION_ENABLED, false);
    }

    private void requestRecognitionStart() {
        if (!hasMicrophonePermission()) {
            pendingRecognitionStart = true;
            requestMicrophonePermission();
            return;
        }
        if (AUDIO_INTERNAL.equals(selectedAudioSource())) {
            pendingRecognitionStart = true;
            requestMediaProjectionPermission();
            return;
        }
        activateRecognitionAfterPermission();
    }

    private void stopRecognition() {
        pendingRecognitionStart = false;
        mediaProjectionResultCode = 0;
        mediaProjectionData = null;
        preferences.edit()
                .putBoolean(PREF_RECOGNITION_ENABLED, false)
                .putString(PREF_RECOGNITION_RUNTIME_STATE, RUNTIME_STOPPED)
                .putString(PREF_RECOGNITION_RUNTIME_MESSAGE, "")
                .apply();
        onConfigurationChanged();
    }

    private void requestMicrophonePermission() {
        if (!hasMicrophonePermission()) {
            boolean requestedBefore = preferences.getBoolean(
                    PREF_MICROPHONE_PERMISSION_REQUESTED, false);
            if (requestedBefore && !shouldShowRequestPermissionRationale(
                    Manifest.permission.RECORD_AUDIO)) {
                openApplicationPermissionSettings();
                return;
            }
            preferences.edit().putBoolean(PREF_MICROPHONE_PERMISSION_REQUESTED, true).apply();
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE_REQUEST);
        } else {
            Toast.makeText(this, "麦克风权限已授予", Toast.LENGTH_SHORT).show();
        }
    }

    private void manageMicrophonePermission() {
        if (hasMicrophonePermission()) {
            openApplicationPermissionSettings();
            return;
        }
        requestMicrophonePermission();
    }

    private void openApplicationPermissionSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private void requestNotificationPermissionForOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            preferences.edit().putBoolean(PREF_NOTIFICATION_PERMISSION_REQUESTED, true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_REQUEST);
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            boolean requestedBefore = preferences.getBoolean(
                    PREF_NOTIFICATION_PERMISSION_REQUESTED, false);
            if (requestedBefore && !shouldShowRequestPermissionRationale(
                    Manifest.permission.POST_NOTIFICATIONS)) {
                openNotificationSettings();
                return;
            }
            preferences.edit().putBoolean(PREF_NOTIFICATION_PERMISSION_REQUESTED, true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_REQUEST);
            return;
        }
        openNotificationSettings();
    }

    private void openNotificationSettings() {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        startActivity(intent);
    }

    private void requestMediaProjectionPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            pendingRecognitionStart = false;
            Toast.makeText(this, "内部音频需要 Android 10 或更高版本", Toast.LENGTH_LONG).show();
            return;
        }
        MediaProjectionManager manager = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(manager.createScreenCaptureIntent(), MEDIA_PROJECTION_REQUEST);
    }

    private void activateRecognitionAfterPermission() {
        pendingRecognitionStart = false;
        requestNotificationPermissionForOverlay();
        preferences.edit()
                .putBoolean(PREF_RECOGNITION_ENABLED, true)
                .putString(PREF_RECOGNITION_RUNTIME_STATE, RUNTIME_STARTING)
                .putString(PREF_RECOGNITION_RUNTIME_MESSAGE, "正在启动本地识别")
                .apply();
        onConfigurationChanged();
    }

    private void updateRecognitionControlText() {
        boolean internalAudio = AUDIO_INTERNAL.equals(selectedAudioSource());
        boolean enabled = preferences.getBoolean(PREF_RECOGNITION_ENABLED, false);
        if (recognitionButton != null) {
            recognitionButton.setText(enabled ? "停止实时字幕" : "开始实时字幕");
            recognitionButton.setContentDescription(enabled
                    ? "停止实时字幕" : (internalAudio
                    ? "开始内部音频实时字幕" : "开始麦克风实时字幕"));
            recognitionButton.setBackground(filledButtonBackground(
                    enabled ? COLOR_LIVE : COLOR_ACCENT));
        }
    }

    private void synchronizeStoppedCaptureState() {
        if (preferences.getBoolean(PREF_RECOGNITION_ENABLED, false)) {
            return;
        }
        pendingRecognitionStart = false;
        mediaProjectionResultCode = 0;
        mediaProjectionData = null;
        updateConfigurationSummary();
    }

    private void synchronizeTranslationOrderState() {
        boolean translationOnTop = preferences.getBoolean(PREF_TRANSLATION_ON_TOP, false);
        if (subtitleOrderGroup != null) {
            changingSubtitleOrder = true;
            subtitleOrderGroup.check(translationOnTop
                    ? translationTopRadioId : originalTopRadioId);
            changingSubtitleOrder = false;
            refreshSegmentedGroup(subtitleOrderGroup);
        }
        refreshStylePreviewOrder(translationOnTop);
        updateConfigurationSummary();
    }

    private void synchronizeLockState() {
        if (lockedSwitch == null) {
            return;
        }
        boolean locked = preferences.getBoolean("locked", false);
        if (lockedSwitch.isChecked() != locked) {
            lockedSwitch.setChecked(locked);
        }
    }

    private void synchronizeFontSizeState() {
        if (fontSizeSeekBar != null) {
            int progress = currentFontSize() - MIN_FONT_SIZE_SP;
            if (fontSizeSeekBar.getProgress() != progress) {
                fontSizeSeekBar.setProgress(progress);
            }
        }
        refreshStyleLabels();
    }

    private void synchronizeTextShadowState() {
        boolean enabled = isTextShadowEnabled();
        if (textShadowSwitch != null && textShadowSwitch.isChecked() != enabled) {
            textShadowSwitch.setChecked(enabled);
        }
        applyPreviewTextShadow();
    }

    private void refreshStylePreviewOrder(boolean translationOnTop) {
        if (stylePreviewStack == null || styleOriginalPreview == null
                || styleTranslationPreview == null) {
            return;
        }
        stylePreviewStack.removeView(styleOriginalPreview);
        stylePreviewStack.removeView(styleTranslationPreview);
        if (translationOnTop) {
            stylePreviewStack.addView(styleTranslationPreview, margins(0, 0, 0, 0));
            stylePreviewStack.addView(styleOriginalPreview, margins(0, 0, 0, 0));
        } else {
            stylePreviewStack.addView(styleOriginalPreview, margins(0, 0, 0, 0));
            stylePreviewStack.addView(styleTranslationPreview, margins(0, 0, 0, 0));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFICATION_REQUEST) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            refreshPermissionState();
            if (!granted) {
                Toast.makeText(this,
                        "通知未开启；字幕固定后仍可回到 App 解锁或停止",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode != MICROPHONE_REQUEST) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted && pendingRecognitionStart) {
            if (AUDIO_INTERNAL.equals(selectedAudioSource())) {
                requestMediaProjectionPermission();
            } else {
                activateRecognitionAfterPermission();
            }
        } else if (!granted) {
            pendingRecognitionStart = false;
            Toast.makeText(this, "未授予麦克风权限，实时识别未启动", Toast.LENGTH_LONG).show();
        }
        refreshPermissionState();
    }

    private boolean hasMicrophonePermission() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授权悬浮窗", Toast.LENGTH_SHORT).show();
            requestOverlayPermission();
            return;
        }
        requestNotificationPermissionForOverlay();
        preferences.edit().putString("preview_text", subtitleInput.getText().toString()).apply();
        sendOverlayCommand(SubtitleOverlayService.ACTION_SHOW);
        refreshPermissionState();
        if (appForeground) {
            Toast.makeText(this, "悬浮字幕已准备，离开 App 后显示", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateOverlay() {
        if (subtitleInput == null || !Settings.canDrawOverlays(this)) {
            return;
        }
        boolean recognitionRequested = preferences.getBoolean(PREF_RECOGNITION_ENABLED, false);
        if (!recognitionRequested && !Boolean.TRUE.equals(captionProcessRunningState())) {
            return;
        }
        sendOverlayCommand(SubtitleOverlayService.ACTION_UPDATE);
    }

    private void updateOverlayAppearance() {
        if (!Boolean.TRUE.equals(captionProcessRunningState())) {
            return;
        }
        Intent intent = new Intent(this, SubtitleOverlayService.class);
        intent.setAction(SubtitleOverlayService.ACTION_UPDATE_APPEARANCE);
        intent.putExtra(SubtitleOverlayService.EXTRA_FONT_SIZE, currentFontSize());
        intent.putExtra(SubtitleOverlayService.EXTRA_COLOR, subtitleColor);
        intent.putExtra(SubtitleOverlayService.EXTRA_TEXT_SHADOW_ENABLED,
                isTextShadowEnabled());
        startService(intent);
    }

    private void sendOverlayLockCommand(boolean locked) {
        if (!Boolean.TRUE.equals(captionProcessRunningState())) {
            return;
        }
        Intent intent = new Intent(this, SubtitleOverlayService.class);
        intent.setAction(SubtitleOverlayService.ACTION_SET_OVERLAY_LOCK);
        intent.putExtra(SubtitleOverlayService.EXTRA_LOCKED, locked);
        startService(intent);
    }

    private void resetOverlayBounds() {
        preferences.edit()
                .remove("overlay_x")
                .remove("overlay_y")
                .remove("overlay_width")
                .remove("overlay_height")
                .apply();
        if (Boolean.TRUE.equals(captionProcessRunningState())) {
            Intent intent = new Intent(this, SubtitleOverlayService.class);
            intent.setAction(SubtitleOverlayService.ACTION_RESET_OVERLAY_BOUNDS);
            startService(intent);
        }
        Toast.makeText(this, "悬浮字幕已恢复默认位置和大小", Toast.LENGTH_SHORT).show();
    }

    private void setOverlayAppForeground(boolean foreground) {
        // Persist before checking the process so a concurrently starting service sees fresh state.
        preferences.edit().putBoolean("app_foreground", foreground).commit();
        if (!Boolean.TRUE.equals(captionProcessRunningState())) {
            return;
        }
        Intent intent = new Intent(this, SubtitleOverlayService.class);
        intent.setAction(SubtitleOverlayService.ACTION_SET_APP_FOREGROUND);
        intent.putExtra(SubtitleOverlayService.EXTRA_APP_FOREGROUND, foreground);
        startService(intent);
    }

    private void hideOverlay() {
        Intent intent = new Intent(this, SubtitleOverlayService.class);
        intent.setAction(SubtitleOverlayService.ACTION_HIDE);
        startService(intent);
    }

    private void sendSubtitleOrderCommand(boolean translationOnTop) {
        if (!Boolean.TRUE.equals(captionProcessRunningState())) {
            return;
        }
        Intent intent = new Intent(this, SubtitleOverlayService.class);
        intent.setAction(SubtitleOverlayService.ACTION_UPDATE_SUBTITLE_ORDER);
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_ON_TOP, translationOnTop);
        startService(intent);
    }

    private Boolean captionProcessRunningState() {
        ActivityManager manager = getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
        if (processes == null) {
            return null;
        }
        String captionProcess = getPackageName() + ":caption";
        for (ActivityManager.RunningAppProcessInfo process : processes) {
            if (captionProcess.equals(process.processName)) {
                return true;
            }
        }
        return false;
    }

    private void sendOverlayCommand(String action) {
        if (subtitleInput == null) {
            return;
        }
        ModelRepository.ModelInfo asr = selectedModel(asrModels, asrModelSpinner);
        ModelRepository.ModelInfo translation = selectedModel(translationModels, translationModelSpinner);
        Intent intent = new Intent(this, SubtitleOverlayService.class);
        intent.setAction(action);
        intent.putExtra(SubtitleOverlayService.EXTRA_TEXT, subtitleInput.getText().toString());
        intent.putExtra(SubtitleOverlayService.EXTRA_FONT_SIZE, currentFontSize());
        intent.putExtra(SubtitleOverlayService.EXTRA_COLOR, subtitleColor);
        intent.putExtra(SubtitleOverlayService.EXTRA_TEXT_SHADOW_ENABLED,
                isTextShadowEnabled());
        intent.putExtra(SubtitleOverlayService.EXTRA_LOCKED, lockedSwitch != null && lockedSwitch.isChecked());
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_ENABLED,
                translationSwitch != null && translationSwitch.isChecked());
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_ON_TOP,
                preferences.getBoolean(PREF_TRANSLATION_ON_TOP, false));
        intent.putExtra(SubtitleOverlayService.EXTRA_ASR_MODEL, asr == null ? "" : asr.name);
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_MODEL,
                translation == null ? "" : translation.name);
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_MODEL_PATH,
                translation == null || translation.entryFile == null
                        ? "" : translation.entryFile.getAbsolutePath());
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_MODEL_DIRECTORY,
                translation == null ? "" : translation.directory.getAbsolutePath());
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_ENGINE,
                translation == null ? "" : translation.engine);
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_FORMAT,
                translation == null ? "" : translation.format);
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_SOURCE_LANGUAGE,
                translation == null ? "" : translation.sourceLanguage);
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_TARGET_LANGUAGE,
                translation == null ? "" : translation.targetLanguage);
        intent.putExtra(SubtitleOverlayService.EXTRA_INPUT_LANGUAGE, selectedInputLanguage());
        intent.putExtra(SubtitleOverlayService.EXTRA_TARGET_LANGUAGE, selectedTargetLanguage());
        intent.putExtra(SubtitleOverlayService.EXTRA_AUDIO_SOURCE, selectedAudioSource());
        intent.putExtra(SubtitleOverlayService.EXTRA_RECOGNITION_ENABLED,
                isRecognitionRequested());
        intent.putExtra(SubtitleOverlayService.EXTRA_APP_FOREGROUND, appForeground);
        intent.putExtra(SubtitleOverlayService.EXTRA_ASR_MODEL_PATH,
                asr == null || asr.entryFile == null ? "" : asr.entryFile.getAbsolutePath());
        intent.putExtra(SubtitleOverlayService.EXTRA_ASR_MODEL_DIRECTORY,
                asr == null ? "" : asr.directory.getAbsolutePath());
        intent.putExtra(SubtitleOverlayService.EXTRA_ASR_ENGINE,
                asr == null ? "" : asr.engine);
        intent.putExtra(SubtitleOverlayService.EXTRA_ASR_FORMAT,
                asr == null ? "" : asr.format);
        intent.putExtra(SubtitleOverlayService.EXTRA_ASR_CPU_MASK,
                CpuCoreSelection.load(preferences, CpuCoreSelection.ROLE_ASR, asr));
        intent.putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_CPU_MASK,
                CpuCoreSelection.load(preferences, CpuCoreSelection.ROLE_TRANSLATION,
                        translation));
        if (mediaProjectionResultCode == RESULT_OK && mediaProjectionData != null) {
            intent.putExtra(SubtitleOverlayService.EXTRA_MEDIA_PROJECTION_RESULT_CODE,
                    mediaProjectionResultCode);
            intent.putExtra(SubtitleOverlayService.EXTRA_MEDIA_PROJECTION_DATA,
                    new Intent(mediaProjectionData));
        }
        startForegroundService(intent);
    }

    private void importModelFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, IMPORT_MODEL_FILE_REQUEST);
    }

    private void confirmRecommendedDownload(boolean translation) {
        if (translation) {
            showTranslationDownloadOptions();
            return;
        }
        confirmRecommendedDownload(false, false);
    }

    private void showTranslationDownloadOptions() {
        if (ModelOperationCoordinator.isBusy()) {
            Toast.makeText(this, "请等待当前模型操作完成", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] choices = {
                "HY-MT1.5 Q4_K_M · 多语言直译中文 · 1.06 GB（推荐）",
                "OPUS-MT · 英语到中文 · 117 MB"
        };
        new AlertDialog.Builder(this)
                .setTitle("选择翻译模型")
                .setItems(choices, (dialog, which) ->
                        confirmRecommendedDownload(true, which == 0))
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmRecommendedDownload(boolean translation, boolean hyMtQ4) {
        if (ModelOperationCoordinator.isBusy()) {
            Toast.makeText(this, "请等待当前模型操作完成", Toast.LENGTH_SHORT).show();
            return;
        }
        String name;
        if (!translation) {
            name = "SenseVoice Small INT8（约 242 MB）";
        } else if (hyMtQ4) {
            name = "HY-MT1.5 Q4_K_M 多语言直译中文（约 1.06 GB）";
        } else {
            name = "OPUS-MT 英语到中文 INT8（约 117 MB）";
        }
        new AlertDialog.Builder(this)
                .setTitle("下载本地模型")
                .setMessage(name + "\n\n文件会写入独立的" + (translation ? "翻译" : "识别")
                        + "模型目录。支持断点续传；优先使用魔搭，配置了系统代理时可回退到 Hugging Face。")
                .setNegativeButton("取消", null)
                .setPositiveButton("开始下载", (dialog, which) ->
                        downloadRecommendedModel(translation, hyMtQ4))
                .show();
    }

    private void downloadRecommendedModel(boolean translation, boolean hyMtQ4) {
        ModelOperationCoordinator.Operation operation = translation
                ? ModelOperationCoordinator.Operation.DOWNLOAD_TRANSLATION
                : ModelOperationCoordinator.Operation.DOWNLOAD_ASR;
        final String[] files = hyMtQ4 ? HY_MT_Q4_FILES
                : translation ? OPUS_EN_ZH_FILES : SENSEVOICE_FILES;
        final String[] hashes = hyMtQ4 ? HY_MT_Q4_SHA256
                : translation ? OPUS_EN_ZH_SHA256 : SENSEVOICE_SHA256;
        final String repository = hyMtQ4 ? "tencent/HY-MT1.5-1.8B-GGUF"
                : translation ? "Xenova/opus-mt-en-zh" : "iic/SenseVoiceSmall-onnx";
        final String directoryName = hyMtQ4 ? "HY-MT1.5-1.8B-Q4_K_M"
                : translation ? "OPUS-MT-en-zh" : "SenseVoice-small";
        final File destination = new File(translation
                ? translationModelDirectory() : asrModelDirectory(), directoryName);
        ModelOperationCoordinator.Handle handle = ModelOperationCoordinator.tryBegin(
                operation, "准备下载 " + directoryName + "…", COLOR_ACCENT, true);
        if (handle == null) {
            Toast.makeText(this, "请等待当前模型操作完成", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            boolean successful = false;
            String finalStatus = "模型下载已中断，再次点击下载可继续。";
            int finalColor = COLOR_WARNING;
            try {
                for (int index = 0; index < files.length; index++) {
                    final int fileIndex = index;
                    File target = new File(destination, files[index]);
                    if (target.isFile() && target.length() > 0) {
                        continue;
                    }
                    String modelScopeUrl = String.format(java.util.Locale.ROOT,
                            MODELSCOPE_RESOLVE, repository, files[index]);
                    String huggingFaceUrl = translation
                            ? String.format(java.util.Locale.ROOT, HUGGING_FACE_RESOLVE,
                            repository, files[index]) : "";
                    ModelDownloader.download(target, modelScopeUrl, huggingFaceUrl, hashes[index],
                            (downloaded, total) -> {
                                String progress = total > 0
                                        ? Math.round(downloaded * 100f / total) + "%"
                                        : humanBytes(downloaded);
                                ModelOperationCoordinator.publishProgress(handle,
                                        "正在下载 " + directoryName
                                                + "\n" + (fileIndex + 1) + "/" + files.length
                                                + " · " + files[fileIndex] + " · " + progress,
                                        COLOR_BLUE, downloaded, total);
                            });
                }
                writeRecommendedManifest(destination, translation, hyMtQ4, files);
                successful = true;
                finalStatus = directoryName + " 下载完成，已加入本地模型。";
                finalColor = COLOR_SUCCESS;
            } catch (Exception error) {
                finalStatus = "模型下载暂停：" + conciseError(error)
                        + "\n再次点击下载可从 .part 文件继续。";
            } finally {
                ModelOperationCoordinator.complete(
                        handle, successful, finalStatus, finalColor);
            }
        }, hyMtQ4 ? "hy-mt-download"
                : translation ? "opus-download" : "sensevoice-download").start();
    }

    private static void writeRecommendedManifest(File directory, boolean translation,
                                                  boolean hyMtQ4,
                                                  String[] files) throws Exception {
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IllegalStateException("无法创建模型目录");
        }
        JSONObject manifest = new JSONObject();
        manifest.put("id", hyMtQ4 ? "HY-MT1.5-1.8B-Q4_K_M"
                : translation ? "OPUS-MT-en-zh" : "SenseVoice-small");
        manifest.put("name", hyMtQ4 ? "HY-MT1.5 1.8B Q4_K_M Direct Multilingual to Chinese"
                : translation ? "OPUS-MT English to Chinese (INT8)" : "SenseVoice Small");
        manifest.put("role", translation ? "translation" : "asr");
        manifest.put("size", hyMtQ4 ? "1.06 GiB" : translation ? "117 MB" : "242 MB");
        manifest.put("version", hyMtQ4 ? "official-q4-k-m" : "1.0.0");
        manifest.put("engine", hyMtQ4 ? "llama.cpp"
                : translation ? "onnxruntime-marian" : "onnxruntime");
        manifest.put("format", hyMtQ4 ? "gguf" : "onnx");
        manifest.put("entry", hyMtQ4 ? HY_MT_Q4_FILES[0] : translation
                ? "onnx/encoder_model_quantized.onnx" : "model_quant.onnx");
        manifest.put("source", hyMtQ4 ? "tencent/HY-MT1.5-1.8B-GGUF"
                : translation ? "Xenova/opus-mt-en-zh" : "iic/SenseVoiceSmall-onnx");
        manifest.put("sourceLanguage", hyMtQ4 ? "auto" : translation ? "en" : "auto");
        manifest.put("targetLanguage", translation ? "zh-CN" : "");
        if (hyMtQ4) {
            manifest.put("languages", new JSONArray(Arrays.asList(
                    "en", "ja", "ko", "fr", "de", "es", "pt", "ru", "ar", "th",
                    "it", "vi", "ms", "id", "tl", "hi", "pl", "cs", "nl", "km",
                    "my", "fa", "gu", "ur", "te", "mr", "he", "bn", "ta", "uk",
                    "bo", "kk", "mn", "ug", "yue")));
        }
        manifest.put("files", new JSONArray(Arrays.asList(files)));
        File manifestFile = new File(directory, "manifest.json");
        try (FileOutputStream output = new FileOutputStream(manifestFile)) {
            output.write(manifest.toString(2).getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
    }

    private void importModelDirectory(boolean translation) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, translation
                ? IMPORT_TRANSLATION_DIRECTORY_REQUEST : IMPORT_MODEL_DIRECTORY_REQUEST);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == MEDIA_PROJECTION_REQUEST) {
            if (resultCode == RESULT_OK && data != null) {
                mediaProjectionResultCode = resultCode;
                mediaProjectionData = new Intent(data);
                activateRecognitionAfterPermission();
            } else {
                stopRecognition();
                Toast.makeText(this, "未授予内部音频采集权限，实时识别未启动",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        if (requestCode == IMPORT_MODEL_FILE_REQUEST) {
            importModelFileAsync(data.getData());
        } else if (requestCode == IMPORT_MODEL_DIRECTORY_REQUEST) {
            importTreeAsync(data.getData(), data.getFlags(), false);
        } else if (requestCode == IMPORT_TRANSLATION_DIRECTORY_REQUEST) {
            importTreeAsync(data.getData(), data.getFlags(), true);
        }
    }

    private void importModelFileAsync(Uri source) {
        boolean translation = looksLikeTranslationModel(source);
        ModelOperationCoordinator.Operation operation = translation
                ? ModelOperationCoordinator.Operation.IMPORT_TRANSLATION
                : ModelOperationCoordinator.Operation.IMPORT_ASR;
        String initialStatus = "正在导入模型文件…";
        ModelOperationCoordinator.Handle handle = beginModelImport(operation, initialStatus);
        if (handle == null) {
            return;
        }
        Toast.makeText(this, "正在导入模型文件…", Toast.LENGTH_SHORT).show();
        ContentResolver resolver = getApplicationContext().getContentResolver();
        File modelRoot = translation ? translationModelDirectory() : asrModelDirectory();
        new Thread(() -> {
            boolean successful = false;
            String finalStatus = "导入失败：操作已中断";
            int finalColor = COLOR_WARNING;
            try {
                File destination = copyIntoModelDirectory(resolver, source, modelRoot);
                successful = true;
                finalStatus = "已导入 " + destination.getName();
                finalColor = COLOR_SUCCESS;
            } catch (Exception error) {
                finalStatus = "导入失败：" + conciseError(error);
            } finally {
                ModelOperationCoordinator.complete(
                        handle, successful, finalStatus, finalColor);
            }
        }, "model-file-import").start();
    }

    private void importTreeAsync(Uri treeUri, int flags, boolean translation) {
        ModelOperationCoordinator.Operation operation = translation
                ? ModelOperationCoordinator.Operation.IMPORT_TRANSLATION
                : ModelOperationCoordinator.Operation.IMPORT_ASR;
        String initialStatus = translation
                ? "正在导入翻译模型目录…" : "正在导入识别模型目录…";
        ModelOperationCoordinator.Handle handle = beginModelImport(operation, initialStatus);
        if (handle == null) {
            return;
        }
        Toast.makeText(this, initialStatus, Toast.LENGTH_SHORT).show();
        ContentResolver resolver = getApplicationContext().getContentResolver();
        File root = translation ? translationModelDirectory() : asrModelDirectory();
        new Thread(() -> {
            boolean successful = false;
            String finalStatus = "导入目录失败：操作已中断";
            int finalColor = COLOR_WARNING;
            try {
                try {
                    int takeFlags = flags & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    if (takeFlags != 0) {
                        resolver.takePersistableUriPermission(treeUri, takeFlags);
                    }
                } catch (SecurityException ignored) {
                    // The immediate read grant is sufficient for this one-time copy.
                }
                String folderName = sanitizeFileName(documentDisplayName(resolver, treeUri));
                if (!root.exists() && !root.mkdirs()) {
                    throw new IllegalStateException("无法创建模型目录");
                }
                File target = uniqueDirectory(root, folderName.isEmpty() ? "imported-model" : folderName);
                if (!target.mkdirs()) {
                    throw new IllegalStateException("无法创建导入目录");
                }
                copyDocumentTree(resolver, treeUri, target);
                successful = true;
                finalStatus = "模型目录已导入：" + target.getName();
                finalColor = COLOR_SUCCESS;
            } catch (Exception error) {
                finalStatus = "导入目录失败：" + conciseError(error);
            } finally {
                ModelOperationCoordinator.complete(
                        handle, successful, finalStatus, finalColor);
            }
        }, "model-directory-import").start();
    }

    private ModelOperationCoordinator.Handle beginModelImport(
            ModelOperationCoordinator.Operation operation, String initialStatus) {
        ModelOperationCoordinator.Handle handle = ModelOperationCoordinator.tryBegin(
                operation, initialStatus, COLOR_ACCENT, true);
        if (handle == null) {
            Toast.makeText(this, "请等待当前模型操作完成", Toast.LENGTH_SHORT).show();
            return null;
        }
        return handle;
    }

    private static File copyIntoModelDirectory(ContentResolver resolver, Uri uri,
                                               File modelDirectory) throws Exception {
        if (!modelDirectory.exists() && !modelDirectory.mkdirs()) {
            throw new IllegalStateException("无法创建模型目录");
        }
        String name = sanitizeFileName(displayName(resolver, uri));
        if (name.isEmpty()) {
            name = "imported-model.bin";
        }
        File destination = uniqueFile(modelDirectory, name);
        copyUriToFile(resolver, uri, destination);
        return destination;
    }

    private static void copyDocumentTree(ContentResolver resolver, Uri treeUri,
                                         File destination) throws Exception {
        String rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri);
        copyTreeChildren(resolver, treeUri, rootDocumentId, destination);
    }

    private static void copyTreeChildren(ContentResolver resolver, Uri treeUri,
                                         String parentDocumentId, File destination) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId);
        String[] projection = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        try (Cursor cursor = resolver.query(children, projection, null, null, null)) {
            if (cursor == null) {
                throw new IllegalStateException("无法读取模型目录");
            }
            int idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
            int nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
            int typeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE);
            while (cursor.moveToNext()) {
                String childId = cursor.getString(idColumn);
                String name = sanitizeFileName(cursor.getString(nameColumn));
                if (name.isEmpty()) {
                    name = "unnamed";
                }
                String mimeType = cursor.getString(typeColumn);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                    File childDirectory = uniqueDirectory(destination, name);
                    if (!childDirectory.mkdirs()) {
                        throw new IllegalStateException("无法创建子目录：" + name);
                    }
                    copyTreeChildren(resolver, treeUri, childId, childDirectory);
                } else {
                    Uri document = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                    copyUriToFile(resolver, document, uniqueFile(destination, name));
                }
            }
        }
    }

    private static void copyUriToFile(ContentResolver resolver, Uri uri,
                                      File destination) throws Exception {
        try (InputStream input = resolver.openInputStream(uri);
             OutputStream output = new FileOutputStream(destination)) {
            if (input == null) {
                throw new IllegalStateException("无法读取所选文件");
            }
            byte[] buffer = new byte[1024 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
        }
    }

    private static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    return cursor.getString(column);
                }
            }
        }
        return "imported-model.bin";
    }

    private static String documentDisplayName(ContentResolver resolver, Uri uri) {
        String[] projection = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (RuntimeException ignored) {
        }
        return "imported-model";
    }

    private static File uniqueFile(File directory, String name) {
        File candidate = new File(directory, name);
        int suffix = 2;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        while (candidate.exists()) {
            candidate = new File(directory, stem + "-" + suffix + extension);
            suffix++;
        }
        return candidate;
    }

    private static File uniqueDirectory(File directory, String name) {
        File candidate = new File(directory, name);
        int suffix = 2;
        while (candidate.exists()) {
            candidate = new File(directory, name + "-" + suffix);
            suffix++;
        }
        return candidate;
    }

    private static String sanitizeFileName(String name) {
        return name == null ? "" : name.replaceAll("[^A-Za-z0-9._-]", "_")
                .replace("..", "_");
    }

    private File modelDirectory() {
        File directory = getExternalFilesDir("models");
        if (directory == null) {
            directory = new File(getFilesDir(), "models");
        }
        return directory;
    }

    private File asrModelDirectory() {
        File directory = new File(modelDirectory(), "asr");
        if (!directory.exists()) {
            directory.mkdirs();
        }
        return directory;
    }

    private File translationModelDirectory() {
        File directory = new File(modelDirectory(), "translation");
        if (!directory.exists()) {
            directory.mkdirs();
        }
        return directory;
    }

    /** Import names provide a conservative hint; users can also copy folders directly. */
    private static boolean looksLikeTranslationModel(Uri source) {
        String value = source == null ? "" : source.toString().toLowerCase(java.util.Locale.ROOT);
        return value.contains("translat") || value.contains("opus")
                || value.contains("qwen") || value.contains("marian");
    }

    private void refreshPermissionState() {
        if (overlayStatus == null) {
            return;
        }
        if (Settings.canDrawOverlays(this)) {
            overlayStatus.setText("悬浮窗已授权 · 离开 App 后显示字幕");
            overlayStatus.setTextColor(COLOR_ACCENT);
            if (overlayPermissionButton != null) {
                overlayPermissionButton.setVisibility(View.GONE);
            }
        } else {
            overlayStatus.setText("需要悬浮窗权限才能在视频上显示字幕");
            overlayStatus.setTextColor(COLOR_WARNING);
            if (overlayPermissionButton != null) {
                overlayPermissionButton.setText("授权悬浮窗");
                overlayPermissionButton.setEnabled(true);
                overlayPermissionButton.setVisibility(View.VISIBLE);
            }
        }
        boolean overlayGranted = Settings.canDrawOverlays(this);
        if (settingsOverlayPermissionButton != null) {
            settingsOverlayPermissionButton.setText(overlayGranted
                    ? "悬浮窗 · 已允许" : "悬浮窗 · 未允许");
            settingsOverlayPermissionButton.setContentDescription(
                    "管理悬浮窗权限，当前" + (overlayGranted ? "已允许" : "未允许"));
            settingsOverlayPermissionButton.setEnabled(true);
            settingsOverlayPermissionButton.setVisibility(View.VISIBLE);
        }
        if (recordingPermissionButton != null) {
            boolean granted = hasMicrophonePermission();
            recordingPermissionButton.setText(granted
                    ? "麦克风 · 已允许" : "麦克风 · 未允许");
            recordingPermissionButton.setContentDescription(
                    "管理麦克风权限，当前" + (granted ? "已允许" : "未允许"));
            recordingPermissionButton.setEnabled(true);
            recordingPermissionButton.setVisibility(View.VISIBLE);
        }
        if (notificationPermissionButton != null) {
            boolean runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                    || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
            boolean enabled = runtimeGranted && notificationsEnabled();
            String notificationState = !runtimeGranted ? "未授权"
                    : (enabled ? "已开启" : "已关闭");
            notificationPermissionButton.setText("通知 · " + notificationState);
            notificationPermissionButton.setContentDescription(
                    "管理通知权限，当前" + notificationState);
            notificationPermissionButton.setEnabled(true);
            notificationPermissionButton.setVisibility(View.VISIBLE);
        }
        updateConfigurationSummary();
    }

    private boolean notificationsEnabled() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        return manager == null || manager.areNotificationsEnabled();
    }

    private void refreshModels() {
        allModels.clear();
        allModels.addAll(ModelRepository.discover(asrModelDirectory(), "asr"));
        allModels.addAll(ModelRepository.discover(translationModelDirectory(), "translation"));
        asrModels.clear();
        translationModels.clear();
        for (ModelRepository.ModelInfo model : allModels) {
            if (model.ready && "asr".equals(model.role) && isSupportedAsr(model)) {
                asrModels.add(model);
            } else if (model.ready && "translation".equals(model.role)
                    && isSupportedTranslation(model)) {
                translationModels.add(model);
            }
        }
        populatingModels = true;
        bindModelSpinner(asrModelSpinner, asrModels, PREF_ASR_MODEL, "未发现可用识别模型");
        bindModelSpinner(translationModelSpinner, translationModels, PREF_TRANSLATION_MODEL, "未发现可用翻译模型");
        populatingModels = false;
        refreshCpuCoreControls(CpuCoreSelection.ROLE_ASR);
        refreshCpuCoreControls(CpuCoreSelection.ROLE_TRANSLATION);
        refreshModelPath();
        updateTranslationControlState();
        updateConfigurationSummary();
    }

    private void probeSelectedRecognitionModel() {
        ModelOperationCoordinator.Operation operation =
                ModelOperationCoordinator.Operation.PROBE_ASR;
        ModelOperationCoordinator.Handle handle = ModelOperationCoordinator.tryBegin(
                operation, "正在准备识别模型健康检查…", COLOR_ACCENT, true);
        if (handle == null) {
            Toast.makeText(this, "请等待当前模型操作完成", Toast.LENGTH_SHORT).show();
            return;
        }
        ModelRepository.ModelInfo model = selectedModel(asrModels, asrModelSpinner);
        if (model == null) {
            ModelOperationCoordinator.complete(handle, false,
                    "请先下载或导入可用的本地识别模型。", COLOR_WARNING);
            Toast.makeText(this, "请先放入并选择可用的本地识别模型", Toast.LENGTH_LONG).show();
            return;
        }
        if (!SpeechRecognitionEngine.supports(model.engine, model.format)) {
            ModelOperationCoordinator.complete(handle, false,
                    "当前识别模型引擎不受支持。", COLOR_WARNING);
            Toast.makeText(this, "当前识别模型引擎不受支持", Toast.LENGTH_LONG).show();
            return;
        }
        ModelOperationCoordinator.publishStatus(handle,
                "正在加载 " + model.name + " 并执行本地健康检查…", COLOR_ACCENT);
        String inputLanguage = selectedInputLanguage();
        String inputLanguageLabel = selectedInputLanguageLabel();
        long cpuMask = CpuCoreSelection.load(
                preferences, CpuCoreSelection.ROLE_ASR, model);
        new Thread(() -> {
            boolean successful = false;
            String finalStatus = "识别引擎检查失败：操作已中断";
            int finalColor = COLOR_WARNING;
            try (SpeechRecognitionEngine engine = SpeechRecognitionEngine.open(
                    model.engine, model.format, model.directory, model.entryFile,
                    inputLanguage, cpuMask)) {
                SpeechRecognitionEngine.Probe probe = engine.probe();
                successful = true;
                finalStatus = "识别引擎可用：" + probe.modelName
                        + "\n" + probe.runtimeLabel
                        + " · 输入语言 " + inputLanguageLabel
                        + " · CPU " + CpuCoreSelection.coreList(cpuMask)
                        + " · " + probe.details;
                finalColor = COLOR_SUCCESS;
            } catch (Exception error) {
                finalStatus = "识别引擎检查失败：" + conciseError(error);
            } finally {
                ModelOperationCoordinator.complete(
                        handle, successful, finalStatus, finalColor);
            }
        }, "asr-probe").start();
    }

    private void probeSelectedTranslationModel() {
        ModelOperationCoordinator.Operation operation =
                ModelOperationCoordinator.Operation.PROBE_TRANSLATION;
        ModelOperationCoordinator.Handle handle = ModelOperationCoordinator.tryBegin(
                operation, "正在准备翻译模型健康检查…", COLOR_ACCENT, true);
        if (handle == null) {
            Toast.makeText(this, "请等待当前模型操作完成", Toast.LENGTH_SHORT).show();
            return;
        }
        ModelRepository.ModelInfo model = selectedModel(translationModels, translationModelSpinner);
        if (model == null) {
            ModelOperationCoordinator.complete(handle, false,
                    "请先下载或导入可用的翻译模型。", COLOR_WARNING);
            Toast.makeText(this, "请先放入并选择可用的翻译模型", Toast.LENGTH_LONG).show();
            return;
        }
        boolean qwen = "llama.cpp".equalsIgnoreCase(model.engine)
                && "gguf".equalsIgnoreCase(model.format);
        boolean marian = "onnxruntime-marian".equalsIgnoreCase(model.engine)
                && "onnx".equalsIgnoreCase(model.format);
        boolean bergamot = "bergamot".equalsIgnoreCase(model.engine)
                && "bergamot".equalsIgnoreCase(model.format);
        if (!qwen && !marian && !bergamot) {
            ModelOperationCoordinator.complete(handle, false,
                    "当前翻译引擎尚未实现：" + model.engine, COLOR_WARNING);
            Toast.makeText(this, "当前翻译引擎尚未实现：" + model.engine,
                    Toast.LENGTH_LONG).show();
            return;
        }
        ModelOperationCoordinator.publishStatus(handle,
                "正在加载 " + model.name + " 并执行一条本地翻译…", COLOR_ACCENT);
        final String targetLanguage = selectedTargetLanguage();
        final String inputLanguage = selectedInputLanguage();
        final long cpuMask = CpuCoreSelection.load(
                preferences, CpuCoreSelection.ROLE_TRANSLATION, model);
        new Thread(() -> {
            long startedAt = SystemClock.elapsedRealtime();
            boolean successful = false;
            String finalStatus = "翻译引擎检查失败：操作已中断";
            int finalColor = COLOR_WARNING;
            try {
                if (bergamot) {
                    try (BergamotTranslationEngine engine =
                                 new BergamotTranslationEngine(model.entryFile, cpuMask)) {
                        long loadedAt = SystemClock.elapsedRealtime();
                        String normalizedSource = model.sourceLanguage.toLowerCase(
                                java.util.Locale.ROOT);
                        String source;
                        if (normalizedSource.startsWith("ja")) {
                            source = "リアルタイム字幕は素早く安定して翻訳されるべきです。";
                        } else if (normalizedSource.startsWith("ko")) {
                            source = "실시간 자막 번역은 빠르고 안정적이어야 합니다.";
                        } else if (normalizedSource.startsWith("zh")) {
                            source = "实时字幕翻译应该快速而且稳定。";
                        } else {
                            source = "Real-time subtitle translation should be fast and stable.";
                        }
                        BergamotTranslationEngine.Result result = engine.translate(source);
                        long loadMs = loadedAt - startedAt;
                        float tokensPerSecond = result.totalMs <= 0 ? 0f
                                : result.tokens * 1000f / result.totalMs;
                        finalStatus = "翻译引擎可用：" + model.name
                                + "\n测试结果：" + result.text
                                + "\n加载：" + loadMs + " ms"
                                + " · 翻译总计：" + result.totalMs + " ms"
                                + "\n输出 token：" + result.tokens
                                + " · " + String.format(java.util.Locale.ROOT,
                                "%.1f token/s", tokensPerSecond)
                                + "\nCPU 核心：" + CpuCoreSelection.coreList(cpuMask);
                    }
                } else if (marian) {
                    try (MarianTranslationEngine engine =
                                 new MarianTranslationEngine(model.directory, cpuMask)) {
                        long loadedAt = SystemClock.elapsedRealtime();
                        String source = model.sourceLanguage.toLowerCase(java.util.Locale.ROOT)
                                .startsWith("zh") ? "实时字幕翻译应该快速而且稳定。"
                                : "Real-time subtitle translation should be fast and stable.";
                        MarianTranslationEngine.Result result = engine.translate(source);
                        long loadMs = loadedAt - startedAt;
                        finalStatus = "翻译引擎可用：" + model.name
                                + "\n测试结果：" + result.text
                                + "\n加载：" + loadMs + " ms"
                                + " · 编码器：" + result.encoderMs + " ms"
                                + " · 首 token：" + result.firstDecoderMs + " ms"
                                + "\n翻译总计：" + result.totalMs + " ms"
                                + " · 输出 token：" + result.tokens
                                + "\nCPU 核心：" + CpuCoreSelection.coreList(cpuMask);
                    }
                } else {
                    try (QwenTranslationEngine engine =
                                 new QwenTranslationEngine(model.entryFile, cpuMask)) {
                        long loadedAt = SystemClock.elapsedRealtime();
                        String source;
                        if (inputLanguage.startsWith("ja")) {
                            source = "もうすぐ列車が出る。急いで！";
                        } else if (inputLanguage.startsWith("ko")) {
                            source = "곧 기차가 출발합니다. 서두르세요!";
                        } else if (inputLanguage.startsWith("zh")) {
                            source = "实时字幕翻译应该快速而且稳定。";
                        } else {
                            source = "Real-time subtitle translation should be fast and stable.";
                        }
                        QwenTranslationEngine.Result result =
                                engine.translateWithMetrics(source, targetLanguage);
                        long loadMs = loadedAt - startedAt;
                        float tokensPerSecond = result.totalMs <= 0 ? 0f
                                : result.tokens * 1000f / result.totalMs;
                        finalStatus = "翻译引擎可用：" + model.name
                                + "\n测试结果：" + result.text
                                + "\n加载：" + loadMs + " ms"
                                + " · 翻译总计：" + result.totalMs + " ms"
                                + "\n输出 token：" + result.tokens
                                + " · " + String.format(java.util.Locale.ROOT,
                                "%.1f token/s", tokensPerSecond)
                                + "\nCPU 核心：" + CpuCoreSelection.coreList(cpuMask);
                    }
                }
                successful = true;
                finalColor = COLOR_SUCCESS;
            } catch (Exception error) {
                finalStatus = "翻译引擎检查失败：" + conciseError(error);
            } finally {
                ModelOperationCoordinator.complete(
                        handle, successful, finalStatus, finalColor);
            }
        }, "translation-probe").start();
    }

    private LinearLayout createCpuCoreSection(String role) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);

        TextView summary = text("", 13, COLOR_TEXT_SECONDARY);
        summary.setLineSpacing(dp(2), 1f);
        section.addView(summary);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.HORIZONTAL);
        options.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(options, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        section.addView(scroll, margins(0, dp(4), 0, 0));

        if (CpuCoreSelection.ROLE_ASR.equals(role)) {
            section.setId(R.id.cpu_asr_cores);
            asrCpuCoreSummary = summary;
            asrCpuCoreOptions = options;
        } else {
            section.setId(R.id.cpu_translation_cores);
            translationCpuCoreSummary = summary;
            translationCpuCoreOptions = options;
        }
        return section;
    }

    private void refreshCpuCoreControls(String role) {
        LinearLayout section = CpuCoreSelection.ROLE_ASR.equals(role)
                ? asrCpuCoreSection : translationCpuCoreSection;
        LinearLayout options = CpuCoreSelection.ROLE_ASR.equals(role)
                ? asrCpuCoreOptions : translationCpuCoreOptions;
        ModelRepository.ModelInfo model = selectedModelForRole(role);
        if (section == null || options == null) {
            return;
        }
        section.setVisibility(model == null ? View.GONE : View.VISIBLE);
        options.removeAllViews();
        if (model == null) {
            return;
        }

        long mask = CpuCoreSelection.load(preferences, role, model);
        populatingCpuCores = true;
        for (int core = 0; core < CpuCoreSelection.coreCount(); core++) {
            CheckBox checkBox = new CheckBox(this);
            checkBox.setTag(core);
            checkBox.setText(String.valueOf(core));
            checkBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            checkBox.setTextColor(COLOR_TEXT);
            checkBox.setGravity(Gravity.CENTER_VERTICAL);
            checkBox.setPadding(0, 0, 0, 0);
            checkBox.setMinWidth(0);
            checkBox.setMinimumWidth(0);
            checkBox.setMinHeight(dp(48));
            checkBox.setMinimumHeight(dp(48));
            checkBox.setButtonTintList(new ColorStateList(
                    new int[][]{
                            new int[]{android.R.attr.state_checked},
                            new int[]{}
                    },
                    new int[]{COLOR_ACCENT, COLOR_TEXT_SECONDARY}));
            checkBox.setChecked((mask & (1L << core)) != 0L);
            checkBox.setContentDescription((CpuCoreSelection.ROLE_ASR.equals(role)
                    ? "识别模型核心 " : "翻译模型核心 ") + core);
            checkBox.setOnCheckedChangeListener((button, checked) -> {
                if (!populatingCpuCores) {
                    onCpuCoreChanged(role, (CheckBox) button);
                }
            });
            options.addView(checkBox, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        populatingCpuCores = false;
        updateCpuCoreSummary(role, mask);
    }

    private void onCpuCoreChanged(String role, CheckBox changed) {
        long mask = selectedCpuMask(role);
        if (mask == 0L) {
            populatingCpuCores = true;
            changed.setChecked(true);
            populatingCpuCores = false;
            Toast.makeText(this, "至少保留一个 CPU 核心", Toast.LENGTH_SHORT).show();
            return;
        }
        ModelRepository.ModelInfo model = selectedModelForRole(role);
        if (model == null) {
            return;
        }
        CpuCoreSelection.save(preferences, role, model.id, mask);
        updateCpuCoreSummary(role, mask);
        updateConfigurationSummary();
        coreConfigurationHandler.removeCallbacks(applyCoreConfiguration);
        coreConfigurationHandler.postDelayed(applyCoreConfiguration, 600L);
    }

    private long selectedCpuMask(String role) {
        LinearLayout options = CpuCoreSelection.ROLE_ASR.equals(role)
                ? asrCpuCoreOptions : translationCpuCoreOptions;
        if (options == null) {
            return 0L;
        }
        long mask = 0L;
        for (int index = 0; index < options.getChildCount(); index++) {
            View child = options.getChildAt(index);
            if (child instanceof CheckBox && ((CheckBox) child).isChecked()
                    && child.getTag() instanceof Integer) {
                mask |= 1L << (Integer) child.getTag();
            }
        }
        return mask;
    }

    private void updateCpuCoreSummary(String role, long mask) {
        TextView summary = CpuCoreSelection.ROLE_ASR.equals(role)
                ? asrCpuCoreSummary : translationCpuCoreSummary;
        if (summary == null) {
            return;
        }
        String label = CpuCoreSelection.ROLE_ASR.equals(role)
                ? "识别 CPU 核心" : "翻译 CPU 核心";
        summary.setText(label + " · 已选 " + CpuCoreSelection.threadCount(mask)
                + "/" + CpuCoreSelection.coreCount() + "："
                + CpuCoreSelection.coreList(mask));
    }

    private ModelRepository.ModelInfo selectedModelForRole(String role) {
        return CpuCoreSelection.ROLE_ASR.equals(role)
                ? selectedModel(asrModels, asrModelSpinner)
                : selectedModel(translationModels, translationModelSpinner);
    }

    private void bindModelSpinner(Spinner spinner, List<ModelRepository.ModelInfo> models,
                                   String preferenceKey, String emptyLabel) {
        if (spinner == null) {
            return;
        }
        List<String> labels = new ArrayList<>();
        if (models.isEmpty()) {
            labels.add(emptyLabel);
        } else {
            for (ModelRepository.ModelInfo model : models) {
                labels.add(model.selectionLabel());
            }
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                configureModelChoiceText(view, false);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                configureModelChoiceText(view, true);
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setEnabled(!models.isEmpty());
        if (models.isEmpty()) {
            return;
        }
        String wanted = preferences.getString(preferenceKey, "");
        int selection = defaultModelSelection(models, preferenceKey);
        for (int index = 0; index < models.size(); index++) {
            if (wanted.equals(models.get(index).id)) {
                selection = index;
                break;
            }
        }
        spinner.setSelection(selection);
        preferences.edit().putString(preferenceKey, models.get(selection).id).apply();
        spinner.setOnItemSelectedListener(new SimpleItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (populatingModels || position < 0 || position >= models.size()) {
                    return;
                }
                preferences.edit().putString(preferenceKey, models.get(position).id).apply();
                refreshCpuCoreControls(PREF_ASR_MODEL.equals(preferenceKey)
                        ? CpuCoreSelection.ROLE_ASR : CpuCoreSelection.ROLE_TRANSLATION);
                onConfigurationChanged();
            }
        });
    }

    private static int defaultModelSelection(List<ModelRepository.ModelInfo> models,
                                             String preferenceKey) {
        if (PREF_ASR_MODEL.equals(preferenceKey)) {
            for (int index = 0; index < models.size(); index++) {
                ModelRepository.ModelInfo model = models.get(index);
                if ("onnxruntime".equalsIgnoreCase(model.engine)
                        && "onnx".equalsIgnoreCase(model.format)) {
                    return index;
                }
            }
        }
        return 0;
    }

    private void configureModelChoiceText(View view, boolean dropdown) {
        if (!(view instanceof TextView)) {
            return;
        }
        TextView textView = (TextView) view;
        textView.setSingleLine(false);
        textView.setMaxLines(dropdown ? 3 : 2);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, dropdown ? 15 : 16);
        textView.setTextColor(COLOR_TEXT);
        textView.setPadding(dp(12), dp(dropdown ? 12 : 8), dp(12), dp(dropdown ? 12 : 8));
    }

    private void refreshModelPath() {
        if (modelPathValue == null || modelDiscoveryValue == null) {
            return;
        }
        File asrDirectory = asrModelDirectory();
        File translationDirectory = translationModelDirectory();
        int fileCount = ModelRepository.countFiles(asrDirectory)
                + ModelRepository.countFiles(translationDirectory);
        modelPathValue.setText("识别模型：\n" + asrDirectory.getAbsolutePath()
                + "\n\n翻译模型：\n" + translationDirectory.getAbsolutePath()
                + "\n\n已发现文件：" + fileCount + " 个；模型清单：" + allModels.size() + " 个");

        if (allModels.isEmpty()) {
            modelDiscoveryValue.setText("尚未发现带 manifest.json 的完整模型目录。可选择“导入模型目录”，或将完整文件树放入上述目录。 ");
            return;
        }
        StringBuilder summary = new StringBuilder("本地模型：");
        for (ModelRepository.ModelInfo model : allModels) {
            summary.append("\n• ").append(model.name)
                    .append(" · ").append(roleName(model.role))
                    .append(" · ").append(model.format)
                    .append(model.ready ? " · 已就绪" : " · 模型文件不完整");
        }
        modelDiscoveryValue.setText(summary.toString());
    }

    private void onConfigurationChanged() {
        updateTranslationControlState();
        updateConfigurationSummary();
        if (uiReady) {
            updateOverlay();
        }
    }

    private void updateTranslationControlState() {
        boolean enabled = translationSwitch != null && translationSwitch.isChecked();
        ModelRepository.ModelInfo selected = selectedModel(translationModels,
                translationModelSpinner);
        String fixedSource = selected == null ? ""
                : TranslationModelCompatibility.fixedLanguage(selected.sourceLanguage);
        String fixedTarget = selected == null ? ""
                : TranslationModelCompatibility.fixedLanguage(selected.targetLanguage);
        int fixedSourceIndex = findInputLanguageIndex(fixedSource);
        int fixedTargetIndex = findTargetLanguageIndex(fixedTarget);
        if (enabled && fixedSourceIndex >= 0 && inputLanguageSpinner != null
                && inputLanguageSpinner.getSelectedItemPosition() != fixedSourceIndex) {
            inputLanguageSpinner.setSelection(fixedSourceIndex);
            preferences.edit().putString(PREF_INPUT_LANGUAGE,
                    INPUT_LANGUAGE_CODES[fixedSourceIndex]).apply();
        }
        if (enabled && fixedTargetIndex >= 0 && targetLanguageSpinner != null
                && targetLanguageSpinner.getSelectedItemPosition() != fixedTargetIndex) {
            targetLanguageSpinner.setSelection(fixedTargetIndex);
            preferences.edit().putString(PREF_TARGET_LANGUAGE,
                    TARGET_LANGUAGE_CODES[fixedTargetIndex]).apply();
        }
        if (translationModelSpinner != null) {
            translationModelSpinner.setEnabled(!translationModels.isEmpty());
        }
        if (inputLanguageSpinner != null) {
            inputLanguageSpinner.setEnabled(!enabled || fixedSource.isEmpty()
                    || fixedSourceIndex < 0);
        }
        if (targetLanguageSpinner != null) {
            targetLanguageSpinner.setEnabled(enabled && (fixedTarget.isEmpty()
                    || fixedTargetIndex < 0));
        }
        if (translationDirectionValue != null) {
            boolean sourceLocked = enabled && !fixedSource.isEmpty() && fixedSourceIndex >= 0;
            boolean targetLocked = enabled && !fixedTarget.isEmpty() && fixedTargetIndex >= 0;
            if (sourceLocked && targetLocked) {
                translationDirectionValue.setText("当前模型固定语言方向："
                        + INPUT_LANGUAGE_LABELS[fixedSourceIndex] + " → "
                        + TARGET_LANGUAGE_LABELS[fixedTargetIndex]
                        + "；输入与目标语言由模型决定。");
            } else if (sourceLocked) {
                translationDirectionValue.setText("当前模型固定输入语言："
                        + INPUT_LANGUAGE_LABELS[fixedSourceIndex] + "。");
            } else if (targetLocked) {
                translationDirectionValue.setText("当前模型固定目标语言："
                        + TARGET_LANGUAGE_LABELS[fixedTargetIndex] + "。");
            }
            translationDirectionValue.setVisibility(
                    sourceLocked || targetLocked ? View.VISIBLE : View.GONE);
        }
        if (translationControls != null) {
            translationControls.setVisibility(enabled ? View.VISIBLE : View.GONE);
        }
    }

    private void updateConfigurationSummary() {
        updateRecognitionControlText();
        ModelRepository.ModelInfo asr = selectedModel(asrModels, asrModelSpinner);
        ModelRepository.ModelInfo translation = selectedModel(translationModels, translationModelSpinner);
        long asrCpuMask = CpuCoreSelection.load(
                preferences, CpuCoreSelection.ROLE_ASR, asr);
        long translationCpuMask = CpuCoreSelection.load(
                preferences, CpuCoreSelection.ROLE_TRANSLATION, translation);
        String asrCpuText = asr == null
                ? "未选择" : CpuCoreSelection.coreList(asrCpuMask);
        String translationCpuText = translation == null
                ? "未选择" : CpuCoreSelection.coreList(translationCpuMask);
        boolean translationEnabled = preferences.getBoolean(PREF_TRANSLATION_ENABLED, false);
        String asrText = asr == null ? "未选择" : asr.name + "（" + asr.format + " / " + asr.engine + "）";
        String translationText;
        if (!translationEnabled) {
            translationText = "已关闭";
        } else if (translation == null) {
            translationText = "已开启，但未发现可用翻译模型";
        } else {
            translationText = translation.name + "（" + translation.format + " / " + translation.engine + "）";
        }
        String audio = AUDIO_INTERNAL.equals(selectedAudioSource()) ? "内部音频" : "麦克风";
        String displayOrder = preferences.getBoolean(PREF_TRANSLATION_ON_TOP, false)
                ? "翻译在上，原文在下" : "原文在上，翻译在下";
        boolean recognitionEnabled = preferences.getBoolean(PREF_RECOGNITION_ENABLED, false);
        String recognitionRuntimeState = preferences.getString(
                PREF_RECOGNITION_RUNTIME_STATE, RUNTIME_STOPPED);
        String recognitionRuntimeMessage = preferences.getString(
                PREF_RECOGNITION_RUNTIME_MESSAGE, "");
        String translationError = translationConfigurationError();
        String runtimeState;
        if (asr == null) {
            runtimeState = "未选择可用的本地识别模型。";
        } else if (RUNTIME_ERROR.equals(recognitionRuntimeState)
                && !recognitionRuntimeMessage.isEmpty()) {
            runtimeState = recognitionRuntimeMessage;
        } else if (translationError != null) {
            runtimeState = translationError;
        } else if (recognitionEnabled && !hasMicrophonePermission()) {
            runtimeState = "等待录音权限后启动本地识别。";
        } else if (recognitionEnabled && RUNTIME_STARTING.equals(recognitionRuntimeState)) {
            runtimeState = recognitionRuntimeMessage.isEmpty()
                    ? "正在启动本地识别。" : recognitionRuntimeMessage;
        } else if (recognitionEnabled && AUDIO_INTERNAL.equals(selectedAudioSource())) {
            runtimeState = "内部音频实时识别已启用；停止录屏授权后会立即停止采集。";
        } else if (recognitionEnabled) {
            runtimeState = "麦克风实时识别已启用；悬浮窗会显示本地识别结果。";
        } else if (AUDIO_INTERNAL.equals(selectedAudioSource())) {
            runtimeState = "启用内部音频识别时，Android 会先显示系统录屏授权窗口。";
        } else {
            runtimeState = "本地识别引擎可通过“启用麦克风实时识别”启动。";
        }
        if (sessionStatus != null) {
            if (RUNTIME_ERROR.equals(recognitionRuntimeState)) {
                sessionStatus.setText("识别启动失败");
                sessionStatus.setTextColor(COLOR_LIVE);
            } else if (recognitionEnabled && RUNTIME_STARTING.equals(recognitionRuntimeState)) {
                sessionStatus.setText("正在启动识别");
                sessionStatus.setTextColor(COLOR_BLUE);
            } else if (recognitionEnabled) {
                sessionStatus.setText("实时字幕运行中");
                sessionStatus.setTextColor(COLOR_LIVE);
            } else if (asr == null) {
                sessionStatus.setText("需要识别模型");
                sessionStatus.setTextColor(COLOR_WARNING);
            } else if (translationError != null) {
                sessionStatus.setText("翻译配置未就绪");
                sessionStatus.setTextColor(COLOR_WARNING);
            } else if (!Settings.canDrawOverlays(this)) {
                sessionStatus.setText("需要悬浮窗权限");
                sessionStatus.setTextColor(COLOR_WARNING);
            } else {
                sessionStatus.setText("已准备就绪");
                sessionStatus.setTextColor(COLOR_ACCENT);
            }
        }
        if (sessionDetail != null) {
            sessionDetail.setText(audio + " · " + selectedInputLanguageLabel()
                    + (translationEnabled
                    ? " → " + selectedTargetLanguageLabel() : " · 仅显示原文")
                    + "\n" + (asr == null ? "未选择识别模型" : asr.name));
        }
        if (configurationValue != null) {
            configurationValue.setText("当前配置\n识别：" + asrText
                    + "\n识别核心：" + asrCpuText
                    + "\n输入语言：" + selectedInputLanguageLabel()
                    + "\n翻译：" + translationText
                    + "\n翻译核心：" + translationCpuText
                    + "\n目标语言：" + selectedTargetLanguageLabel()
                    + "\n音频来源：" + audio
                    + "\n显示顺序：" + displayOrder
                    + "\n\n运行状态：" + runtimeState);
        }
        if (audioSourceHint != null) {
            if (AUDIO_INTERNAL.equals(selectedAudioSource())) {
                audioSourceHint.setText(recognitionEnabled
                        ? "正在通过系统录屏授权采集可捕获的媒体/游戏音频；所有推理均在本机完成。"
                        : "启用后会请求系统录屏授权；仅能采集允许被 Android 捕获的媒体/游戏音频。");
            } else if (recognitionEnabled) {
                audioSourceHint.setText("麦克风音频仅在前台字幕服务运行且本开关开启时本地处理，不会上传。 ");
            } else {
                audioSourceHint.setText("麦克风需要在下方单独授权；关闭实时识别时不会后台采集任何音频。");
            }
        }
    }

    private ModelRepository.ModelInfo selectedModel(List<ModelRepository.ModelInfo> models, Spinner spinner) {
        if (models.isEmpty() || spinner == null) {
            return null;
        }
        int position = spinner.getSelectedItemPosition();
        return position >= 0 && position < models.size() ? models.get(position) : null;
    }

    private String selectedTargetLanguage() {
        if (targetLanguageSpinner == null) {
            return preferences.getString(PREF_TARGET_LANGUAGE, "zh-CN");
        }
        return TARGET_LANGUAGE_CODES[clamp(targetLanguageSpinner.getSelectedItemPosition(),
                0, TARGET_LANGUAGE_CODES.length - 1)];
    }

    private String selectedInputLanguage() {
        if (inputLanguageSpinner == null) {
            return preferences.getString(PREF_INPUT_LANGUAGE, "auto");
        }
        return INPUT_LANGUAGE_CODES[clamp(inputLanguageSpinner.getSelectedItemPosition(),
                0, INPUT_LANGUAGE_CODES.length - 1)];
    }

    private String selectedInputLanguageLabel() {
        if (inputLanguageSpinner == null) {
            return INPUT_LANGUAGE_LABELS[indexOfInputLanguage(
                    preferences.getString(PREF_INPUT_LANGUAGE, "auto"))];
        }
        return INPUT_LANGUAGE_LABELS[clamp(inputLanguageSpinner.getSelectedItemPosition(),
                0, INPUT_LANGUAGE_LABELS.length - 1)];
    }

    private String selectedTargetLanguageLabel() {
        if (targetLanguageSpinner == null) {
            return TARGET_LANGUAGE_LABELS[indexOfTargetLanguage(
                    preferences.getString(PREF_TARGET_LANGUAGE, "zh-CN"))];
        }
        return TARGET_LANGUAGE_LABELS[clamp(targetLanguageSpinner.getSelectedItemPosition(),
                0, TARGET_LANGUAGE_LABELS.length - 1)];
    }

    private String selectedAudioSource() {
        if (audioSourceGroup == null || audioSourceGroup.getCheckedRadioButtonId() != internalAudioRadioId) {
            return AUDIO_MICROPHONE;
        }
        return AUDIO_INTERNAL;
    }

    private String translationConfigurationError() {
        boolean enabled = translationSwitch != null
                ? translationSwitch.isChecked()
                : preferences.getBoolean(PREF_TRANSLATION_ENABLED, false);
        if (!enabled) {
            return null;
        }
        ModelRepository.ModelInfo model = selectedModel(translationModels,
                translationModelSpinner);
        if (model == null) {
            return "翻译已开启，请先选择可用的翻译模型";
        }
        String fixedSource = TranslationModelCompatibility.fixedLanguage(model.sourceLanguage);
        if (!fixedSource.isEmpty()) {
            if (findInputLanguageIndex(fixedSource) < 0) {
                return "当前版本不支持该模型的源语言：" + model.sourceLanguage;
            }
            if (!TranslationModelCompatibility.matches(selectedInputLanguage(), fixedSource)) {
                return "该翻译模型仅支持 " + model.sourceLanguage + " 作为输入语言";
            }
        }
        String fixedTarget = TranslationModelCompatibility.fixedLanguage(model.targetLanguage);
        if (!fixedTarget.isEmpty()) {
            if (findTargetLanguageIndex(fixedTarget) < 0) {
                return "当前版本不支持该模型的目标语言：" + model.targetLanguage;
            }
            if (!TranslationModelCompatibility.matches(selectedTargetLanguage(), fixedTarget)) {
                return "该翻译模型仅支持目标语言 " + model.targetLanguage;
            }
        }
        return null;
    }

    private int findTargetLanguageIndex(String code) {
        for (int index = 0; index < TARGET_LANGUAGE_CODES.length; index++) {
            if (TranslationModelCompatibility.matches(TARGET_LANGUAGE_CODES[index], code)
                    && TranslationModelCompatibility.matches(code,
                    TARGET_LANGUAGE_CODES[index])) {
                return index;
            }
        }
        return -1;
    }

    private int findInputLanguageIndex(String code) {
        for (int index = 0; index < INPUT_LANGUAGE_CODES.length; index++) {
            if (TranslationModelCompatibility.matches(INPUT_LANGUAGE_CODES[index], code)
                    && TranslationModelCompatibility.matches(code,
                    INPUT_LANGUAGE_CODES[index])) {
                return index;
            }
        }
        return -1;
    }

    private int indexOfTargetLanguage(String code) {
        int index = findTargetLanguageIndex(code);
        return index < 0 ? 0 : index;
    }

    private int indexOfInputLanguage(String code) {
        int index = findInputLanguageIndex(code);
        return index < 0 ? 0 : index;
    }

    private String roleName(String role) {
        if ("asr".equals(role)) {
            return "语音识别";
        }
        if ("translation".equals(role)) {
            return "翻译";
        }
        return role;
    }

    private static boolean isSupportedAsr(ModelRepository.ModelInfo model) {
        return SpeechRecognitionEngine.supports(model.engine, model.format);
    }

    private static boolean isSupportedTranslation(ModelRepository.ModelInfo model) {
        return ("onnxruntime-marian".equalsIgnoreCase(model.engine)
                && "onnx".equalsIgnoreCase(model.format))
                || ("llama.cpp".equalsIgnoreCase(model.engine)
                && "gguf".equalsIgnoreCase(model.format))
                || ("bergamot".equalsIgnoreCase(model.engine)
                && "bergamot".equalsIgnoreCase(model.format));
    }

    private void reloadSubtitleColor() {
        colorIndex = SubtitleColorPalette.clampIndex(preferences.getInt(
                SubtitleColorPalette.PREF_INDEX, 0));
        customSubtitleColor = preferences.getBoolean(
                SubtitleColorPalette.PREF_IS_CUSTOM, false);
        subtitleColor = customSubtitleColor
                ? preferences.getInt(SubtitleColorPalette.PREF_COLOR,
                SubtitleColorPalette.colorForIndex(colorIndex))
                : SubtitleColorPalette.colorForIndex(colorIndex);
    }

    private void toggleColorOptions() {
        colorOptionsExpanded = !colorOptionsExpanded;
        if (colorOptions != null) {
            colorOptions.setVisibility(colorOptionsExpanded ? View.VISIBLE : View.GONE);
        }
        refreshStyleLabels();
    }

    private void selectPresetColor(int index) {
        colorIndex = SubtitleColorPalette.clampIndex(index);
        subtitleColor = SubtitleColorPalette.colorForIndex(colorIndex);
        customSubtitleColor = false;
        preferences.edit()
                .putInt(SubtitleColorPalette.PREF_INDEX, colorIndex)
                .putInt(SubtitleColorPalette.PREF_COLOR, subtitleColor)
                .putBoolean(SubtitleColorPalette.PREF_IS_CUSTOM, false)
                .apply();
        refreshStyleLabels();
        if (uiReady) {
            updateOverlayAppearance();
        }
    }

    private void selectCustomColor(int color) {
        subtitleColor = color | Color.BLACK;
        customSubtitleColor = true;
        preferences.edit()
                .putInt(SubtitleColorPalette.PREF_COLOR, subtitleColor)
                .putBoolean(SubtitleColorPalette.PREF_IS_CUSTOM, true)
                .apply();
        refreshStyleLabels();
        if (uiReady) {
            updateOverlayAppearance();
        }
    }

    private void rebuildPresetGrid() {
        if (colorPresetGrid == null) {
            return;
        }
        colorPresetGrid.removeAllViews();
        for (int start = 0; start < SubtitleColorPalette.PRESET_COLORS.length; start += 4) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            int end = Math.min(start + 4, SubtitleColorPalette.PRESET_COLORS.length);
            for (int index = start; index < end; index++) {
                final int selectedIndex = index;
                TextView swatch = new TextView(this);
                swatch.setClickable(true);
                swatch.setFocusable(true);
                boolean selected = !customSubtitleColor && colorIndex == index;
                swatch.setContentDescription(SubtitleColorPalette.nameForIndex(index)
                        + (selected ? "，已选择" : ""));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    swatch.setStateDescription(selected ? "已选择" : "未选择");
                }
                swatch.setBackground(colorSwatchBackground(
                        SubtitleColorPalette.colorForIndex(index),
                        selected));
                swatch.setOnClickListener(view -> selectPresetColor(selectedIndex));
                LinearLayout.LayoutParams swatchParams = new LinearLayout.LayoutParams(
                        0, dp(48), 1f);
                swatchParams.setMargins(index == start ? 0 : dp(6), 0, 0, 0);
                row.addView(swatch, swatchParams);
            }
            colorPresetGrid.addView(row, margins(0, start == 0 ? 0 : dp(6), 0, 0));
        }
    }

    private GradientDrawable colorSwatchBackground(int color, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(7));
        int border = selected ? Color.rgb(23, 39, 31)
                : (SubtitleColorPalette.isLight(color)
                ? Color.rgb(142, 159, 148) : Color.argb(190, 255, 255, 255));
        background.setStroke(dp(selected ? 3 : 1), border);
        return background;
    }

    private void showColorPaletteDialog() {
        float[] initialHsv = new float[3];
        Color.colorToHSV(subtitleColor, initialHsv);
        int[] hsv = {
                Math.round(initialHsv[0]),
                Math.round(initialHsv[1] * 100f),
                Math.round(initialHsv[2] * 100f)
        };

        LinearLayout palette = new LinearLayout(this);
        palette.setOrientation(LinearLayout.VERTICAL);
        palette.setPadding(dp(8), dp(4), dp(8), 0);
        View preview = new View(this);
        palette.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        TextView hexValue = text("", 15, Color.rgb(23, 39, 31));
        hexValue.setGravity(Gravity.CENTER_HORIZONTAL);
        palette.addView(hexValue, margins(0, dp(10), 0, 0));

        TextView hueValue = text("", 14, Color.rgb(85, 103, 92));
        palette.addView(hueValue, margins(0, dp(14), 0, 0));
        View huePalette = new View(this);
        GradientDrawable hueGradient = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                        Color.BLUE, Color.MAGENTA, Color.RED});
        hueGradient.setCornerRadius(dp(5));
        huePalette.setBackground(hueGradient);
        palette.addView(huePalette, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10)));
        SeekBar hue = new SeekBar(this);
        hue.setMax(359);
        hue.setProgress(hsv[0]);
        palette.addView(hue);

        TextView saturationValue = text("", 14, Color.rgb(85, 103, 92));
        palette.addView(saturationValue, margins(0, dp(8), 0, 0));
        SeekBar saturation = new SeekBar(this);
        saturation.setMax(100);
        saturation.setProgress(hsv[1]);
        palette.addView(saturation);

        TextView brightnessValue = text("", 14, Color.rgb(85, 103, 92));
        palette.addView(brightnessValue, margins(0, dp(8), 0, 0));
        SeekBar brightness = new SeekBar(this);
        brightness.setMax(100);
        brightness.setProgress(hsv[2]);
        palette.addView(brightness);

        final int[] selectedColor = {subtitleColor};
        Runnable refreshPalette = () -> {
            selectedColor[0] = Color.HSVToColor(new float[]{
                    hsv[0], hsv[1] / 100f, hsv[2] / 100f});
            preview.setBackground(colorSwatchBackground(selectedColor[0], false));
            hexValue.setText(colorHex(selectedColor[0]));
            hueValue.setText("色相 " + hsv[0] + "°");
            saturationValue.setText("饱和度 " + hsv[1] + "%");
            brightnessValue.setText("明度 " + hsv[2] + "%");
        };
        SeekBar.OnSeekBarChangeListener hueListener = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                hsv[0] = progress;
                refreshPalette.run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        };
        SeekBar.OnSeekBarChangeListener saturationListener = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                hsv[1] = progress;
                refreshPalette.run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        };
        SeekBar.OnSeekBarChangeListener brightnessListener = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                hsv[2] = progress;
                refreshPalette.run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        };
        hue.setOnSeekBarChangeListener(hueListener);
        saturation.setOnSeekBarChangeListener(saturationListener);
        brightness.setOnSeekBarChangeListener(brightnessListener);
        refreshPalette.run();

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("自定义字幕颜色")
                .setView(palette)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    selectCustomColor(selectedColor[0]);
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private static String colorHex(int color) {
        return String.format(java.util.Locale.ROOT, "#%06X", color & 0x00FFFFFF);
    }

    private void refreshStyleLabels() {
        if (fontSizeValue != null) {
            fontSizeValue.setText(currentFontSize() + " sp");
        }
        if (colorValue != null) {
            colorValue.setText(customSubtitleColor
                    ? "自定义 " + colorHex(subtitleColor)
                    : SubtitleColorPalette.nameForIndex(colorIndex));
            colorValue.setTextColor(COLOR_TEXT_SECONDARY);
        }
        if (colorPreview != null) {
            colorPreview.setContentDescription("当前字幕颜色：" + colorHex(subtitleColor));
            colorPreview.setBackground(colorSwatchBackground(subtitleColor, false));
        }
        if (colorOptionsButton != null) {
            colorOptionsButton.setText(colorOptionsExpanded ? "收起" : "更改");
            colorOptionsButton.setContentDescription(colorOptionsExpanded
                    ? "收起字幕颜色选项" : "展开字幕颜色选项");
        }
        if (styleOriginalPreview != null) {
            styleOriginalPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, currentFontSize());
            styleOriginalPreview.setTextColor(subtitleColor);
            if (subtitleInput != null && subtitleInput.getText() != null
                    && !subtitleInput.getText().toString().trim().isEmpty()) {
                styleOriginalPreview.setText(subtitleInput.getText().toString().trim());
            }
        }
        if (styleTranslationPreview != null) {
            styleTranslationPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                    Math.max(14, Math.round(currentFontSize() * 0.78f)));
            styleTranslationPreview.setTextColor(Color.argb(225, Color.red(subtitleColor),
                    Color.green(subtitleColor), Color.blue(subtitleColor)));
        }
        applyPreviewTextShadow();
        refreshStylePreviewOrder(preferences.getBoolean(PREF_TRANSLATION_ON_TOP, false));
        rebuildPresetGrid();
    }

    private int currentFontSize() {
        return clamp(preferences.getInt("font_size", 26), MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP);
    }

    private boolean isTextShadowEnabled() {
        return preferences.getBoolean(PREF_TEXT_SHADOW_ENABLED, true);
    }

    private void applyPreviewTextShadow() {
        boolean enabled = isTextShadowEnabled();
        if (styleOriginalPreview != null) {
            styleOriginalPreview.setShadowLayer(enabled ? dp(4) : 0f,
                    0f, enabled ? dp(1) : 0f, enabled ? Color.BLACK : Color.TRANSPARENT);
        }
        if (styleTranslationPreview != null) {
            styleTranslationPreview.setShadowLayer(enabled ? dp(3) : 0f,
                    0f, enabled ? dp(1) : 0f, enabled ? Color.BLACK : Color.TRANSPARENT);
        }
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(cardBackground());
        return card;
    }

    private GradientDrawable cardBackground() {
        return roundedBackground(COLOR_SURFACE, 8, 1, COLOR_BORDER);
    }

    private TextView sectionTitle(String value) {
        TextView title = text(value, 17, COLOR_TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return title;
    }

    private TextView sectionDescription(String value) {
        TextView description = text(value, 13, COLOR_TEXT_SECONDARY);
        description.setLineSpacing(dp(2), 1f);
        return description;
    }

    private TextView modelStatusText(int id) {
        TextView status = text("", 13, COLOR_TEXT_SECONDARY);
        status.setId(id);
        status.setLineSpacing(dp(2), 1f);
        status.setVisibility(View.GONE);
        return status;
    }

    private ProgressBar modelDownloadProgress() {
        ProgressBar progress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setIndeterminate(true);
        progress.setProgressTintList(ColorStateList.valueOf(COLOR_ACCENT));
        progress.setIndeterminateTintList(ColorStateList.valueOf(COLOR_ACCENT));
        progress.setVisibility(View.GONE);
        return progress;
    }

    private LinearLayout.LayoutParams modelProgressMargins() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        params.setMargins(0, dp(6), 0, 0);
        return params;
    }

    private void renderModelOperationSnapshot(ModelOperationCoordinator.Snapshot snapshot) {
        if (snapshot == null || snapshot.revision <= renderedModelRevision) {
            return;
        }
        renderedModelRevision = snapshot.revision;
        renderModelActionControls(snapshot);
        renderModelStatus(asrRuntimeValue, snapshot.asrStatusText, snapshot.asrStatusColor);
        renderModelStatus(translationRuntimeValue, snapshot.translationStatusText,
                snapshot.translationStatusColor);
        if (snapshot.completionId != renderedModelCompletionId) {
            renderedModelCompletionId = snapshot.completionId;
            if (snapshot.completedOperation.isDownload()
                    || snapshot.completedOperation.isImport()) {
                refreshModels();
            }
        }
    }

    private void renderModelActionControls(ModelOperationCoordinator.Snapshot snapshot) {
        ModelOperationCoordinator.Operation active = snapshot.activeOperation;
        boolean busy = active != ModelOperationCoordinator.Operation.NONE;
        boolean recognitionProbing = active == ModelOperationCoordinator.Operation.PROBE_ASR;
        boolean translationProbing = active
                == ModelOperationCoordinator.Operation.PROBE_TRANSLATION;
        boolean asrActive = active == ModelOperationCoordinator.Operation.DOWNLOAD_ASR;
        boolean translationActive = active
                == ModelOperationCoordinator.Operation.DOWNLOAD_TRANSLATION;
        boolean asrImporting = active == ModelOperationCoordinator.Operation.IMPORT_ASR;
        boolean translationImporting = active
                == ModelOperationCoordinator.Operation.IMPORT_TRANSLATION;
        if (recognitionProbeButton != null) {
            recognitionProbeButton.setText(recognitionProbing ? "检查中…" : "检查");
            recognitionProbeButton.setEnabled(!busy);
        }
        if (translationProbeButton != null) {
            translationProbeButton.setText(translationProbing ? "检查中…" : "检查");
            translationProbeButton.setEnabled(!busy);
        }
        if (downloadRecognitionButton != null) {
            downloadRecognitionButton.setText(asrActive ? "下载中…" : "下载");
            downloadRecognitionButton.setEnabled(!busy);
        }
        if (downloadTranslationButton != null) {
            downloadTranslationButton.setText(translationActive ? "下载中…" : "下载");
            downloadTranslationButton.setEnabled(!busy);
        }
        if (importRecognitionButton != null) {
            importRecognitionButton.setText(asrImporting ? "导入中…" : "导入");
            importRecognitionButton.setEnabled(!busy);
        }
        if (importTranslationButton != null) {
            importTranslationButton.setText(translationImporting ? "导入中…" : "导入");
            importTranslationButton.setEnabled(!busy);
        }
        if (asrDownloadProgress != null) {
            boolean visible = asrActive || asrImporting;
            asrDownloadProgress.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) {
                asrDownloadProgress.setIndeterminate(snapshot.progressIndeterminate);
                if (!snapshot.progressIndeterminate) {
                    asrDownloadProgress.setProgress(snapshot.progressPercent);
                }
            }
        }
        if (translationDownloadProgress != null) {
            boolean visible = translationActive || translationImporting;
            translationDownloadProgress.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) {
                translationDownloadProgress.setIndeterminate(snapshot.progressIndeterminate);
                if (!snapshot.progressIndeterminate) {
                    translationDownloadProgress.setProgress(snapshot.progressPercent);
                }
            }
        }
    }

    private static void renderModelStatus(TextView status, String value, int color) {
        if (status == null) {
            return;
        }
        if (TextUtils.isEmpty(value)) {
            status.setText("");
            status.setVisibility(View.GONE);
            return;
        }
        status.setText(value);
        status.setTextColor(color);
        status.setVisibility(View.VISIBLE);
    }

    private View settingDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(COLOR_BORDER);
        divider.setAlpha(0.65f);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return divider;
    }

    private LinearLayout actionRow(Button... buttons) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int index = 0; index < buttons.length; index++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (index > 0) {
                params.setMarginStart(dp(8));
            }
            row.addView(buttons[index], params);
        }
        return row;
    }

    private LinearLayout trailingAction(Button button) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(button, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView text(String value, float size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private Button button(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextColor(buttonTextColors(Color.WHITE, Color.argb(150, 255, 255, 255)));
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setBackground(filledButtonBackground(COLOR_ACCENT));
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setStateListAnimator(null);
        return button;
    }

    private Drawable filledButtonBackground(int color) {
        return buttonBackground(color, Color.rgb(190, 190, 195), 0, Color.TRANSPARENT);
    }

    private Button secondaryButton(String value) {
        Button button = button(value);
        button.setTextColor(buttonTextColors(COLOR_TEXT, COLOR_TEXT_SECONDARY));
        button.setBackground(buttonBackground(COLOR_CONTROL,
                Color.rgb(235, 235, 239), 1, COLOR_BORDER));
        return button;
    }

    private Button compactButton(String value) {
        Button button = secondaryButton(value);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        return button;
    }

    private Button permissionStatusButton(String value) {
        Button button = secondaryButton(value);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setPadding(dp(16), 0, dp(16), 0);
        return button;
    }

    private Drawable buttonBackground(int color, int disabledColor,
                                      int strokeWidth, int strokeColor) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                roundedBackground(disabledColor, 8, strokeWidth, strokeColor));
        states.addState(new int[]{}, roundedBackground(color, 8, strokeWidth, strokeColor));
        GradientDrawable mask = roundedBackground(Color.WHITE, 8, 0, Color.TRANSPARENT);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(38, 0, 0, 0)),
                states, mask);
    }

    private Drawable rippleBackground(GradientDrawable content, int radiusDp, int rippleColor) {
        GradientDrawable mask = roundedBackground(Color.WHITE, radiusDp, 0, Color.TRANSPARENT);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private GradientDrawable roundedBackground(int color, int radiusDp,
                                               int strokeWidthDp, int strokeColor) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) {
            background.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return background;
    }

    private ColorStateList buttonTextColors(int enabledColor, int disabledColor) {
        return new ColorStateList(
                new int[][]{
                        new int[]{-android.R.attr.state_enabled},
                        new int[]{}
                },
                new int[]{disabledColor, enabledColor});
    }

    private LinearLayout.LayoutParams margins(int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(left, top, right, bottom);
        return params;
    }

    private LinearLayout.LayoutParams weightedMargins(float weight, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        params.setMargins(left, top, right, bottom);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static String conciseError(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message.trim();
    }

    private static String humanBytes(long bytes) {
        if (bytes < 1024L * 1024L) {
            return Math.max(0L, bytes / 1024L) + " KB";
        }
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024d * 1024d));
    }

    private abstract static class SimpleItemSelectedListener implements AdapterView.OnItemSelectedListener {
        @Override
        public void onNothingSelected(AdapterView<?> parent) {
        }
    }
}
