package app.lingualive.caption;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Test-only direct HY-MT benchmark. It is never packaged into the production APK. */
final class HyMtBenchmarkProbe {
    private HyMtBenchmarkProbe() {
    }

    static void run(Context target, Bundle arguments, Bundle resultBundle) throws Exception {
        File externalRoot = target.getExternalFilesDir(null);
        if (externalRoot == null) {
            throw new IllegalStateException("External app files directory is unavailable");
        }

        String modelId = safeName(required(arguments, "model"), "model");
        String entry = safeName(required(arguments, "entry"), "entry");
        String corpusName = safeName(required(arguments, "corpus"), "corpus");
        String reportName = safeName(value(arguments, "report", "hy-mt-benchmark.json"),
                "report");
        String scope = value(arguments, "model_scope", "benchmark");
        if (!"benchmark".equals(scope) && !"installed".equals(scope)) {
            throw new IllegalArgumentException("model_scope must be benchmark or installed");
        }
        int warmups = boundedInt(arguments, "warmups", 0, 0, 5);
        int repeats = boundedInt(arguments, "repeats", 1, 1, 5);
        long cpuMask = parseMask(value(arguments, "cpu_mask", "0xff"));

        File modelRoot = "installed".equals(scope)
                ? new File(externalRoot, "models/translation")
                : new File(externalRoot, "benchmarks/models/translation");
        File modelFile = child(child(modelRoot, modelId), entry);
        File corpusFile = child(new File(externalRoot, "benchmarks/input"), corpusName);
        List<CorpusEntry> corpus = readCorpus(corpusFile);

        JSONObject report = new JSONObject();
        report.put("schema", 1);
        report.put("engine", "llama.cpp-hy-mt-direct");
        report.put("model", modelId);
        report.put("model_scope", scope);
        report.put("entry", entry);
        report.put("model_bytes", modelFile.length());
        report.put("corpus", corpusName);
        report.put("corpus_entries", corpus.size());
        report.put("warmups", warmups);
        report.put("repeats", repeats);
        report.put("cpu_mask", String.format("0x%x", cpuMask));
        report.put("threads", Long.bitCount(cpuMask));
        report.put("context_tokens", 512);
        report.put("prompt_batch_tokens", 128);
        report.put("maximum_generation_tokens", 24);
        report.put("sampling", "greedy");
        report.put("started_at_epoch_ms", System.currentTimeMillis());
        report.put("device", deviceJson());

        long loadStarted = SystemClock.elapsedRealtimeNanos();
        List<Long> elapsedValues = new ArrayList<>();
        long totalElapsedMs = 0L;
        long totalPromptMs = 0L;
        long totalDecodeMs = 0L;
        int totalTokens = 0;
        JSONArray samples = new JSONArray();
        try (QwenTranslationEngine engine = new QwenTranslationEngine(modelFile, cpuMask)) {
            report.put("cold_load_ms", milliseconds(
                    SystemClock.elapsedRealtimeNanos() - loadStarted));

            for (int index = 0; index < warmups; index++) {
                engine.translateWithMetrics(corpus.get(index % corpus.size()).source, "zh-CN");
            }

            for (int cycle = 0; cycle < repeats; cycle++) {
                for (CorpusEntry entryValue : corpus) {
                    QwenTranslationEngine.Result result =
                            engine.translateWithMetrics(entryValue.source, "zh-CN");
                    if (result.text.isEmpty()) {
                        throw new AssertionError("HY-MT returned empty output for " + entryValue.id);
                    }
                    elapsedValues.add(result.totalMs);
                    totalElapsedMs += result.totalMs;
                    totalPromptMs += result.promptMs;
                    totalDecodeMs += result.decodeMs;
                    totalTokens += result.tokens;

                    JSONObject sample = new JSONObject();
                    sample.put("cycle", cycle);
                    sample.put("id", entryValue.id);
                    sample.put("source", entryValue.source);
                    sample.put("reference_zh", entryValue.reference);
                    sample.put("translation_zh", result.text);
                    sample.put("total_ms", result.totalMs);
                    sample.put("prompt_ms", result.promptMs);
                    sample.put("decode_ms", result.decodeMs);
                    sample.put("tokens", result.tokens);
                    sample.put("tokens_per_second", rate(result.tokens, result.totalMs));
                    sample.put("decode_tokens_per_second", rate(result.tokens, result.decodeMs));
                    samples.put(sample);
                }
            }
        }

        Collections.sort(elapsedValues);
        JSONObject metrics = new JSONObject();
        metrics.put("iterations", elapsedValues.size());
        metrics.put("mean_ms", Math.round((double) totalElapsedMs / elapsedValues.size()));
        metrics.put("p50_ms", percentile(elapsedValues, 0.50));
        metrics.put("p95_ms", percentile(elapsedValues, 0.95));
        metrics.put("total_ms", totalElapsedMs);
        metrics.put("prompt_ms", totalPromptMs);
        metrics.put("decode_ms", totalDecodeMs);
        metrics.put("tokens", totalTokens);
        metrics.put("tokens_per_second", rate(totalTokens, totalElapsedMs));
        metrics.put("decode_tokens_per_second", rate(totalTokens, totalDecodeMs));
        report.put("metrics", metrics);
        report.put("samples", samples);
        report.put("finished_at_epoch_ms", System.currentTimeMillis());

        File reportDirectory = new File(externalRoot, "benchmarks/results");
        if (!reportDirectory.isDirectory() && !reportDirectory.mkdirs()) {
            throw new IllegalStateException("Unable to create benchmark result directory");
        }
        File reportFile = child(reportDirectory, reportName);
        try (FileOutputStream output = new FileOutputStream(reportFile)) {
            output.write(report.toString(2).getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }

        resultBundle.putString("report_path", reportFile.getAbsolutePath());
        resultBundle.putLong("cold_load_ms", report.getLong("cold_load_ms"));
        resultBundle.putInt("iterations", elapsedValues.size());
        resultBundle.putLong("mean_ms", metrics.getLong("mean_ms"));
        resultBundle.putLong("p50_ms", metrics.getLong("p50_ms"));
        resultBundle.putLong("p95_ms", metrics.getLong("p95_ms"));
        resultBundle.putFloat("tokens_per_second",
                (float) metrics.getDouble("tokens_per_second"));
        resultBundle.putFloat("decode_tokens_per_second",
                (float) metrics.getDouble("decode_tokens_per_second"));
    }

    private static List<CorpusEntry> readCorpus(File file) throws Exception {
        if (!file.isFile() || file.length() == 0) {
            throw new IllegalArgumentException("Corpus is missing or empty: " + file);
        }
        List<CorpusEntry> entries = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (lineNumber == 1 && line.startsWith("id\t")) {
                    continue;
                }
                if (line.trim().isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] columns = line.split("\t", -1);
                if (columns.length != 3 || columns[0].trim().isEmpty()
                        || columns[1].trim().isEmpty()) {
                    throw new IllegalArgumentException(
                            "Invalid three-column TSV at line " + lineNumber);
                }
                entries.add(new CorpusEntry(columns[0].trim(), columns[1].trim(),
                        columns[2].trim()));
            }
        }
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("Corpus contains no samples: " + file);
        }
        return entries;
    }

    private static JSONObject deviceJson() throws Exception {
        JSONObject device = new JSONObject();
        device.put("manufacturer", Build.MANUFACTURER);
        device.put("model", Build.MODEL);
        device.put("device", Build.DEVICE);
        device.put("android_release", Build.VERSION.RELEASE);
        device.put("api", Build.VERSION.SDK_INT);
        device.put("supported_abis", new JSONArray(Build.SUPPORTED_ABIS));
        return device;
    }

    private static File child(File parent, String name) throws Exception {
        File canonicalParent = parent.getCanonicalFile();
        File candidate = new File(canonicalParent, name).getCanonicalFile();
        String prefix = canonicalParent.getPath() + File.separator;
        if (!candidate.getPath().startsWith(prefix)) {
            throw new IllegalArgumentException("Path escapes benchmark directory: " + name);
        }
        return candidate;
    }

    private static String required(Bundle arguments, String name) {
        String result = arguments.getString(name);
        if (result == null || result.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing instrumentation argument: " + name);
        }
        return result.trim();
    }

    private static String value(Bundle arguments, String name, String fallback) {
        String result = arguments.getString(name);
        return result == null || result.trim().isEmpty() ? fallback : result.trim();
    }

    private static String safeName(String value, String argument) {
        if (!value.matches("[A-Za-z0-9._-]+") || value.equals(".") || value.equals("..")) {
            throw new IllegalArgumentException("Invalid " + argument + ": " + value);
        }
        return value;
    }

    private static int boundedInt(Bundle arguments, String name, int fallback,
                                  int minimum, int maximum) {
        String raw = arguments.getString(name);
        int result = raw == null || raw.trim().isEmpty() ? fallback
                : Integer.parseInt(raw.trim());
        if (result < minimum || result > maximum) {
            throw new IllegalArgumentException(name + " must be between "
                    + minimum + " and " + maximum);
        }
        return result;
    }

    private static long parseMask(String raw) {
        long result = Long.decode(raw);
        if (result <= 0L) {
            throw new IllegalArgumentException("cpu_mask must select at least one core");
        }
        return result;
    }

    private static long milliseconds(long nanoseconds) {
        return Math.round(nanoseconds / 1_000_000.0);
    }

    private static double rate(long tokens, long milliseconds) {
        return milliseconds <= 0L ? 0.0 : tokens * 1000.0 / milliseconds;
    }

    private static long percentile(List<Long> sorted, double quantile) {
        int index = (int) Math.ceil(quantile * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static final class CorpusEntry {
        final String id;
        final String source;
        final String reference;

        CorpusEntry(String id, String source, String reference) {
            this.id = id;
            this.source = source;
            this.reference = reference;
        }
    }
}
