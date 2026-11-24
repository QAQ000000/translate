package app.lingualive.caption;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Model storage and engine operations. No Activity, preferences, views or task scheduling. */
class ModelManager {
    interface CatalogSource {
        InputStream open() throws Exception;
    }

    interface ImportSource {
        String displayName() throws Exception;
        void copyTo(File staging) throws Exception;
    }

    interface DownloadProgress {
        void update(String path, int fileIndex, boolean preparing, long downloaded, long total);
    }

    static final class Inventory {
        final ModelCatalog catalog;
        final List<ModelRepository.ModelInfo> all;
        final List<ModelRepository.ModelInfo> recognition;
        final List<ModelRepository.ModelInfo> translation;
        final int fileCount;

        Inventory(ModelCatalog catalog, List<ModelRepository.ModelInfo> all,
                  List<ModelRepository.ModelInfo> recognition,
                  List<ModelRepository.ModelInfo> translation, int fileCount) {
            this.catalog = catalog;
            this.all = Collections.unmodifiableList(all);
            this.recognition = Collections.unmodifiableList(recognition);
            this.translation = Collections.unmodifiableList(translation);
            this.fileCount = fileCount;
        }
    }

    static final class RemoteProbe {
        final String apiUrl;
        final String model;
        final String apiKey;
        final RemoteApiFormat apiFormat;
        final boolean disableReasoning;
        final String inputLanguage;
        final String targetLanguage;

        RemoteProbe(String apiUrl, String model, String apiKey, RemoteApiFormat apiFormat,
                    boolean disableReasoning, String inputLanguage, String targetLanguage) {
            this.apiUrl = apiUrl;
            this.model = model;
            this.apiKey = apiKey;
            this.apiFormat = apiFormat;
            this.disableReasoning = disableReasoning;
            this.inputLanguage = inputLanguage;
            this.targetLanguage = targetLanguage;
        }
    }

    private static final String MODELSCOPE_RESOLVE =
            "https://modelscope.cn/models/%s/resolve/%s/%s";
    private static final String HUGGING_FACE_RESOLVE =
            "https://huggingface.co/%s/resolve/%s/%s";

    private final File root;
    private final CatalogSource bundledCatalog;

    static ModelManager create(Context context) {
        Context application = context.getApplicationContext();
        File root = application.getExternalFilesDir("models");
        if (root == null) {
            root = new File(application.getFilesDir(), "models");
        }
        return new ModelManager(root, () -> application.getAssets().open("model-catalog.json"));
    }

    ModelManager(File root, CatalogSource bundledCatalog) {
        this.root = root;
        this.bundledCatalog = bundledCatalog;
    }

    static ImportSource documentTree(ContentResolver resolver, Uri treeUri) {
        return new ImportSource() {
            @Override public String displayName() {
                return ModelFiles.documentDisplayName(resolver, treeUri);
            }

            @Override public void copyTo(File staging) throws Exception {
                ModelFiles.copyDocumentTree(resolver, treeUri, staging);
            }
        };
    }

    File catalogDirectory() {
        return directory("catalog");
    }

    File recognitionDirectory() {
        return directory("asr");
    }

    File translationDirectory() {
        return directory("translation");
    }

    private File directory(String name) {
        File directory = new File(root, name);
        if (!directory.exists()) {
            directory.mkdirs();
        }
        return directory;
    }

    ModelCatalog loadCatalog() {
        try (InputStream bundled = bundledCatalog.open()) {
            return ModelCatalog.load(bundled, catalogDirectory());
        } catch (Exception ignored) {
            return ModelCatalog.load(null, catalogDirectory());
        }
    }

    Inventory discover() {
        ModelCatalog catalog = loadCatalog();
        List<ModelRepository.ModelInfo> all = new ArrayList<>();
        all.addAll(ModelRepository.discover(recognitionDirectory(), "asr", catalog));
        all.addAll(ModelRepository.discover(translationDirectory(), "translation", catalog));
        List<ModelRepository.ModelInfo> recognition = new ArrayList<>();
        List<ModelRepository.ModelInfo> translation = new ArrayList<>();
        for (ModelRepository.ModelInfo model : all) {
            if (ModelProfile.isRetired(model)) {
                continue;
            }
            if (model.ready && "asr".equals(model.role) && ModelFiles.isSupportedAsr(model)) {
                recognition.add(model);
            } else if (model.ready && "translation".equals(model.role)
                    && ModelFiles.isSupportedTranslation(model)) {
                translation.add(model);
            }
        }
        return new Inventory(catalog, all, recognition, translation,
                ModelRepository.countFiles(recognitionDirectory())
                        + ModelRepository.countFiles(translationDirectory()));
    }

