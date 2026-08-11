package app.lingualive.caption;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ModelCatalogTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void bundledCatalogParsesAndExposesRecommendedDownloads() throws Exception {
        File catalogFile = new File("src/main/assets/model-catalog.json");
        if (!catalogFile.isFile()) {
            catalogFile = new File("app/src/main/assets/model-catalog.json");
        }
        ModelCatalog catalog = ModelCatalog.fromJson(new String(
                Files.readAllBytes(catalogFile.toPath()), StandardCharsets.UTF_8));

        ModelCatalog.Entry hy = catalog.find("hy-mt1.5-1.8b-q4_k_m");
        assertNotNull(hy);
        assertTrue(hy.summary.contains("1.35 秒"));
        assertEquals("Tencent-Hunyuan/HY-MT1.5-1.8B-GGUF",
                hy.modelScopeRepository);
        assertEquals("tencent/HY-MT1.5-1.8B-GGUF", hy.huggingFaceRepository);
        assertEquals(2, catalog.recommended("translation").size());
        assertEquals("HY-MT1.5-1.8B-Q4_K_M",
                catalog.recommended("translation").get(0).id);
        assertTrue(catalog.find("Hy-MT1.5-1.8B-1.25bit").retired);
    }

    @Test
    public void externalCatalogOverridesBundledEntryById() throws Exception {
        String bundled = catalog("demo", "内置名称", 10, false);
        String override = catalog("DEMO", "外部名称", 80, true);
        File directory = temporaryFolder.newFolder("catalog");
        write(new File(directory, "override.json"), override);

        ModelCatalog catalog = ModelCatalog.load(
                new ByteArrayInputStream(bundled.getBytes(StandardCharsets.UTF_8)), directory);

        assertEquals("外部名称", catalog.find("demo").displayName);
        assertEquals(80, catalog.find("demo").priority);
        assertTrue(catalog.find("demo").retired);
    }

    @Test
    public void invalidOverrideDoesNotDiscardBundledCatalog() throws Exception {
        File directory = temporaryFolder.newFolder("catalog");
        write(new File(directory, "broken.json"), "{not-json");

        ModelCatalog catalog = ModelCatalog.load(new ByteArrayInputStream(
                catalog("demo", "保留名称", 10, false)
                        .getBytes(StandardCharsets.UTF_8)), directory);

        assertEquals("保留名称", catalog.find("demo").displayName);
        assertNull(catalog.find("missing"));
    }

    @Test
    public void repositoryMergesCatalogProfileIntoLegacyManifest() throws Exception {
        File root = temporaryFolder.newFolder("asr");
        File model = new File(root, "demo");
        assertTrue(model.mkdirs());
        write(new File(model, "model.onnx"), "model-data");
        write(new File(model, "manifest.json"), "{\"id\":\"demo\","
                + "\"name\":\"Legacy name\",\"role\":\"asr\",\"format\":\"onnx\","
                + "\"engine\":\"onnxruntime\",\"entry\":\"model.onnx\","
                + "\"files\":[\"model.onnx\"]}");
        ModelCatalog catalog = ModelCatalog.fromJson("{\"models\":[{"
                + "\"id\":\"demo\",\"displayName\":\"Catalog name\","
                + "\"summary\":\"Catalog summary\",\"role\":\"asr\","
                + "\"performance\":\"Fast\",\"strengths\":\"Streaming\","
                + "\"requirements\":\"Two cores\",\"priority\":75}]}");

        List<ModelRepository.ModelInfo> models = ModelRepository.discover(root, "asr", catalog);

        assertEquals(1, models.size());
        assertEquals("Catalog name", models.get(0).displayName);
        assertEquals("Catalog summary", models.get(0).summary);
        assertEquals("Fast", models.get(0).performance);
        assertEquals(75, models.get(0).priority);
        assertTrue(models.get(0).ready);
    }

    @Test
    public void unsafeDownloadPathAndHashAreRejected() {
        String unsafePath = recommendedCatalog("../model.bin", "");
        String invalidHash = recommendedCatalog("model.bin", "1234");

        assertThrows(IllegalArgumentException.class,
                () -> ModelCatalog.fromJson(unsafePath));
        assertThrows(IllegalArgumentException.class,
                () -> ModelCatalog.fromJson(invalidHash));
    }

    @Test
    public void explicitMissingDownloadHostRemainsUnavailable() {
        ModelDownloadSource.Selection selection = ModelDownloadSource.select(
                ModelDownloadSource.HUGGING_FACE,
                "https://modelscope.example/model", "");
        assertFalse(selection.isAvailable());
    }

    private static String catalog(String id, String name, int priority, boolean retired) {
        return "{\"models\":[{\"id\":\"" + id + "\",\"displayName\":\"" + name
                + "\",\"role\":\"asr\",\"priority\":" + priority
                + ",\"retired\":" + retired + "}]}";
    }

    private static String recommendedCatalog(String path, String hash) {
        return "{\"models\":[{\"id\":\"demo\",\"displayName\":\"Demo\","
                + "\"role\":\"asr\",\"format\":\"onnx\","
                + "\"engine\":\"onnxruntime\",\"entry\":\"" + path + "\","
                + "\"recommended\":true,\"download\":{"
                + "\"directory\":\"demo\",\"modelScopeRepository\":\"owner/model\","
                + "\"files\":[{\"path\":\"" + path + "\",\"sha256\":\""
                + hash + "\"}]}}]}";
    }

    private static void write(File file, String value) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }
}
