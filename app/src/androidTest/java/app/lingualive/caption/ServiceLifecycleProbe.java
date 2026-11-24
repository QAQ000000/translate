package app.lingualive.caption;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

import java.io.File;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Starts an installed ASR, then exercises HIDE -> SHOW while that capture drains. */
final class ServiceLifecycleProbe {
    @SuppressWarnings("deprecation")
    static void run(Context context, Bundle results) throws Exception {
        require(!SettingsBridge.getBoolean(context, AppSettings.PREF_CAPTURE_DESIRED, false)
                        && !serviceRunning(context),
                "Stop the current caption session before running this probe");
        File root = new File(context.getExternalFilesDir("models"), "asr");
        List<ModelRepository.ModelInfo> models = ModelRepository.discover(root, "asr");
        ModelRepository.ModelInfo selected = ModelRepository.findSelected(models,
                SettingsBridge.getString(context, "asr_model_id", ""));
        require(selected != null && selected.ready, "An installed selected ASR model is required");
        Intent template = new Intent(context, SubtitleOverlayService.class)
                .putExtra(SubtitleOverlayService.EXTRA_TEXT, "停止排空期间重新显示的字幕")
                .putExtra(SubtitleOverlayService.EXTRA_TRANSLATION_ENABLED, false)
                .putExtra(SubtitleOverlayService.EXTRA_AUDIO_SOURCE, "microphone")
                .putExtra(SubtitleOverlayService.EXTRA_INPUT_LANGUAGE, "ja")
                .putExtra(SubtitleOverlayService.EXTRA_ASR_MODEL_PATH,
                        selected.entryFile.getAbsolutePath())
                .putExtra(SubtitleOverlayService.EXTRA_ASR_MODEL_DIRECTORY,
                        selected.directory.getAbsolutePath())
                .putExtra(SubtitleOverlayService.EXTRA_ASR_ENGINE, selected.engine)
                .putExtra(SubtitleOverlayService.EXTRA_ASR_FORMAT, selected.format)
                .putExtra(SubtitleOverlayService.EXTRA_ASR_SOURCE_LANGUAGE, selected.sourceLanguage)
                .putStringArrayListExtra(SubtitleOverlayService.EXTRA_ASR_LANGUAGES,
                        new java.util.ArrayList<>(selected.languages));
        try {
            long generation = SettingsBridge.updateCaptureState(context, true,
                    CaptureState.RUNTIME_STARTING, "测试启动命令等待处理");
            context.startForegroundService(new Intent(template)
                    .setAction(SubtitleOverlayService.ACTION_START_CAPTURE)
                    .putExtra(SubtitleOverlayService.EXTRA_RECOGNITION_ENABLED, true)
                    .putExtra(SubtitleOverlayService.EXTRA_CAPTURE_GENERATION, generation));
            await(() -> serviceRunning(context) && !"测试启动命令等待处理".equals(
                    SettingsBridge.getString(context,
                            AppSettings.PREF_RECOGNITION_RUNTIME_MESSAGE, "")), 15_000L,
                    "Capture command did not reach the Service");
            require(!CaptureState.RUNTIME_ERROR.equals(SettingsBridge.getString(context,
                            AppSettings.PREF_RECOGNITION_RUNTIME_STATE, "")),
                    "Capture configuration failed");
            long stopGeneration = SettingsBridge.updateCaptureState(context, false,
                    CaptureState.RUNTIME_STARTING, "等待旧采集排空");
            context.startForegroundService(new Intent(template)
                    .setAction(SubtitleOverlayService.ACTION_HIDE)
                    .putExtra(SubtitleOverlayService.EXTRA_CAPTURE_GENERATION, stopGeneration));
            context.startForegroundService(new Intent(template)
                    .setAction(SubtitleOverlayService.ACTION_SHOW)
                    .putExtra(SubtitleOverlayService.EXTRA_RECOGNITION_ENABLED, false)
                    .putExtra(SubtitleOverlayService.EXTRA_CAPTURE_GENERATION, stopGeneration));
            await(() -> CaptureState.RUNTIME_STOPPED.equals(SettingsBridge.getString(context,
                    AppSettings.PREF_RECOGNITION_RUNTIME_STATE, "")), 20_000L,
                    "Old capture did not finish draining");
            // Publishing stopped precedes stopSelf in the old failing callback.
            // Let that binder command reach ActivityManager before checking survival.
            SystemClock.sleep(750L);
            require(serviceRunning(context), "Old hide completion destroyed the newly shown overlay");
            results.putBoolean("hide_show_preserved_overlay", true);
            results.putBoolean("capture_stopped",
                    !SettingsBridge.getBoolean(context, AppSettings.PREF_CAPTURE_DESIRED, true));
        } finally {
            long generation = SettingsBridge.updateCaptureState(context, false,
                    CaptureState.RUNTIME_STOPPED, "");
            context.startForegroundService(new Intent(context, SubtitleOverlayService.class)
                    .setAction(SubtitleOverlayService.ACTION_HIDE)
                    .putExtra(SubtitleOverlayService.EXTRA_CAPTURE_GENERATION, generation));
            await(() -> !serviceRunning(context), 10_000L, "Probe could not stop its preview overlay");
        }
    }

    @SuppressWarnings("deprecation")
    static boolean serviceRunning(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(100)) {
            if (SubtitleOverlayService.class.getName().equals(service.service.getClassName())) {
                return true;
            }
        }
        return false;
    }

    private static void await(BooleanSupplier condition, long timeoutMs, String failure) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (!condition.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(50L);
        }
        require(condition.getAsBoolean(), failure);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
