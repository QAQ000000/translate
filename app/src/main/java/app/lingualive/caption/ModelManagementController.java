package app.lingualive.caption;

import static app.lingualive.caption.UiFormat.conciseError;
import static app.lingualive.caption.UiFormat.humanBytes;

/** Coordinates model jobs and results; workers hold model inputs, never an Activity or a view. */
final class ModelManagementController {
    static final String BUSY_MESSAGE = "请等待当前模型操作完成";

    interface TaskRunner {
        void execute(String name, Runnable task);
    }

    private interface Task {
        String run() throws Exception;
    }

    static final class Update {
        final boolean refreshModels;

        Update(boolean refreshModels) {
            this.refreshModels = refreshModels;
        }
    }

    private final ModelManager manager;
    private final TaskRunner runner;
    private final int activeColor;
    private final int progressColor;
    private final int successColor;
    private final int failureColor;
    private long lastRevision = -1L;
    private long lastCompletion = -1L;

    ModelManagementController(ModelManager manager, int activeColor, int progressColor,
                              int successColor, int failureColor) {
        this(manager, activeColor, progressColor, successColor, failureColor,
                (name, task) -> new Thread(task, name).start());
    }

    ModelManagementController(ModelManager manager, int activeColor, int progressColor,
                              int successColor, int failureColor, TaskRunner runner) {
        this.manager = manager;
        this.activeColor = activeColor;
        this.progressColor = progressColor;
        this.successColor = successColor;
        this.failureColor = failureColor;
        this.runner = runner;
    }

    Update consume(ModelOperationCoordinator.Snapshot snapshot) {
        if (snapshot == null || snapshot.revision <= lastRevision) {
            return null;
        }
        lastRevision = snapshot.revision;
        boolean completed = snapshot.completionId != lastCompletion;
        lastCompletion = snapshot.completionId;
        return new Update(completed && (snapshot.completedOperation.isDownload()
                || snapshot.completedOperation.isImport()));
    }

    void inventoryRefreshed(ModelOperationCoordinator.Snapshot snapshot) {
        lastCompletion = snapshot.completionId;
    }

    String download(ModelCatalog.Entry entry, String source) {
        ModelOperationCoordinator.Handle handle = begin("translation".equals(entry.role)
                        ? ModelOperationCoordinator.Operation.DOWNLOAD_TRANSLATION
                        : ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                "准备下载 " + entry.directoryName + "…");
        if (handle == null) return BUSY_MESSAGE;
        return start(handle, "model-download-" + entry.id, "模型下载暂停：",
                "\n再次点击下载会继续或复用已校验文件。", () -> {
                    java.io.File installed = manager.download(entry, source,
                            (path, index, preparing, downloaded, total) -> {
                                String status = (preparing ? "正在准备 " : "正在下载 ")
                                        + entry.directoryName + "\n"
                                        + (index + 1) + "/" + entry.files.size() + " · " + path;
                                if (!preparing) {
                                    status += " · " + (total > 0
                                            ? Math.round(downloaded * 100f / total) + "%"
                                            : humanBytes(downloaded));
                                }
                                ModelOperationCoordinator.publishProgress(
                                        handle, status, progressColor, downloaded, total);
                            });
                    return installed.getName() + " 下载完成，已加入本地模型。"
                            + "\n已有版本仍保留，可在模型列表中选择新版本。";
                });
    }

    static String importStatus(boolean translation) {
        return translation ? "正在导入翻译模型目录…" : "正在导入识别模型目录…";
    }

    String importDirectory(ModelManager.ImportSource source, boolean translation) {
        ModelOperationCoordinator.Handle handle = begin(translation
                        ? ModelOperationCoordinator.Operation.IMPORT_TRANSLATION
                        : ModelOperationCoordinator.Operation.IMPORT_ASR, importStatus(translation));
        if (handle == null) return BUSY_MESSAGE;
        return start(handle, "model-directory-import", "导入目录失败：", "",
                () -> "模型目录已导入：" + manager.importDirectory(source, translation).getName());
    }

