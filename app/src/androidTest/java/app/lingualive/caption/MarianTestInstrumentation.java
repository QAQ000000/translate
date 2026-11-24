package app.lingualive.caption;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Loads the real on-device Marian model and reports a non-empty long-caption translation. */
public final class MarianTestInstrumentation extends Instrumentation {
    private Bundle arguments;

    @Override
    public void onCreate(Bundle arguments) {
        this.arguments = arguments;
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        Bundle resultBundle = new Bundle();
        try {
            Context target = getTargetContext();
            if (arguments != null && "settings_contract".equals(arguments.getString("mode"))) {
                SettingsContractProbe.run(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "model_import".equals(arguments.getString("mode"))) {
                runModelImportProbe(target, arguments, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "service_lifecycle".equals(arguments.getString("mode"))) {
                ServiceLifecycleProbe.run(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "online_finish".equals(arguments.getString("mode"))) {
                runOnlineFinishProbe(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "diagnostic_snapshot".equals(arguments.getString("mode"))) {
                runDiagnosticSnapshotProbe(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "overlay_regression".equals(arguments.getString("mode"))) {
                AtomicReference<Throwable> failure = new AtomicReference<>();
                runOnMainSync(() -> {
                    try {
                        OverlayRegressionProbe.run(target, resultBundle);
                    } catch (Throwable error) {
                        failure.set(error);
                    }
                });
                if (failure.get() != null) {
                    Throwable cause = failure.get();
                    while (cause.getCause() != null) {
                        cause = cause.getCause();
                    }
                    throw new AssertionError("Overlay regression failed: " + cause, failure.get());
                }
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null
                    && "translation_benchmark".equals(arguments.getString("mode"))) {
                TranslationBenchmarkProbe.run(target, arguments, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "settings".equals(arguments.getString("mode"))) {
                runSettingsProbe(target, arguments, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "vad".equals(arguments.getString("mode"))) {
                runVadProbe(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "bergamot".equals(arguments.getString("mode"))) {
                runBergamotProbe(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "marian".equals(arguments.getString("mode"))) {
                runMarianProbe(target, arguments, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null
                    && "bergamot_controller".equals(arguments.getString("mode"))) {
                runBergamotControllerProbe(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null
                    && "bergamot_pipeline".equals(arguments.getString("mode"))) {
                runBergamotPipelineProbe(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null && "hy_mt".equals(arguments.getString("mode"))) {
                runHyMtProbe(target, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null
                    && "hy_mt_benchmark".equals(arguments.getString("mode"))) {
                HyMtBenchmarkProbe.run(target, arguments, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null
                    && "online_asr_benchmark".equals(arguments.getString("mode"))) {
                OnlineAsrBenchmarkProbe.run(target, arguments, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            if (arguments != null
                    && "offline_asr_benchmark".equals(arguments.getString("mode"))) {
                OfflineAsrBenchmarkProbe.run(target, arguments, resultBundle);
                finish(Activity.RESULT_OK, resultBundle);
                return;
            }
            File modelDirectory = new File(target.getExternalFilesDir(null),
                    "models/translation/OPUS-MT-en-zh");
            String source = "This is a long rolling recognition result from a foreign video, "
                    + "and it should show actual Chinese translation instead of only saying ready.";

            try (MarianTranslationEngine engine = new MarianTranslationEngine(modelDirectory)) {
                MarianTranslationEngine.Result result = engine.translate(source);
                if (result.capHit) {
                    throw new AssertionError("Marian reached generation cap without EOS");
                }
                if (result.text == null || result.text.trim().isEmpty()) {
                    throw new AssertionError("Marian returned an empty translation");
                }
                if (!TranslationResultGate.matches(7L, 7L, source, source)) {
                    throw new AssertionError("Full recognition source was rejected by the result gate");
                }
                if (TranslationResultGate.matches(6L, 7L, source, source)) {
                    throw new AssertionError("Stale controller generation was accepted");
                }
                resultBundle.putString("translation", result.text);
                resultBundle.putLong("encoder_ms", result.encoderMs);
                resultBundle.putLong("first_decoder_ms", result.firstDecoderMs);
                resultBundle.putLong("decoder_ms", result.decoderMs);
                resultBundle.putLong("total_ms", result.totalMs);
                resultBundle.putInt("tokens", result.tokens);
            }
            finish(Activity.RESULT_OK, resultBundle);
        } catch (Throwable error) {
            resultBundle.putString("error", error.toString());
            finish(Activity.RESULT_CANCELED, resultBundle);
        }
    }

    private static void runModelImportProbe(Context target, Bundle args, Bundle results)
            throws Exception {
        String expectedName = args.getString("expected_name", "");
        String tree = args.getString("tree_uri", "");
        if (expectedName.isEmpty() || tree.isEmpty()) {
            throw new IllegalArgumentException("Pass an authorized tree_uri and expected_name");
        }
        ModelManager manager = ModelManager.create(target);
        android.net.Uri treeUri = android.net.Uri.parse(tree);
        ModelManager.ImportSource source = ModelManager.documentTree(
                target.getContentResolver(), treeUri);
        String actualName = source.displayName();
        if (!expectedName.equals(actualName)) {
            throw new AssertionError("Selected directory name was lost: " + actualName);
        }
        if (new File(manager.translationDirectory(), expectedName).exists()) {
            throw new AssertionError("Use a test directory that has not already been imported");
        }
        File imported = manager.importDirectory(source, true);
        if (!expectedName.equals(imported.getName())) {
            throw new AssertionError("Published directory name was changed");
        }
        results.putString("imported_directory", imported.getAbsolutePath());
        results.putInt("model_import_checks", 2);
        for (android.content.UriPermission permission
                : target.getContentResolver().getPersistedUriPermissions()) {
            if (treeUri.equals(permission.getUri())) {
                int flags = (permission.isReadPermission()
                        ? android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION : 0)
                        | (permission.isWritePermission()
                        ? android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
                target.getContentResolver().releasePersistableUriPermission(treeUri, flags);
            }
        }
    }

    private static void runDiagnosticSnapshotProbe(Context target, Bundle results) throws Exception {
        if (ServiceLifecycleProbe.serviceRunning(target)) {
            throw new AssertionError("Stop the caption service before testing stopped-session sharing");
        }
        String before = SettingsBridge.getString(target, "diagnostic_log_session_files", "");
        org.json.JSONObject session = new org.json.JSONObject(before);
        String sessionName = session.getString("name");
        int expectedParts = session.getJSONArray("files").length();
        if (expectedParts < 3) {
            throw new AssertionError("A completed diagnostic session is required");
        }
        CountDownLatch ready = new CountDownLatch(1);
        AtomicReference<Bundle> result = new AtomicReference<>();
        android.os.ResultReceiver receiver = new android.os.ResultReceiver(
                new android.os.Handler(android.os.Looper.getMainLooper())) {
            @Override
            protected void onReceiveResult(int code, Bundle data) {
                if (code == DiagnosticLogCapture.SNAPSHOT_READY) {
                    result.set(data);
                }
                ready.countDown();
            }
        };
        // The caption process does not load instrumentation-only classes.
        android.os.ResultReceiver transportedReceiver;
        android.os.Parcel parcel = android.os.Parcel.obtain();
        try {
            receiver.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            transportedReceiver = android.os.ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
        android.net.Uri snapshot = null;
        try {
            target.startForegroundService(new android.content.Intent(
                    target, SubtitleOverlayService.class)
                    .setAction(DiagnosticLogCapture.ACTION_SHARE_SNAPSHOT)
                    .putExtra(DiagnosticLogCapture.EXTRA_SNAPSHOT_RECEIVER, transportedReceiver));
            if (!ready.await(15, TimeUnit.SECONDS) || result.get() == null) {
                throw new AssertionError("Stopped-session snapshot was not published");
            }
            ArrayList<android.net.Uri> uris = result.get().getParcelableArrayList(
                    DiagnosticLogCapture.EXTRA_SNAPSHOT_URIS);
            if (uris == null || uris.size() != 1) {
                throw new AssertionError("Expected one fixed ZIP snapshot");
            }
            snapshot = uris.get(0);
            int parts = 0;
            try (java.util.zip.ZipInputStream input = new java.util.zip.ZipInputStream(
                    target.getContentResolver().openInputStream(snapshot))) {
                java.util.zip.ZipEntry entry;
                byte[] buffer = new byte[8192];
                while ((entry = input.getNextEntry()) != null) {
                    if (!sessionName.equals(DiagnosticLogSession.sessionName(entry.getName()))) {
                        throw new AssertionError("Snapshot mixed different log sessions");
                    }
                    while (input.read(buffer) != -1) {
                        // Validate every entry, including ZIP CRC, without exposing log contents.
                    }
                    parts++;
                }
            }
            if (parts != expectedParts || !before.equals(SettingsBridge.getString(
                    target, "diagnostic_log_session_files", ""))) {
                throw new AssertionError("Sharing omitted parts or replaced the stopped session");
            }
            results.putInt("snapshot_parts", parts);
            results.putBoolean("stopped_session_preserved", true);
        } finally {
            target.stopService(new android.content.Intent(target, SubtitleOverlayService.class));
            if (snapshot != null) {
                // Only this probe's newly created archive; source logs remain available.
                target.getContentResolver().delete(snapshot, null, null);
            }
        }
    }

    private static void runOnlineFinishProbe(Context target, Bundle results) throws Exception {
        ModelRepository.ModelInfo online = null;
        for (ModelRepository.ModelInfo model : ModelRepository.discover(
                new File(target.getExternalFilesDir("models"), "asr"), "asr")) {
            if (model.ready && "sherpa-onnx".equals(model.engine)
                    && "online-transducer".equals(model.format)) {
                online = model;
                break;
            }
        }
        if (online == null) {
            throw new AssertionError("An installed online Zipformer model is required");
        }
        int decodeSteps = 0;
        try (OnlineZipformerEngine engine = new OnlineZipformerEngine(
                online.directory, online.entryFile,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, online.engine))) {
            for (int count : new int[]{17, 1599, 3207}) {
                engine.acceptAudio(new short[count], count);
                StreamingSpeechRecognitionEngine.Update finished = engine.finishInput();
                if (finished.endpointReason != EndpointReason.STOP || finished.decodeSteps <= 0) {
                    throw new AssertionError("Native finish did not drain right context");
                }
                decodeSteps += finished.decodeSteps;
                if (engine.finishInput().decodeSteps != 0) {
                    throw new AssertionError("Repeated finish appended more padding");
                }
                engine.resetStream();
            }
            engine.transcribe(new short[1600], 1600);
        }
        results.putInt("sample_offsets", 3);
        results.putInt("native_decode_steps", decodeSteps);
    }

    private static void runSettingsProbe(Context target, Bundle arguments,
                                         Bundle resultBundle) {
        SharedPreferences preferences = target.getSharedPreferences(
                AppSettings.PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        if (arguments.containsKey("translation_enabled")) {
            editor.putBoolean("translation_enabled",
                    strictBoolean(arguments, "translation_enabled"));
        }
        boolean hasRecognitionSetting = arguments.containsKey("recognition_enabled");
        boolean recognitionSetting = hasRecognitionSetting
                && strictBoolean(arguments, "recognition_enabled");
        if (arguments.containsKey("audio_source")) {
            String audioSource = arguments.getString("audio_source", "").trim();
            if (!"microphone".equals(audioSource) && !"internal".equals(audioSource)) {
                throw new IllegalArgumentException(
                        "audio_source must be microphone or internal");
            }
            editor.putString("audio_source", audioSource);
        }
        if (!editor.commit()) {
            throw new IllegalStateException("Unable to persist application settings");
        }
        if (hasRecognitionSetting) {
            SettingsBridge.updateCaptureState(target, recognitionSetting,
                    recognitionSetting ? CaptureState.RUNTIME_STARTING : CaptureState.RUNTIME_STOPPED,
                    recognitionSetting ? "测试探针请求启动" : "");
        }
        resultBundle.putBoolean("translation_enabled",
                preferences.getBoolean("translation_enabled", false));
        resultBundle.putBoolean("recognition_enabled",
                preferences.getBoolean(AppSettings.PREF_CAPTURE_DESIRED, false));
        resultBundle.putLong("capture_generation",
                preferences.getLong(AppSettings.PREF_CAPTURE_GENERATION, 0L));
        resultBundle.putString("audio_source",
                preferences.getString("audio_source", "microphone"));
    }

    private static boolean strictBoolean(Bundle arguments, String name) {
        String value = arguments.getString(name, "").trim();
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new IllegalArgumentException(name + " must be true or false");
    }

    private static void runVadProbe(Context target, Bundle resultBundle) throws Exception {
        short[] silence = new short[1600];
        float probability;
        long started = android.os.SystemClock.elapsedRealtimeNanos();
        try (SileroVadEngine engine = new SileroVadEngine(target)) {
            probability = engine.observe(silence, silence.length);
            for (int index = 0; index < 9; index++) {
                probability = engine.observe(silence, silence.length);
            }
        }
        long totalMs = (android.os.SystemClock.elapsedRealtimeNanos() - started) / 1_000_000L;
        if (!Float.isFinite(probability) || probability < 0f || probability > 1f) {
            throw new AssertionError("Silero returned an invalid probability: " + probability);
        }
        resultBundle.putFloat("silence_probability", probability);
        resultBundle.putLong("load_and_30_chunks_ms", totalMs);
    }

    private static void runBergamotProbe(Context target, Bundle resultBundle) throws Exception {
        File modelDirectory = new File(target.getExternalFilesDir(null),
                "models/translation/Bergamot-en-zh");
        File configFile = new File(modelDirectory, "config.yml");
        String[] samples = new String[]{
                "The train will leave soon, so hurry up.",
                "It is okay. I will stay here with you.",
                "If you open this door, you cannot come back.",
                "Do you really remember what happened yesterday?",
                "Be quiet. Someone is approaching.",
                "Go ahead. I will catch up with you later.",
                "I cannot believe that story.",
                "Wait here and he will certainly come."
        };
        long started = android.os.SystemClock.elapsedRealtime();
        try (BergamotTranslationEngine engine = new BergamotTranslationEngine(configFile)) {
            long loadedAt = android.os.SystemClock.elapsedRealtime();
            engine.translate(samples[0]);
            long totalMs = 0L;
            int tokens = 0;
            String lastTranslation = "";
            for (String sample : samples) {
                BergamotTranslationEngine.Result result = engine.translate(sample);
                if (result.text.isEmpty()) {
                    throw new AssertionError("Bergamot returned an empty translation");
                }
                totalMs += result.totalMs;
                tokens += result.tokens;
                lastTranslation = result.text;
            }
            resultBundle.putLong("load_ms", loadedAt - started);
            resultBundle.putInt("samples", samples.length);
            resultBundle.putInt("tokens", tokens);
            resultBundle.putLong("translation_ms", totalMs);
            resultBundle.putFloat("tokens_per_second", totalMs <= 0 ? 0f
                    : tokens * 1000f / totalMs);
            resultBundle.putString("last_translation", lastTranslation);
        }
    }

    private static void runMarianProbe(Context target, Bundle arguments,
                                       Bundle resultBundle) throws Exception {
        String modelId = arguments.getString("model_id", "OPUS-MT-en-zh").trim();
        if (!modelId.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("Invalid Marian model_id");
        }
        File modelDirectory = new File(target.getExternalFilesDir(null),
                "models/translation/" + modelId);
        String language = arguments.getString("source_language", "en").trim();
        String[] samples;
        String corpusName = arguments.getString("corpus", "").trim();
        if (!corpusName.isEmpty()) {
            samples = readTranslationCorpus(target, corpusName);
        } else if ("ja".equals(language)) {
            samples = new String[]{
                    "もうすぐ列車が出る。急いで！",
                    "大丈夫、私がそばにいる。",
                    "この扉を開けたら、もう戻れない。",
                    "昨日のこと、本当に覚えていないの？",
                    "静かにして。誰かが近づいてくる。",
                    "先に行って。あとで必ず追いつく。",
                    "そんな話、信じられるわけがない。",
                    "ここで待っていれば、彼はきっと来る。"
            };
        } else if ("ko".equals(language)) {
            samples = new String[]{
                    "곧 기차가 출발해. 서둘러!",
                    "괜찮아, 내가 곁에 있을게.",
                    "이 문을 열면 다시는 돌아갈 수 없어.",
                    "어제 일을 정말 기억하지 못하는 거야?",
                    "조용히 해. 누군가 다가오고 있어.",
                    "먼저 가. 나중에 꼭 따라갈게.",
                    "그런 말을 내가 믿을 것 같아?",
                    "여기서 기다리면 그는 반드시 올 거야."
            };
        } else if ("en".equals(language)) {
            samples = new String[]{
                "The train will leave soon, so hurry up.",
                "It is okay. I will stay here with you.",
                "If you open this door, you cannot come back.",
                "Do you really remember what happened yesterday?",
                "Be quiet. Someone is approaching.",
                "Go ahead. I will catch up with you later.",
                "I cannot believe that story.",
                "Wait here and he will certainly come."
            };
        } else {
            throw new IllegalArgumentException("Unsupported Marian source_language: " + language);
        }
        long started = android.os.SystemClock.elapsedRealtime();
        try (MarianTranslationEngine engine = new MarianTranslationEngine(modelDirectory)) {
            long loadedAt = android.os.SystemClock.elapsedRealtime();
            engine.translate(samples[0]);
            long totalMs = 0L;
            long encoderMs = 0L;
            long firstTokenMs = 0L;
            long decoderMs = 0L;
            int tokens = 0;
            int capHits = 0;
            int generationBudget = 0;
            String lastTranslation = "";
            StringBuilder translations = new StringBuilder();
            List<Long> sampleTotalMs = new ArrayList<>();
            for (String sample : samples) {
                MarianTranslationEngine.Result result = engine.translate(sample);
                if (result.capHit) {
                    capHits++;
                }
                if (result.text.isEmpty()) {
                    throw new AssertionError("Marian returned an empty translation");
                }
                totalMs += result.totalMs;
                encoderMs += result.encoderMs;
                firstTokenMs += result.firstDecoderMs;
                decoderMs += result.decoderMs;
                tokens += result.tokens;
                generationBudget = result.generationBudget;
                sampleTotalMs.add(result.totalMs);
                lastTranslation = result.text;
                if (translations.length() > 0) {
                    translations.append('\n');
                }
                translations.append(result.text);
            }
            resultBundle.putLong("load_ms", loadedAt - started);
            resultBundle.putInt("samples", samples.length);
            resultBundle.putInt("tokens", tokens);
            resultBundle.putLong("translation_ms", totalMs);
            resultBundle.putLong("mean_encoder_ms", encoderMs / samples.length);
            resultBundle.putLong("mean_first_token_ms", firstTokenMs / samples.length);
            resultBundle.putFloat("decoder_tokens_per_second", decoderMs <= 0 ? 0f
                    : tokens * 1000f / decoderMs);
            Collections.sort(sampleTotalMs);
            resultBundle.putLong("p50_total_ms", percentile(sampleTotalMs, 0.50));
            resultBundle.putLong("p95_total_ms", percentile(sampleTotalMs, 0.95));
            resultBundle.putLong("maximum_total_ms",
                    sampleTotalMs.get(sampleTotalMs.size() - 1));
            resultBundle.putInt("generation_budget", generationBudget);
            resultBundle.putInt("cap_hits", capHits);
            resultBundle.putString("model_id", modelId);
            resultBundle.putString("source_language", language);
            resultBundle.putString("translations", translations.toString());
            resultBundle.putString("last_translation", lastTranslation);
            if (capHits > 0) {
                throw new AssertionError("Marian reached generation cap without EOS");
            }
        }
    }

    private static long percentile(List<Long> sorted, double quantile) {
        int index = Math.max(0, Math.min(sorted.size() - 1,
                (int) Math.ceil(quantile * sorted.size()) - 1));
        return sorted.get(index);
    }

    private static String[] readTranslationCorpus(Context target, String corpusName)
            throws Exception {
        if (!corpusName.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("Invalid translation corpus name");
        }
        File root = new File(target.getExternalFilesDir(null), "benchmarks/input")
                .getCanonicalFile();
        File corpus = new File(root, corpusName).getCanonicalFile();
        if (!corpus.getPath().startsWith(root.getPath() + File.separator)
                || !corpus.isFile() || corpus.length() <= 0L) {
            throw new IllegalArgumentException("Translation corpus is missing: " + corpusName);
        }
        List<String> values = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(corpus), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty() || line.startsWith("#") || line.startsWith("id\t")) {
                    continue;
                }
                String[] columns = line.split("\t", -1);
                if (columns.length < 2 || columns[1].trim().isEmpty()) {
                    throw new IllegalArgumentException("Invalid translation corpus row");
                }
                values.add(columns[1].trim());
            }
        }
        if (values.isEmpty()) {
            throw new IllegalArgumentException("Translation corpus contains no samples");
        }
        return values.toArray(new String[0]);
    }

    private static void runBergamotControllerProbe(Context target,
                                                    Bundle resultBundle) throws Exception {
        File modelDirectory = new File(target.getExternalFilesDir(null),
                "models/translation/Bergamot-en-zh");
        File configFile = new File(modelDirectory, "config.yml");
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch translated = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>("");
        AtomicReference<String> error = new AtomicReference<>("");
        long started = android.os.SystemClock.elapsedRealtime();
        try (RealtimeTranslationController controller =
                     new RealtimeTranslationController(modelDirectory, configFile,
                             "bergamot", "zh-CN", "zh-CN",
                             new RealtimeTranslationController.Listener() {
                                 @Override
                                 public void onStatus(String status) {
                                     if ("翻译就绪".equals(status)) {
                                         ready.countDown();
                                     }
                                 }

                                 @Override
                                 public void onTranslation(String source, String translation) {
                                     result.set(translation);
                                     translated.countDown();
                                 }

                                 @Override
                                 public void onError(String message) {
                                     error.set(message);
                                     ready.countDown();
                                     translated.countDown();
                                 }
                             })) {
            controller.start();
            if (!ready.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Bergamot controller did not become ready");
            }
            if (!error.get().isEmpty()) {
                throw new AssertionError(error.get());
            }
            long readyAt = android.os.SystemClock.elapsedRealtime();
            controller.submit("Real-time subtitles should update quickly.");
            if (!translated.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Bergamot controller did not return a translation");
            }
            if (!error.get().isEmpty() || result.get().trim().isEmpty()) {
                throw new AssertionError(error.get().isEmpty()
                        ? "Bergamot controller returned an empty translation" : error.get());
            }
            resultBundle.putLong("ready_ms", readyAt - started);
            resultBundle.putLong("callback_ms",
                    android.os.SystemClock.elapsedRealtime() - readyAt);
            resultBundle.putString("translation", result.get());
        }
    }

    private static void runBergamotPipelineProbe(Context target,
                                                  Bundle resultBundle) throws Exception {
        runPipelineDirection(target, resultBundle, "ja",
                "Bergamot-ja-en-zh", "もうすぐ列車が出る。急いで！");
        runPipelineDirection(target, resultBundle, "ko",
                "Bergamot-ko-en-zh", "곧 기차가 출발합니다. 서두르세요!");
    }

    private static void runPipelineDirection(Context target, Bundle resultBundle,
                                             String key, String modelId,
                                             String source) throws Exception {
        File modelDirectory = new File(target.getExternalFilesDir(null),
                "models/translation/" + modelId);
        File configFile = new File(modelDirectory, "stage1/config.yml");
        long started = android.os.SystemClock.elapsedRealtime();
        try (BergamotTranslationEngine engine = new BergamotTranslationEngine(configFile)) {
            long loadedAt = android.os.SystemClock.elapsedRealtime();
            engine.translate(source);
            BergamotTranslationEngine.Result result = engine.translate(source);
            if (result.text.isEmpty()) {
                throw new AssertionError(modelId + " returned an empty translation");
            }
            resultBundle.putLong(key + "_load_ms", loadedAt - started);
            resultBundle.putLong(key + "_translation_ms", result.totalMs);
            resultBundle.putInt(key + "_tokens", result.tokens);
            resultBundle.putFloat(key + "_tokens_per_second",
                    result.totalMs <= 0 ? 0f : result.tokens * 1000f / result.totalMs);
            resultBundle.putString(key + "_translation", result.text);
        }
    }

    private static void runHyMtProbe(Context target, Bundle resultBundle) throws Exception {
        File modelFile = new File(target.getExternalFilesDir(null),
                "models/translation/Hy-MT1.5-1.8B-1.25bit/Hy-MT1.5-1.8B-1.25bit.gguf");
        long started = android.os.SystemClock.elapsedRealtime();
        try (QwenTranslationEngine engine = new QwenTranslationEngine(modelFile)) {
            if (engine.supportsContext()) {
                throw new AssertionError("HY-MT must translate the current caption without context labels");
            }
            resultBundle.putLong("load_ms",
                    android.os.SystemClock.elapsedRealtime() - started);
            runHyMtDirection(resultBundle, engine, "ja",
                    "もうすぐ列車が出る。急いで！");
            runHyMtDirection(resultBundle, engine, "ko",
                    "곧 기차가 출발합니다. 서두르세요!");
        }
    }

    private static void runHyMtDirection(Bundle resultBundle, QwenTranslationEngine engine,
                                         String key, String source) {
        QwenTranslationEngine.Result result = engine.translateWithMetrics(source, "zh-CN");
        if (result.text.isEmpty()) {
            throw new AssertionError("HY-MT " + key + " returned an empty translation");
        }
        resultBundle.putLong(key + "_translation_ms", result.totalMs);
        resultBundle.putLong(key + "_prompt_ms", result.promptMs);
        resultBundle.putLong(key + "_decode_ms", result.decodeMs);
        resultBundle.putInt(key + "_tokens", result.tokens);
        resultBundle.putFloat(key + "_tokens_per_second",
                result.totalMs <= 0 ? 0f : result.tokens * 1000f / result.totalMs);
        resultBundle.putFloat(key + "_decode_tokens_per_second",
                result.decodeMs <= 0 ? 0f : result.tokens * 1000f / result.decodeMs);
        resultBundle.putString(key + "_translation", result.text);
    }
}