    File download(ModelCatalog.Entry entry, String downloadSource, DownloadProgress progress)
            throws Exception {
        File root = "translation".equals(entry.role)
                ? translationDirectory() : recognitionDirectory();
        File staging = ModelInstallation.downloadStage(root, entry);
        for (int index = 0; index < entry.files.size(); index++) {
            final int fileIndex = index;
            ModelCatalog.DownloadFile file = entry.files.get(index);
            File target = ModelInstallation.fileInStage(staging, file.path);
            if (ModelDownloader.isVerified(target, file.sha256)) {
                continue;
            }
            if (target.exists() && !target.delete()) {
                throw new IllegalStateException("无法替换校验失败的模型文件");
            }
            if (!file.content.isEmpty()) {
                if (progress != null) {
                    progress.update(file.path, fileIndex, true, fileIndex, entry.files.size());
                }
                ModelDownloader.installInlineContent(target, file.content, file.sha256);
                continue;
            }
            String modelScopeUrl = entry.modelScopeRepository.isEmpty() ? ""
                    : String.format(Locale.ROOT, MODELSCOPE_RESOLVE, entry.modelScopeRepository,
                    entry.modelScopeRevision, file.path);
            String huggingFaceUrl = entry.huggingFaceRepository.isEmpty() ? ""
                    : String.format(Locale.ROOT, HUGGING_FACE_RESOLVE, entry.huggingFaceRepository,
                    entry.huggingFaceRevision, file.path);
            ModelDownloadSource.Selection urls = file.url.isEmpty()
                    ? ModelDownloadSource.select(downloadSource, modelScopeUrl, huggingFaceUrl)
                    : ModelDownloadSource.direct(file.url);
            if (!urls.isAvailable()) {
                throw new IllegalArgumentException(
                        ModelDownloadSource.label(downloadSource) + "没有该模型的可用下载地址");
            }
            ModelDownloader.Progress bytes = progress == null ? null
                    : (downloaded, total) ->
                    progress.update(file.path, fileIndex, false, downloaded, total);
            if ("gzip".equals(file.compression)) {
                ModelDownloader.downloadGzip(target, urls.primaryUrl, urls.fallbackUrl,
                        file.archiveSha256, file.sha256, bytes);
            } else {
                ModelDownloader.download(target, urls.primaryUrl, urls.fallbackUrl, file.sha256, bytes);
            }
        }
        ModelFiles.writeRecommendedManifest(staging, entry);
        return ModelInstallation.publish(root, staging, entry.directoryName, entry.role);
    }

    File importDirectory(ImportSource source, boolean translation) throws Exception {
        String name = source.displayName();
        return ModelInstallation.importDirectory(
                translation ? translationDirectory() : recognitionDirectory(),
                name == null || name.isEmpty() ? "imported-model" : name,
                translation ? "translation" : "asr", source::copyTo);
    }

    String probeRecognition(ModelRepository.ModelInfo model, String inputLanguage,
                            String inputLanguageLabel, long cpuMask) throws Exception {
        try (SpeechRecognitionEngine engine = SpeechRecognitionEngine.open(
                model.engine, model.format, model.directory, model.entryFile, inputLanguage, cpuMask)) {
            SpeechRecognitionEngine.Probe probe = engine.probe();
            return "识别引擎可用：" + probe.modelName
                    + "\n" + probe.runtimeLabel
                    + " · 输入语言 " + inputLanguageLabel
                    + " · CPU " + CpuCoreSelection.coreList(cpuMask)
                    + " · " + probe.details;
        }
    }