    String probeRecognition(ModelRepository.ModelInfo model, String inputLanguage,
                            String inputLanguageLabel, long cpuMask) {
        ModelOperationCoordinator.Handle handle = begin(ModelOperationCoordinator.Operation.PROBE_ASR,
                "正在准备识别模型健康检查…");
        if (handle == null) return BUSY_MESSAGE;
        if (model == null) {
            return reject(handle, "请先下载或导入可用的本地识别模型。",
                    "请先放入并选择可用的本地识别模型");
        }
        if (!ModelFiles.isSupportedAsr(model)) {
            return reject(handle, "当前识别模型引擎不受支持。", "当前识别模型引擎不受支持");
        }
        ModelOperationCoordinator.publishStatus(handle,
                "正在加载 " + model.name + " 并执行本地健康检查…", activeColor);
        return start(handle, "asr-probe", "识别引擎检查失败：", "",
                () -> manager.probeRecognition(model, inputLanguage, inputLanguageLabel, cpuMask));
    }

    String probeTranslation(ModelRepository.ModelInfo model, String inputLanguage,
                            String targetLanguage, long cpuMask) {
        ModelOperationCoordinator.Handle handle =
                begin(ModelOperationCoordinator.Operation.PROBE_TRANSLATION,
                        "正在准备翻译模型健康检查…");
        if (handle == null) return BUSY_MESSAGE;
        if (model == null) {
            return reject(handle, "请先下载或导入可用的翻译模型。", "请先放入并选择可用的翻译模型");
        }
        if (!ModelFiles.isSupportedTranslation(model)) {
            String error = "当前翻译引擎尚未实现：" + model.engine;
            return reject(handle, error, error);
        }
        ModelOperationCoordinator.publishStatus(handle,
                "正在加载 " + model.name + " 并执行一条本地翻译…", activeColor);
        return start(handle, "translation-probe", "翻译引擎检查失败：", "",
                () -> manager.probeTranslation(model, inputLanguage, targetLanguage, cpuMask));
    }

    String probeRemoteTranslation(ModelManager.RemoteProbe request) {
        ModelOperationCoordinator.Handle handle =
                begin(ModelOperationCoordinator.Operation.PROBE_TRANSLATION,
                        "正在准备翻译模型健康检查…");
        if (handle == null) return BUSY_MESSAGE;
        String error = ModelFiles.remoteTranslationConfigurationError(
                request.apiUrl, request.model, request.apiKey);
        if (error != null) return reject(handle, error, error);
        ModelOperationCoordinator.publishStatus(handle,
                "正在连接远程模型并执行流式翻译…", activeColor);
        return start(handle, "remote-translation-probe", "远程翻译检查失败：", "",
                () -> manager.probeRemoteTranslation(request));
    }

    private ModelOperationCoordinator.Handle begin(ModelOperationCoordinator.Operation operation,
                                                   String initialStatus) {
        return ModelOperationCoordinator.tryBegin(operation, initialStatus, activeColor, true);
    }

    private String reject(ModelOperationCoordinator.Handle handle, String status, String notice) {
        ModelOperationCoordinator.complete(handle, false, status, failureColor);
        return notice;
    }

    private String start(ModelOperationCoordinator.Handle handle, String name,
                         String failurePrefix, String failureSuffix, Task task) {
        try {
            runner.execute(name, () -> {
                boolean successful = false;
                String status = failurePrefix + "操作已中断";
                try {
                    status = task.run();
                    successful = true;
                } catch (Exception error) {
                    status = failurePrefix + conciseError(error) + failureSuffix;
                } finally {
                    ModelOperationCoordinator.complete(handle, successful, status,
                            successful ? successColor : failureColor);
                }
            });
            return null;
        } catch (RuntimeException error) {
            String status = failurePrefix + conciseError(error) + failureSuffix;
            ModelOperationCoordinator.complete(handle, false, status, failureColor);
            return status;
        }
    }
}
