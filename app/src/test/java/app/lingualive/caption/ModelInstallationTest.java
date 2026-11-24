package app.lingualive.caption;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ModelInstallationTest {
    @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test public void stagedUpdateIsInvisibleAndPublishesBesideUnchangedOldVersion() throws Exception {
        File root = temporaryFolder.newFolder();
        File old = new File(root, "model");
        assertTrue(old.mkdir());
        model(old, "weights.bin", "old", true);
        File stage = ModelInstallation.downloadStage(root, entry("2", ""));
        model(stage, "weights.bin", "new", true);

        assertEquals(1, ModelRepository.discover(root, "translation").size());
        File installed = ModelInstallation.publish(root, stage, "model", "translation");

        assertEquals("model-2", installed.getName());
        assertEquals("old", read(new File(old, "weights.bin")));
        assertEquals("new", read(new File(installed, "weights.bin")));
        assertEquals(2, ModelRepository.discover(root, "translation").size());
        assertFalse(stage.exists());
    }

    @Test public void failedUpdateKeepsOldVersionAndResumableHiddenStage() throws Exception {
        File root = temporaryFolder.newFolder();
        File old = new File(root, "model");
        assertTrue(old.mkdir());
        model(old, "weights.bin", "old", true);
        ModelCatalog.Entry catalogEntry = entry("2", "");
        File stage = ModelInstallation.downloadStage(root, catalogEntry);
        model(stage, "weights.bin", "", false);
        Files.write(new File(stage, "weights.bin.part").toPath(), new byte[]{1, 2});

        assertThrows(IOException.class, () ->
                ModelInstallation.publish(root, stage, "model", "translation"));

        assertEquals("old", read(new File(old, "weights.bin")));
        assertEquals(1, ModelRepository.discover(root, "translation").size());
        assertEquals(stage, ModelInstallation.downloadStage(root, catalogEntry));
        assertTrue(new File(stage, "weights.bin.part").isFile());
    }

    @Test public void catalogVersionOrDigestChangeUsesADifferentStage() throws Exception {
        File root = temporaryFolder.newFolder();
        File first = ModelInstallation.downloadStage(root, entry("1", ""));

        assertNotEquals(first, ModelInstallation.downloadStage(root, entry("2", "")));
        assertNotEquals(first, ModelInstallation.downloadStage(root,
                entry("1", "a".repeat(64))));
    }

    @Test public void selectionOfSecondSameIdDirectorySurvivesDiscoveryAndLegacyIdsWork()
            throws Exception {
        File root = temporaryFolder.newFolder();
        for (String name : new String[]{"first", "second"}) {
            File directory = new File(root, name);
            assertTrue(directory.mkdir());
            model(directory, "weights.bin", name, true);
        }
        List<ModelRepository.ModelInfo> models = ModelRepository.discover(root, "translation");
        ModelRepository.ModelInfo second = models.stream()
                .filter(info -> "second".equals(info.directory.getName())).findFirst().get();
        String preference = ModelRepository.selectionIdentity(second);
        List<ModelRepository.ModelInfo> afterRecreate =
                ModelRepository.discover(root, "translation");

        assertEquals(second.directory,
                ModelRepository.findSelected(afterRecreate, preference).directory);
        assertNotNull(ModelRepository.findSelected(afterRecreate, "same-id"));
        assertNull(ModelRepository.findSelected(afterRecreate, "directory:/missing"));
        assertNull(ModelRepository.findSelected(afterRecreate, "remote-translation"));
    }

    @Test public void importReadFailureIsInvisibleAndCleansOnlyItsOwnStage() throws Exception {
        failedImportCleansAndCanRetry("read failed");
    }

    @Test public void importWriteFailureIsInvisibleAndCleansOnlyItsOwnStage() throws Exception {
        failedImportCleansAndCanRetry("No space left on device");
    }

    private void failedImportCleansAndCanRetry(String failure) throws Exception {
        File root = temporaryFolder.newFolder();
        File old = new File(root, "old");
        assertTrue(old.mkdir());
        model(old, "weights.bin", "old", true);
        File otherStage = new File(root, ".download-other");
        assertTrue(otherStage.mkdir());
        assertThrows(IOException.class, () -> ModelInstallation.importDirectory(
                root, "imported", "translation", stage -> {
                    model(stage, "weights.bin", "truncated", true);
                    assertEquals(1, ModelRepository.discover(root, "translation").size());
                    throw new IOException(failure);
                }));

        assertFalse(new File(root, "imported").exists());
        assertEquals(0, root.listFiles(file -> file.getName().startsWith(".import-")).length);
        assertEquals("old", read(new File(old, "weights.bin")));
        assertTrue(otherStage.isDirectory());

        File installed = ModelInstallation.importDirectory(root, "imported", "translation",
                stage -> model(stage, "weights.bin", "complete", true));
        assertEquals("imported", installed.getName());
        assertEquals("complete", read(new File(installed, "weights.bin")));
    }

    @Test public void incompleteImportIsNotPublishedAndIsRemoved() throws Exception {
        File root = temporaryFolder.newFolder();

        assertThrows(IOException.class, () -> ModelInstallation.importDirectory(
                root, "imported", "translation",
                stage -> model(stage, "weights.bin", "", false)));

        assertEquals(0, root.list().length);
    }

    @Test public void safeUnicodeAndSpaceNamesAndRelativeReferencesArePreserved() throws Exception {
        File root = temporaryFolder.newFolder();
        File installed = ModelInstallation.importDirectory(root, "中文 模型", "translation", stage -> {
            File nested = ModelInstallation.importChild(stage, "模型 配置");
            assertTrue(nested.mkdir());
            File weight = ModelInstallation.importChild(nested, "my 模型.gguf");
            Files.write(weight.toPath(), "weights".getBytes(StandardCharsets.UTF_8));
            File config = ModelInstallation.importChild(stage, "config.yml");
            Files.write(config.toPath(), "model: 模型 配置/my 模型.gguf\n"
                    .getBytes(StandardCharsets.UTF_8));
            manifest(stage, "模型 配置/my 模型.gguf");
        });

        assertEquals("中文 模型", installed.getName());
        assertTrue(new File(installed, "模型 配置/my 模型.gguf").isFile());
        assertEquals("model: 模型 配置/my 模型.gguf\n", read(new File(installed, "config.yml")));
        assertTrue(ModelRepository.discover(root, "translation").get(0).ready);
    }

    @Test public void collidingPackageNamesAreRejectedInsteadOfRenamed() throws Exception {
        File root = temporaryFolder.newFolder();
        assertThrows(IOException.class, () -> ModelInstallation.importDirectory(
                root, "imported", "translation", stage -> {
                    Files.write(ModelInstallation.importChild(stage, "my model.gguf").toPath(),
                            new byte[]{1});
                    ModelInstallation.importChild(stage, "my model.gguf");
                }));

        assertEquals(0, root.list().length);
    }

    @Test public void namesThatUsedToSanitizeToTheSameValueRemainDistinct() throws Exception {
        File stage = temporaryFolder.newFolder();
        Files.write(ModelInstallation.importChild(stage, "my model.gguf").toPath(), new byte[]{1});
        Files.write(ModelInstallation.importChild(stage, "my_model.gguf").toPath(), new byte[]{2});

        assertEquals(2, stage.list().length);
    }

    @Test public void traversalNamesAndOutsidePathsAreRejected() throws Exception {
        File stage = temporaryFolder.newFolder();
        for (String name : new String[]{"", ".", "..", "../outside", "dir/file", "dir\\file",
                "/absolute", "\0bad"}) {
            assertThrows(IOException.class, () -> ModelInstallation.importChild(stage, name));
        }
        assertThrows(IOException.class, () -> ModelInstallation.fileInStage(stage, "../outside"));
        assertThrows(IOException.class, () -> ModelInstallation.fileInStage(stage, "."));
    }

    @Test public void cleanupRefusesAPublishedDirectory() throws Exception {
        File root = temporaryFolder.newFolder();
        File installed = new File(root, "old");
        assertTrue(installed.mkdir());
        model(installed, "weights.bin", "old", true);

        assertThrows(IOException.class, () -> ModelInstallation.removeStage(root, installed));

        assertEquals("old", read(new File(installed, "weights.bin")));
    }

    private static void model(File directory, String path, String data, boolean includeWeight)
            throws Exception {
        manifest(directory, path);
        if (includeWeight) {
            Files.write(new File(directory, path).toPath(), data.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void manifest(File directory, String path) throws Exception {
        JSONObject manifest = new JSONObject().put("id", "same-id").put("name", "Model")
                .put("role", "translation").put("engine", "llama.cpp").put("format", "gguf")
                .put("entry", path).put("files", new JSONArray().put(path));
        Files.write(new File(directory, "manifest.json").toPath(),
                manifest.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static ModelCatalog.Entry entry(String version, String hash) throws Exception {
        JSONObject model = new JSONObject().put("id", "same-id").put("role", "translation")
                .put("engine", "llama.cpp").put("format", "gguf").put("entry", "weights.bin")
                .put("version", version).put("download", new JSONObject().put("directory", "model")
                        .put("files", new JSONArray().put(new JSONObject().put("path", "weights.bin")
                                .put("sha256", hash).put("url", "https://example.com/model.bin"))));
        return ModelCatalog.fromJson(new JSONObject()
                .put("models", new JSONArray().put(model)).toString()).find("same-id");
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
