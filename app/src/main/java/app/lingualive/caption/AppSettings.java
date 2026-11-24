package app.lingualive.caption;

/** Persistent settings shared by the UI, capture process and boot receiver. */
final class AppSettings {
    static final String PREFS = "subtitle_settings";
    static final String PREF_ASR_MODEL = "asr_model_id";
    static final String PREF_TRANSLATION_MODEL = "translation_model_id";
    static final String REMOTE_TRANSLATION_MODEL_ID = "remote_anthropic";
    static final String OPENAI_TRANSLATION_MODEL_ID = "remote_openai_responses";
    static final String PREF_REMOTE_TRANSLATION_API_URL = "remote_translation_api_url";
    static final String PREF_REMOTE_TRANSLATION_MODEL = "remote_translation_model";
    static final String PREF_REMOTE_TRANSLATION_API_KEY = "remote_translation_api_key";
    static final String PREF_REMOTE_TRANSLATION_DISABLE_REASONING =
            "remote_translation_disable_reasoning";
    static final String LEGACY_REMOTE_TRANSLATION_API_FORMAT = "remote_translation_api_format";
    static final String DEFAULT_REMOTE_TRANSLATION_API_URL =
            "https://api.deepseek.com/anthropic/v1/messages";
    static final String DEFAULT_REMOTE_TRANSLATION_MODEL = "deepseek-v4-flash";
    static final String PREF_OPENAI_TRANSLATION_BASE_URL = "openai_translation_base_url";
    static final String PREF_OPENAI_TRANSLATION_MODEL = "openai_translation_model";
    static final String PREF_OPENAI_TRANSLATION_API_KEY = "openai_translation_api_key";
    static final String PREF_OPENAI_TRANSLATION_DISABLE_REASONING =
            "openai_translation_disable_reasoning";
    static final String DEFAULT_OPENAI_TRANSLATION_BASE_URL = "https://api.deepseek.com";
    static final String DEFAULT_OPENAI_TRANSLATION_MODEL = "deepseek-flash";
    static final String PREF_TRANSLATION_ENABLED = "translation_enabled";
    static final String PREF_INPUT_LANGUAGE = "input_language";
    static final String PREF_TARGET_LANGUAGE = "target_language";
    static final String PREF_AUDIO_SOURCE = "audio_source";
    static final String PREF_MODEL_DOWNLOAD_SOURCE = "model_download_source";
    static final String PREF_CAPTURE_DESIRED = "desired_capture_enabled";
    static final String PREF_MICROPHONE_PERMISSION_REQUESTED = "microphone_permission_requested";
    static final String PREF_NOTIFICATION_PERMISSION_REQUESTED =
            "notification_permission_requested";
    static final String PREF_RECOGNITION_RUNTIME_STATE = "recognition_runtime_state";
    static final String PREF_RECOGNITION_RUNTIME_MESSAGE = "recognition_runtime_message";
    static final String PREF_CAPTURE_GENERATION = "capture_generation";
    static final String PREF_TRANSLATION_ON_TOP = "translation_on_top";
    static final String PREF_TEXT_SHADOW_ENABLED = "text_shadow_enabled";
    static final String PREF_DIAGNOSTIC_LOG_ENABLED = "diagnostic_log_enabled";
    static final String PREF_DIAGNOSTIC_LOG_STATUS = "diagnostic_log_status";
    static final String PREF_DIAGNOSTIC_LOG_MESSAGE = "diagnostic_log_message";
    static final String PREF_DIAGNOSTIC_LOG_PATH = "diagnostic_log_path";
    static final String PREF_DIAGNOSTIC_LOG_URI = "diagnostic_log_uri";
    static final String PREF_DIAGNOSTIC_ASR_LOG_PATH = "diagnostic_asr_log_path";
    static final String PREF_DIAGNOSTIC_ASR_LOG_URI = "diagnostic_asr_log_uri";
    static final String PREF_DIAGNOSTIC_TRANSLATION_LOG_PATH = "diagnostic_translation_log_path";
    static final String PREF_DIAGNOSTIC_TRANSLATION_LOG_URI = "diagnostic_translation_log_uri";
    static final String PREF_DIAGNOSTIC_LOG_SESSION = "diagnostic_log_session_files";
    static final String PREF_FONT_SIZE = "font_size";
    static final int MIN_FONT_SIZE_SP = 18;
    static final int MAX_FONT_SIZE_SP = 42;
    static final String PREF_LOCKED = "locked";
    static final String PREF_AUTO_SHOW_OVERLAY = "auto_show_overlay";
    static final String PREF_PREVIEW_TEXT = "preview_text";
    static final String PREF_OVERLAY_X = "overlay_x";
    static final String PREF_OVERLAY_Y = "overlay_y";
    static final String PREF_OVERLAY_WIDTH = "overlay_width";
    static final String PREF_OVERLAY_HEIGHT = "overlay_height";
    static final String AUDIO_MICROPHONE = "microphone";
    static final String AUDIO_INTERNAL = "internal";

    static int clampSubtitleFontSize(int size) {
        return Math.max(MIN_FONT_SIZE_SP, Math.min(MAX_FONT_SIZE_SP, size));
    }

    private AppSettings() {
    }
}
