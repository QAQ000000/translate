package app.lingualive.caption;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ModelManagerTest {
    @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test public void downloadPublishesSeparatelyAndDiscoveryKeepsBothVersions() throws Exception {
        ModelManager manager = manager();
        File old = manager.download(entry("1", "old weights", ""), "auto", null);
        String identity = ModelRepository.selectionIdentity(
                manager.discover().translation.get(0));

        File updated = manager.download(entry("2", "new weights", ""), "auto", null);
        ModelManager.Inventory inventory = manager.discover();

        assertEquals("old weights", read(new File(old, "weights.gguf")));
        assertEquals("new weights", read(new File(updated, "weights.gguf")));
        assertEquals("model-2", updated.getName());
        assertEquals(2, inventory.translation.size());
        assertEquals(old, ModelRepository.findSelected(inventory.translation, identity).directory);
    }

    @Test public void failedVerificationKeepsOldVersionAndHiddenRetryDirectory() throws Exception {
        ModelManager manager = manager();
        File old = manager.download(entry("1", "old weights", ""), "auto", null);

        assertThrows(IllegalStateException.class, () -> manager.download(
                entry("2", "new weights", "0".repeat(64)), "auto", null));

        assertEquals("old weights", read(new File(old, "weights.gguf")));
        assertEquals(1, manager.discover().translation.size());
        assertEquals(1, manager.translationDirectory()
                .listFiles(file -> file.getName().startsWith(".download-")).length);
    }

    @Test public void importFailureCleansStageAndSuccessfulRetryPreservesPackageNames()
            throws Exception {
        ModelManager manager = manager();
        ModelManager.ImportSource source = new ModelManager.ImportSource() {
            @Override public String displayName() {
                return "中文 模型";
            }

            @Override public void copyTo(File staging) throws Exception {
                manifest(staging, "my 模型.gguf");
                Files.write(ModelInstallation.importChild(staging, "my 模型.gguf").toPath(),
                        "weights".getBytes(StandardCharsets.UTF_8));
            }
        };
        assertThrows(IOException.class, () -> manager.importDirectory(
                new ModelManager.ImportSource() {
                    @Override public String displayName() {
                        return "中文 模型";
                    }

                    @Override public void copyTo(File staging) throws Exception {
                        source.copyTo(staging);
                        assertTrue(manager.discover().translation.isEmpty());
                        throw new IOException("read failed");
                    }
                }, true));
        assertEquals(0, manager.translationDirectory().list().length);

        File installed = manager.importDirectory(source, true);

        assertEquals("中文 模型", installed.getName());
        assertTrue(new File(installed, "my 模型.gguf").isFile());
        assertEquals(1, manager.discover().translation.size());
        assertFalse(new File(installed, "my___.gguf").exists());
    }

    private ModelManager manager() throws Exception {
        return new ModelManager(temporaryFolder.newFolder(), () ->
                new ByteArrayInputStream("{\"models\":[]}".getBytes(StandardCharsets.UTF_8)));
    }

    static ModelCatalog.Entry entry(String version, String content, String hash) throws Exception {
        JSONObject file = new JSONObject().put("path", "weights.gguf")
                .put("content", content).put("sha256", hash);
        JSONObject model = new JSONObject().put("id", "model-id").put("name", "Model")
                .put("role", "translation").put("engine", "llama.cpp").put("format", "gguf")
                .put("entry", "weights.gguf").put("version", version)
                .put("download", new JSONObject().put("directory", "model")
                        .put("files", new JSONArray().put(file)));
        return ModelCatalog.fromJson(new JSONObject()
                .put("models", new JSONArray().put(model)).toString()).find("model-id");
    }

    private static void manifest(File directory, String path) throws Exception {
        JSONObject manifest = new JSONObject().put("id", "model-id").put("name", "Model")
                .put("role", "translation").put("engine", "llama.cpp").put("format", "gguf")
                .put("entry", path).put("files", new JSONArray().put(path));
        Files.write(new File(directory, "manifest.json").toPath(),
                manifest.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