    String probeTranslation(ModelRepository.ModelInfo model, String inputLanguage,
                            String targetLanguage, long cpuMask) throws Exception {
        long startedAt = SystemClock.elapsedRealtime();
        if ("bergamot".equalsIgnoreCase(model.engine)) {
            try (BergamotTranslationEngine engine =
                         new BergamotTranslationEngine(model.entryFile, cpuMask)) {
                long loadedAt = SystemClock.elapsedRealtime();
                String language = model.sourceLanguage.toLowerCase(Locale.ROOT);
                String source = language.startsWith("ja")
                        ? "リアルタイム字幕は素早く安定して翻訳されるべきです。"
                        : language.startsWith("ko") ? "실시간 자막 번역은 빠르고 안정적이어야 합니다."
                        : language.startsWith("zh") ? "实时字幕翻译应该快速而且稳定。"
                        : "Real-time subtitle translation should be fast and stable.";
                BergamotTranslationEngine.Result result = engine.translate(source);
                return translationMetrics(model.name, result.text, loadedAt - startedAt,
                        result.totalMs, result.tokens, cpuMask);
            }
        }
        if ("onnxruntime-marian".equalsIgnoreCase(model.engine)) {
            try (MarianTranslationEngine engine =
                         new MarianTranslationEngine(model.directory, cpuMask)) {
                long loadedAt = SystemClock.elapsedRealtime();
                String source = model.sourceLanguage.toLowerCase(Locale.ROOT).startsWith("zh")
                        ? "实时字幕翻译应该快速而且稳定。"
                        : "Real-time subtitle translation should be fast and stable.";
                MarianTranslationEngine.Result result = engine.translate(source);
                if (result.capHit) {
                    throw new MarianTranslationEngine.OutputTruncatedException(result.generationBudget);
                }
                return "翻译引擎可用：" + model.name
                        + "\n测试结果：" + result.text
                        + "\n加载：" + (loadedAt - startedAt) + " ms"
                        + " · 编码器：" + result.encoderMs + " ms"
                        + " · 首 token：" + result.firstDecoderMs + " ms"
                        + "\n翻译总计：" + result.totalMs + " ms"
                        + " · 输出 token：" + result.tokens + " / " + result.generationBudget
                        + "\nCPU 核心：" + CpuCoreSelection.coreList(cpuMask);
            }
        }
        try (QwenTranslationEngine engine = new QwenTranslationEngine(model.entryFile, cpuMask)) {
            long loadedAt = SystemClock.elapsedRealtime();
            String source = inputLanguage.startsWith("ja") ? "もうすぐ列車が出る。急いで！"
                    : inputLanguage.startsWith("ko") ? "곧 기차가 출발합니다. 서두르세요!"
                    : inputLanguage.startsWith("zh") ? "实时字幕翻译应该快速而且稳定。"
                    : "Real-time subtitle translation should be fast and stable.";
            QwenTranslationEngine.Result result = engine.translateWithMetrics(source, targetLanguage);
            return translationMetrics(model.name, result.text, loadedAt - startedAt,
                    result.totalMs, result.tokens, cpuMask);
        }
    }

    private static String translationMetrics(String name, String text, long loadMs, long totalMs,
                                             int tokens, long cpuMask) {
        float tokensPerSecond = totalMs <= 0 ? 0f : tokens * 1000f / totalMs;
        return "翻译引擎可用：" + name
                + "\n测试结果：" + text
                + "\n加载：" + loadMs + " ms · 翻译总计：" + totalMs + " ms"
                + "\n输出 token：" + tokens + " · "
                + String.format(Locale.ROOT, "%.1f token/s", tokensPerSecond)
                + "\nCPU 核心：" + CpuCoreSelection.coreList(cpuMask);
    }

    String probeRemoteTranslation(RemoteProbe request) throws Exception {
        long startedAt = SystemClock.elapsedRealtime();
        try (RemoteTranslationEngine engine = new RemoteTranslationEngine(
                request.apiUrl, request.model, request.apiKey, request.apiFormat,
                request.disableReasoning)) {
            String source = "ja".equals(request.inputLanguage)
                    ? "リアルタイム字幕は素早く安定して翻訳されるべきです。"
                    : "Real-time subtitles should be translated quickly and reliably.";
            String result = engine.translate(
                    source, request.inputLanguage, request.targetLanguage, null);
            long totalMs = SystemClock.elapsedRealtime() - startedAt;
            if (result.isEmpty()) {
                throw new IllegalStateException("远程模型返回了空结果");
            }
            return "远程翻译可用：" + request.model
                    + "\n测试结果：" + result + "\n总延迟：" + totalMs + " ms";
        }
    }
}
