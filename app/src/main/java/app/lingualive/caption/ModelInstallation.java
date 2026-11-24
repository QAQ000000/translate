package app.lingualive.caption;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/** Stages installations on the destination filesystem, outside model discovery. */
final class ModelInstallation {
    interface DirectoryCopier {
        void copyTo(File staging) throws Exception;
    }

    private ModelInstallation() {
    }

    static File downloadStage(File root, ModelCatalog.Entry entry) throws Exception {
        ensureRoot(root);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        String[] identity = {entry.id, entry.role, entry.directoryName, entry.version,
                entry.engine, entry.format, entry.entry, entry.modelScopeRepository,
                entry.modelScopeRevision, entry.huggingFaceRepository, entry.huggingFaceRevision};
        for (String value : identity) {
            addIdentity(digest, value);
        }
        for (ModelCatalog.DownloadFile file : entry.files) {
            addIdentity(digest, file.path);
            addIdentity(digest, file.sha256);
            addIdentity(digest, file.url);
            addIdentity(digest, file.compression);
            addIdentity(digest, file.archiveSha256);
            addIdentity(digest, file.content);
        }
        StringBuilder key = new StringBuilder();
        for (byte item : digest.digest()) {
            key.append(String.format(Locale.ROOT, "%02x", item & 0xff));
        }
        File stage = new File(root, ".download-" + key);
        requireStage(root, stage);
        if (!stage.isDirectory() && !stage.mkdir()) {
            throw new IOException("无法创建模型下载暂存目录");
        }
        return stage;
    }

    private static void addIdentity(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
        digest.update((byte) ':');
        digest.update(bytes);
    }

    static File importDirectory(File root, String name, String role, DirectoryCopier copier)
            throws Exception {
        ensureRoot(root);
        File stage = Files.createTempDirectory(root.toPath(), ".import-").toFile();
        try {
            copier.copyTo(stage);
            return publish(root, stage, name, role);
        } finally {
            // After publication the stage no longer exists. A failed copy owns only this stage.
            removeStage(root, stage);
        }
    }

    static File publish(File root, File stage, String name, String role) throws Exception {
        requireStage(root, stage);
        List<ModelRepository.ModelInfo> models = ModelRepository.inspectInstallation(stage, role);
        if (models.isEmpty()) {
            throw new IOException("目录中没有可发现的模型 manifest.json");
        }
        for (ModelRepository.ModelInfo model : models) {
            if (!model.ready) {
                throw new IOException("模型文件不完整：" + model.id);
            }
        }
        validateName(name);
        if (name.startsWith(".")) {
            throw new IOException("模型目录名称不能以点开头");
        }
        File destination = new File(root, name);
        int suffix = 2;
        while (destination.exists()) {
            destination = new File(root, name + "-" + suffix++);
        }
        if (!destination.getCanonicalFile().getParentFile().equals(root.getCanonicalFile())
                || destination.exists() || !stage.renameTo(destination)) {
            throw new IOException("无法发布模型目录");
        }
        return destination;
    }

    static File fileInStage(File stage, String relativePath) throws IOException {
        File file = new File(stage, relativePath);
        if (relativePath.isEmpty() || new File(relativePath).isAbsolute()
                || relativePath.indexOf('\\') >= 0
                || !file.getCanonicalPath().startsWith(stage.getCanonicalPath() + File.separator)) {
            throw new IOException("模型文件路径越界");
        }
        return file;
    }

    static File importChild(File directory, String name) throws IOException {
        validateName(name);
        File child = new File(directory, name);
        if (!child.getCanonicalFile().getParentFile().equals(directory.getCanonicalFile())) {
            throw new IOException("模型包内文件路径越界");
        }
        if (child.exists()) {
            throw new IOException("模型包内文件名重复：" + name);
        }
        return child;
    }

    private static void validateName(String name) throws IOException {
        if (name == null || name.isEmpty() || ".".equals(name) || "..".equals(name)
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0
                || new File(name).isAbsolute()) {
            throw new IOException("模型包包含无效文件名");
        }
    }

    static void removeStage(File root, File stage) throws IOException {
        requireStage(root, stage);
        if (!stage.exists()) {
            return;
        }
        // walkFileTree does not follow symlinks, so cleanup cannot delete their targets.
        Files.walkFileTree(stage.toPath(), new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                    throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException error)
                    throws IOException {
                if (error != null) {
                    throw error;
                }
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void requireStage(File root, File stage) throws IOException {
        if ((!stage.getName().startsWith(".download-") && !stage.getName().startsWith(".import-"))
                || !stage.getCanonicalFile().getParentFile().equals(root.getCanonicalFile())
                || Files.isSymbolicLink(stage.toPath())) {
            throw new IOException("模型暂存目录越界");
        }
    }

    private static void ensureRoot(File root) throws IOException {
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new IOException("无法创建模型目录");
        }
    }
}
