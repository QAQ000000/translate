package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

public final class CpuCoreSelectionTest {
    @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void sanitizeLimitsMaskToDetectedCores() {
        int cores = CpuCoreSelection.coreCount();
        long available = cores == Long.SIZE ? -1L : (1L << cores) - 1L;

        assertEquals(available, CpuCoreSelection.sanitize(-1L, 1L));
    }

    @Test
    public void emptyMaskFallsBackToAtLeastOneCore() {
        long fallback = 1L << Math.min(1, CpuCoreSelection.coreCount() - 1);

        assertEquals(fallback, CpuCoreSelection.sanitize(0L, fallback));
        assertEquals(1, CpuCoreSelection.threadCount(0L));
    }

    @Test
    public void selectedCoreListMatchesThreadCount() {
        int lastCore = CpuCoreSelection.coreCount() - 1;
        long mask = 1L | (1L << lastCore);
        int expectedThreads = lastCore == 0 ? 1 : 2;

        assertEquals(expectedThreads, CpuCoreSelection.threadCount(mask));
        assertTrue(CpuCoreSelection.coreList(mask).startsWith("0"));
        assertTrue(CpuCoreSelection.coreList(mask).endsWith(String.valueOf(lastCore)));
    }

    @Test
    public void parseCpuListSupportsRangesAndGaps() {
        int cores = CpuCoreSelection.coreCount();
        long expected = 1L;
        if (cores > 2) {
            expected |= 1L << 2;
        }
        if (cores > 4) {
            expected |= 1L << 4;
        }

        assertEquals(expected, CpuCoreSelection.parseCpuList("0,2,4"));
    }

    @Test
    public void effectiveMaskIntersectsSystemAllowedCores() {
        if (CpuCoreSelection.coreCount() < 5) {
            return;
        }
        long selected = 0b1111L;
        long allowed = (1L << 0) | (1L << 1) | (1L << 2) | (1L << 4);

        assertEquals(0b111L, CpuCoreSelection.effectiveMask(selected, 1L << 4, allowed));
    }

    @Test
    public void effectiveMaskUsesAllowedFallbackWhenSelectionIsUnavailable() {
        if (CpuCoreSelection.coreCount() < 5) {
            return;
        }
        long allowed = (1L << 0) | (1L << 4);

        assertEquals(1L << 4,
                CpuCoreSelection.effectiveMask(1L << 3, 1L << 4, allowed));
    }

    @Test
    public void llamaCppDefaultsToThreeFastestAvailableCores() {
        long mask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp");

        assertEquals(Math.min(3, CpuCoreSelection.coreCount()),
                CpuCoreSelection.threadCount(mask));
    }

    @Test
    public void asrDefaultsToThreePerformanceCores() {
        long mask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_ASR, "onnxruntime");

