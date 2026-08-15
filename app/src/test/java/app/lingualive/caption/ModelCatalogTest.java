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
        assertEquals(4, catalog.available("asr").size());
        assertEquals(11, catalog.available("translation").size());
        assertTrue(catalog.find("OPUS-MT-en-zh").canDownload());
        assertTrue(catalog.find("OPUS-MT-zh-en").canDownload());
        assertTrue(catalog.find("OPUS-MT-ja-en").canDownload());
        assertTrue(catalog.find("OPUS-MT-ko-en").canDownload());
        assertTrue(catalog.find("OPUS-MT-en-ja").canDownload());
        assertTrue(catalog.find("OPUS-MT-ja-zh").canDownload());
        assertTrue(catalog.find("OPUS-MT-ko-zh").canDownload());
        assertEquals("admin2558/lingualive-opus-mt-ja-zh-int8-onnx",
                catalog.find("OPUS-MT-ja-zh").modelScopeRepository);
        assertEquals(6, catalog.find("OPUS-MT-ja-zh").files.size());
        assertTrue(catalog.find("sherpa-online-zipformer-multilingual-2025-02-10")
                .canDownload());
        assertTrue(catalog.find("ReazonSpeech-Zipformer-ja-int8").canDownload());
        ModelCatalog.Entry parakeet = catalog.find("Parakeet-TDT-CTC-ja-0.6B-int8");
        assertNotNull(parakeet);
        assertTrue(parakeet.canDownload());
        assertFalse(parakeet.recommended);
        assertEquals("nemo-ctc", parakeet.format);
        assertEquals("admin2558/lingualive-parakeet-ja-06b-int8",
                parakeet.modelScopeRepository);
        assertEquals("csukuangfj/sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8",
                parakeet.huggingFaceRepository);
        assertEquals(2, parakeet.files.size());
        assertTrue(catalog.find("Bergamot-en-zh").canDownload());
        assertTrue(catalog.find("Bergamot-ja-en-zh").canDownload());
        assertTrue(catalog.find("Bergamot-ko-en-zh").canDownload());
        assertEquals(5, catalog.find("Bergamot-en-zh").files.size());
        assertEquals(9, catalog.find("Bergamot-ja-en-zh").files.size());
        assertTrue(catalog.find("Bergamot-en-zh").usesOfficialDownloads());
        assertFalse(catalog.find("Bergamot-en-zh").requiresRepositoryDownloads());
        assertTrue(catalog.find("Hy-MT1.5-1.8B-1.25bit").retired);
    }

    @Test
    public void bundledBergamotInlineConfigsMatchTheirHashes() throws Exception {
        File catalogFile = new File("src/main/assets/model-catalog.json");
        if (!catalogFile.isFile()) {
            catalogFile = new File("app/src/main/assets/model-catalog.json");
        }
        ModelCatalog catalog = ModelCatalog.fromJson(new String(
                Files.readAllBytes(catalogFile.toPath()), StandardCharsets.UTF_8));
        File outputRoot = temporaryFolder.newFolder("bergamot-configs");
        int verified = 0;
        for (String id : new String[]{"Bergamot-en-zh", "Bergamot-ja-en-zh",
                "Bergamot-ko-en-zh"}) {
            for (ModelCatalog.DownloadFile file : catalog.find(id).files) {
                if (!file.content.isEmpty()) {
                    ModelDownloader.installInlineContent(
                            new File(outputRoot, id + "/" + file.path),
                            file.content, file.sha256);
                    verified++;
                }
            }
        }
        assertEquals(5, verified);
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
    public void unsafeDirectDownloadMetadataIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ModelCatalog.fromJson(
                directCatalog("http://example.com/model.gz", "gzip", validHash(), validHash(), "")));
        assertThrows(IllegalArgumentException.class, () -> ModelCatalog.fromJson(
                directCatalog("https://example.com/model.gz", "zip", validHash(), validHash(), "")));
        assertThrows(IllegalArgumentException.class, () -> ModelCatalog.fromJson(
                directCatalog("https://example.com/model.gz", "gzip", "", validHash(), "")));
        assertThrows(IllegalArgumentException.class, () -> ModelCatalog.fromJson(
                directCatalog("https://example.com/model.gz", "", "", validHash(), "inline")));
    }

    @Test
    public void everyFileMustHaveAResolvableSource() {
        String value = "{\"models\":[{\"id\":\"demo\",\"role\":\"translation\","
                + "\"format\":\"bergamot\",\"engine\":\"bergamot\","
                + "\"entry\":\"config.yml\",\"download\":{\"directory\":\"demo\","
                + "\"files\":[{\"path\":\"config.yml\",\"content\":\"config\"},"
                + "{\"path\":\"model.bin\"}]}}]}";

        assertFalse(ModelCatalog.fromJson(value).find("demo").canDownload());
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

    private static String directCatalog(String url, String compression, String archiveHash,
                                        String outputHash, String content) {
        return "{\"models\":[{\"id\":\"demo\",\"role\":\"translation\","
                + "\"entry\":\"model.bin\",\"download\":{\"directory\":\"demo\","
                + "\"files\":[{\"path\":\"model.bin\",\"url\":\"" + url
                + "\",\"compression\":\"" + compression + "\",\"archiveSha256\":\""
                + archiveHash + "\",\"sha256\":\"" + outputHash
                + "\",\"content\":\"" + content + "\"}]}}]}";
    }

    private static String validHash() {
        return "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    }

    private static void write(File file, String value) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }
}