        assertEquals(Math.min(3, CpuCoreSelection.coreCount()),
                CpuCoreSelection.threadCount(mask));
    }

    @Test
    public void defaultAsrAndLlamaPoolsAreDisjointWhenEnoughCoresExist() {
        if (CpuCoreSelection.coreCount() < 6) {
            return;
        }
        long asrMask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_ASR, "onnxruntime");
        long translationMask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp");

        assertEquals(0L, asrMask & translationMask);
    }

    @Test
    public void everyExplicitSingleCoreSurvivesSaveAndLoad() throws Exception {
        Map<String, Long> saved = new HashMap<>();
        SharedPreferences preferences = preferences(saved);
        for (String role : new String[]{CpuCoreSelection.ROLE_ASR,
                CpuCoreSelection.ROLE_TRANSLATION}) {
            String engine = CpuCoreSelection.ROLE_ASR.equals(role)
                    ? "onnxruntime" : "onnxruntime-marian";
            ModelRepository.ModelInfo model = model("model-" + role, role, engine);
            for (int core = 0; core < CpuCoreSelection.coreCount(); core++) {
                long selected = 1L << core;

                CpuCoreSelection.save(preferences, role, model.id, selected);

                assertEquals("Explicit core " + core + " for " + role, selected,
                        CpuCoreSelection.load(preferences, role, model));
                assertEquals(selected, saved.get("cpu_mask." + role + "." + model.id).longValue());
            }
        }
    }

    @Test
    public void missingSelectionsUseEngineDefaultsWithoutSavingThem() throws Exception {
        Map<String, Long> saved = new HashMap<>();
        SharedPreferences preferences = preferences(saved);
        for (String engine : new String[]{"onnxruntime-marian", "bergamot", "llama.cpp"}) {
            ModelRepository.ModelInfo model = model(engine,
                    CpuCoreSelection.ROLE_TRANSLATION, engine);

            long actual = CpuCoreSelection.load(preferences,
                    CpuCoreSelection.ROLE_TRANSLATION, model);

            assertEquals(CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, engine),
                    actual);
            assertEquals(Math.min("llama.cpp".equals(engine) ? 3 : 2,
                    CpuCoreSelection.performanceCoreCount()), CpuCoreSelection.threadCount(actual));
        }
        assertTrue(saved.isEmpty());
    }

    @Test
    public void invalidSavedSelectionsUseDefaultsWithoutRewritingPreferences() throws Exception {
        Map<String, Long> saved = new HashMap<>();
        SharedPreferences preferences = preferences(saved);
        ModelRepository.ModelInfo model = model("marian",
                CpuCoreSelection.ROLE_TRANSLATION, "onnxruntime-marian");
        String key = "cpu_mask.translation.marian";
        long fallback = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_TRANSLATION, model.engine);
        long unavailable = CpuCoreSelection.coreCount() == Long.SIZE
                ? 0L : 1L << CpuCoreSelection.coreCount();
        for (long invalid : new long[]{0L, unavailable}) {
            saved.put(key, invalid);

            assertEquals(fallback, CpuCoreSelection.load(preferences,
                    CpuCoreSelection.ROLE_TRANSLATION, model));
            assertEquals(invalid, saved.get(key).longValue());
        }
    }

    @Test
    public void selectionsRemainScopedToTheirRoleAndModel() throws Exception {
        Map<String, Long> saved = new HashMap<>();
        SharedPreferences preferences = preferences(saved);
        ModelRepository.ModelInfo first = model("first",
                CpuCoreSelection.ROLE_TRANSLATION, "onnxruntime-marian");
        ModelRepository.ModelInfo second = model("second",
                CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp");
        CpuCoreSelection.save(preferences, CpuCoreSelection.ROLE_TRANSLATION, first.id, 1L);

        assertEquals(1L, CpuCoreSelection.load(preferences,
                CpuCoreSelection.ROLE_TRANSLATION, first));
        assertEquals(CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, first.engine),
                CpuCoreSelection.load(preferences, CpuCoreSelection.ROLE_ASR, first));
        assertEquals(CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_TRANSLATION, second.engine),
                CpuCoreSelection.load(preferences, CpuCoreSelection.ROLE_TRANSLATION, second));
        assertEquals(Map.of("cpu_mask.translation.first", 1L), saved);
    }

    private ModelRepository.ModelInfo model(String id, String role, String engine) throws Exception {
        File directory = temporaryFolder.newFolder();
        JSONObject manifest = new JSONObject().put("id", id).put("role", role)
                .put("engine", engine).put("entry", "model.bin")
                .put("files", new JSONArray().put("model.bin"));
        Files.write(new File(directory, "manifest.json").toPath(),
                manifest.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(new File(directory, "model.bin").toPath(), new byte[]{1});
        return ModelRepository.discover(directory, role).get(0);
    }

    private static SharedPreferences preferences(Map<String, Long> saved) {
        Map<String, Long> pending = new HashMap<>();
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "putLong":
                            pending.put((String) args[0], (Long) args[1]);
                            return proxy;
                        case "apply":
                            saved.putAll(pending);
                            pending.clear();
                            return null;
                        default:
                            throw new AssertionError("Unexpected editor call: " + method.getName());
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getLong":
                            return saved.getOrDefault((String) args[0], (Long) args[1]);
                        case "edit":
                            return editor;
                        default:
                            throw new AssertionError("Unexpected preferences call: " + method.getName());
                    }
                });
    }
}
