package app.lingualive.caption;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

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
import java.util.Locale;

/** Test-only two-stage Marian benchmark. It is never packaged into the production APK. */
final class TranslationBenchmarkProbe {
    private static final String TAG = "TranslationBenchmark";
    private static final int MAX_REPEATS = 20;
    private static final long MAX_DURATION_MS = 30L * 60L * 1000L;

    private TranslationBenchmarkProbe() {
    }

    static void run(Context target, Bundle arguments, Bundle resultBundle) throws Exception {
        File externalRoot = target.getExternalFilesDir(null);
        if (externalRoot == null) {
            throw new IllegalStateException("External app files directory is unavailable");
        }
        String firstModelId = safeName(required(arguments, "first_model"), "first_model");
        String secondModelId = safeName(required(arguments, "second_model"), "second_model");
        String firstModelScope = modelScope(arguments, "first_model_scope", "benchmark");
        String secondModelScope = modelScope(arguments, "second_model_scope", "installed");
        String corpusName = safeName(required(arguments, "corpus"), "corpus");
        String reportName = safeName(value(arguments, "report", "translation-benchmark.json"),
                "report");
        int warmups = boundedInt(arguments, "warmups", 1, 0, 5);
        int repeats = boundedInt(arguments, "repeats", 1, 1, MAX_REPEATS);
        long durationMs = boundedLong(arguments, "duration_ms", 0L, 0L, MAX_DURATION_MS);
        boolean loadAsr = booleanValue(arguments, "load_asr", false);

        File firstModelDirectory = child(modelRoot(externalRoot, firstModelScope), firstModelId);
        File secondModelDirectory = child(modelRoot(externalRoot, secondModelScope), secondModelId);
        File corpusFile = child(new File(externalRoot, "benchmarks/input"), corpusName);
        List<CorpusEntry> corpus = readCorpus(corpusFile);

        JSONObject report = new JSONObject();
        report.put("schema", 1);
        report.put("engine", "onnxruntime-marian-two-stage");
        report.put("first_model", firstModelId);
        report.put("first_model_scope", firstModelScope);
        report.put("second_model", secondModelId);
        report.put("second_model_scope", secondModelScope);
        report.put("corpus", corpusName);
        report.put("corpus_entries", corpus.size());
        report.put("warmups", warmups);
        report.put("repeats", repeats);
        report.put("requested_duration_ms", durationMs);
        report.put("asr_loaded", loadAsr);
        report.put("started_at_epoch_ms", System.currentTimeMillis());
        report.put("device", deviceJson());

        SenseVoiceEngine asr = null;
        long allModelsStarted = SystemClock.elapsedRealtimeNanos();
        try {
            if (loadAsr) {
                File asrDirectory = new File(externalRoot, "models/asr/SenseVoice-small");
                long asrStarted = SystemClock.elapsedRealtimeNanos();
                asr = new SenseVoiceEngine(asrDirectory,
                        new File(asrDirectory, "model_quant.onnx"), "auto");
                asr.probe();
                report.put("asr_load_and_probe_ms", milliseconds(
                        SystemClock.elapsedRealtimeNanos() - asrStarted));
            }

            long loadStarted = SystemClock.elapsedRealtimeNanos();
            try (MarianTranslationEngine first =
                         new MarianTranslationEngine(firstModelDirectory)) {
                long firstLoaded = SystemClock.elapsedRealtimeNanos();
                try (MarianTranslationEngine second =
                             new MarianTranslationEngine(secondModelDirectory)) {
                    long secondLoaded = SystemClock.elapsedRealtimeNanos();
                    report.put("first_load_ms", milliseconds(firstLoaded - loadStarted));
                    report.put("second_load_ms", milliseconds(secondLoaded - firstLoaded));
                    report.put("combined_load_ms", milliseconds(secondLoaded - loadStarted));
                    report.put("all_models_load_ms", milliseconds(
                            secondLoaded - allModelsStarted));

                    for (int index = 0; index < warmups; index++) {
                        CorpusEntry entry = corpus.get(index % corpus.size());
                        translate(first, second, entry);
                    }

                    Metrics firstMetrics = new Metrics();
                    Metrics secondMetrics = new Metrics();
                    Metrics pipelineMetrics = new Metrics();
                    JSONArray samples = new JSONArray();
                    JSONArray timings = new JSONArray();
                    long workloadStarted = SystemClock.elapsedRealtimeNanos();
                    long deadline = durationMs > 0
                            ? workloadStarted + durationMs * 1_000_000L : Long.MAX_VALUE;
                    int completed = 0;
                    int cycle = 0;

                    benchmark:
                    while (durationMs > 0 || cycle < repeats) {
                        for (CorpusEntry entry : corpus) {
                            if (durationMs > 0 && completed > 0
                                    && SystemClock.elapsedRealtimeNanos() >= deadline) {
                                break benchmark;
                            }
                            PairResult result = translate(first, second, entry);
                            firstMetrics.add(result.first);
                            secondMetrics.add(result.second);
                            pipelineMetrics.add(result.pipelineMs,
                                    result.first.tokens + result.second.tokens,
                                    result.first.decoderMs + result.second.decoderMs);
                            timings.put(timingJson(completed, cycle, entry.id, result));
                            if (completed < corpus.size()) {
                                samples.put(sampleJson(entry, result));
                            }
                            completed++;
                            if (completed == 1 || completed % 5 == 0) {
                                Log.i(TAG, String.format(Locale.ROOT,
                                        "progress=%d pipeline_ms=%d first_tokens=%d second_tokens=%d",
                                        completed, result.pipelineMs,
                                        result.first.tokens, result.second.tokens));
                            }
                        }
                        cycle++;
                    }
                    long workloadMs = milliseconds(
                            SystemClock.elapsedRealtimeNanos() - workloadStarted);
                    report.put("completed_iterations", completed);
                    report.put("completed_cycles", cycle);
                    report.put("workload_ms", workloadMs);
                    report.put("first_stage", firstMetrics.toJson());
                    report.put("second_stage", secondMetrics.toJson());
                    report.put("pipeline", pipelineMetrics.toJson());
                    report.put("samples", samples);
                    report.put("timings", timings);
                }
            }
        } finally {
            if (asr != null) {
                asr.close();
            }
        }

        File reportDirectory = new File(externalRoot, "benchmarks/results");
        if (!reportDirectory.isDirectory() && !reportDirectory.mkdirs()) {
            throw new IllegalStateException("Unable to create benchmark result directory");
        }
        File reportFile = child(reportDirectory, reportName);
        byte[] payload = report.toString(2).getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream output = new FileOutputStream(reportFile)) {
            output.write(payload);
            output.getFD().sync();
        }
        JSONObject pipeline = report.getJSONObject("pipeline");
        resultBundle.putString("report_path", reportFile.getAbsolutePath());
        resultBundle.putInt("iterations", report.getInt("completed_iterations"));
        resultBundle.putLong("pipeline_p50_ms", pipeline.getLong("p50_ms"));
        resultBundle.putLong("pipeline_p95_ms", pipeline.getLong("p95_ms"));
        resultBundle.putLong("combined_load_ms", report.getLong("combined_load_ms"));
    }

    private static PairResult translate(MarianTranslationEngine first,
                                        MarianTranslationEngine second,
                                        CorpusEntry entry) throws Exception {
        long started = SystemClock.elapsedRealtimeNanos();
        MarianTranslationEngine.Result firstResult = first.translate(entry.source);
        if (firstResult.text.trim().isEmpty()) {
            throw new AssertionError("First-stage translation is empty for " + entry.id);
        }
        MarianTranslationEngine.Result secondResult = second.translate(firstResult.text);
        if (secondResult.text.trim().isEmpty()) {
            throw new AssertionError("Second-stage translation is empty for " + entry.id);
        }
        return new PairResult(firstResult, secondResult,
                milliseconds(SystemClock.elapsedRealtimeNanos() - started));
    }

    private static JSONObject sampleJson(CorpusEntry entry, PairResult result) throws Exception {
        JSONObject sample = new JSONObject();
        sample.put("id", entry.id);
        sample.put("source", entry.source);
        sample.put("reference_zh", entry.reference);
        sample.put("pivot_en", result.first.text);
        sample.put("translation_zh", result.second.text);
        sample.put("first_stage", resultJson(result.first));
        sample.put("second_stage", resultJson(result.second));
        sample.put("pipeline_ms", result.pipelineMs);
        return sample;
    }

    private static JSONObject resultJson(MarianTranslationEngine.Result result) throws Exception {
        JSONObject json = new JSONObject();
        json.put("encoder_ms", result.encoderMs);
        json.put("first_decoder_ms", result.firstDecoderMs);
        json.put("decoder_ms", result.decoderMs);
        json.put("total_ms", result.totalMs);
        json.put("tokens", result.tokens);
        json.put("generation_budget", result.generationBudget);
        json.put("eos_reached", result.eosReached);
        json.put("cap_hit", result.capHit);
        return json;
    }

    private static JSONObject timingJson(int iteration, int cycle, String id,
                                         PairResult result) throws Exception {
        JSONObject timing = new JSONObject();
        timing.put("iteration", iteration);
        timing.put("cycle", cycle);
        timing.put("id", id);
        timing.put("first_ms", result.first.totalMs);
        timing.put("second_ms", result.second.totalMs);
        timing.put("pipeline_ms", result.pipelineMs);
        timing.put("first_tokens", result.first.tokens);
        timing.put("second_tokens", result.second.tokens);
        return timing;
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

    private static String required(Bundle arguments, String name) {
        String value = arguments.getString(name);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing instrumentation argument: " + name);
        }
        return value.trim();
    }

    private static String value(Bundle arguments, String name, String fallback) {
        String value = arguments.getString(name);
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private static String safeName(String value, String argument) {
        if (!value.matches("[A-Za-z0-9._-]+") || value.equals(".") || value.equals("..")) {
            throw new IllegalArgumentException("Invalid " + argument + ": " + value);
        }
        return value;
    }

    private static String modelScope(Bundle arguments, String name, String fallback) {
        String scope = value(arguments, name, fallback);
        if (!"benchmark".equals(scope) && !"installed".equals(scope)) {
            throw new IllegalArgumentException(name + " must be benchmark or installed");
        }
        return scope;
    }

    private static File modelRoot(File externalRoot, String scope) {
        return "installed".equals(scope)
                ? new File(externalRoot, "models/translation")
                : new File(externalRoot, "benchmarks/models/translation");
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

    private static int boundedInt(Bundle arguments, String name, int fallback,
                                  int minimum, int maximum) {
        String raw = arguments.getString(name);
        int value = raw == null || raw.trim().isEmpty() ? fallback : Integer.parseInt(raw);
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be between "
                    + minimum + " and " + maximum);
        }
        return value;
    }

    private static long boundedLong(Bundle arguments, String name, long fallback,
                                    long minimum, long maximum) {
        String raw = arguments.getString(name);
        long value = raw == null || raw.trim().isEmpty() ? fallback : Long.parseLong(raw);
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be between "
                    + minimum + " and " + maximum);
        }
        return value;
    }

    private static boolean booleanValue(Bundle arguments, String name, boolean fallback) {
        String raw = arguments.getString(name);
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        if ("true".equalsIgnoreCase(raw)) {
            return true;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return false;
        }
        throw new IllegalArgumentException(name + " must be true or false");
    }

    private static long milliseconds(long nanoseconds) {
        return Math.round(nanoseconds / 1_000_000.0);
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

    private static final class PairResult {
        final MarianTranslationEngine.Result first;
        final MarianTranslationEngine.Result second;
        final long pipelineMs;

        PairResult(MarianTranslationEngine.Result first,
                   MarianTranslationEngine.Result second, long pipelineMs) {
            this.first = first;
            this.second = second;
            this.pipelineMs = pipelineMs;
        }
    }

    private static final class Metrics {
        private final List<Long> totalMs = new ArrayList<>();
        private long sumMs;
        private long tokens;
        private long decoderMs;
        private int cappedOutputs;

        void add(MarianTranslationEngine.Result result) {
            add(result.totalMs, result.tokens, result.decoderMs);
            if (result.capHit) {
                cappedOutputs++;
            }
        }

        void add(long elapsedMs, long generatedTokens, long generatedDecoderMs) {
            totalMs.add(elapsedMs);
            sumMs += elapsedMs;
            tokens += generatedTokens;
            decoderMs += generatedDecoderMs;
        }

        JSONObject toJson() throws Exception {
            if (totalMs.isEmpty()) {
                throw new IllegalStateException("No benchmark samples were recorded");
            }
            List<Long> sorted = new ArrayList<>(totalMs);
            Collections.sort(sorted);
            JSONObject json = new JSONObject();
            json.put("count", sorted.size());
            json.put("mean_ms", Math.round(sumMs / (double) sorted.size()));
            json.put("p50_ms", percentile(sorted, 0.50));
            json.put("p95_ms", percentile(sorted, 0.95));
            json.put("minimum_ms", sorted.get(0));
            json.put("maximum_ms", sorted.get(sorted.size() - 1));
            json.put("generated_tokens", tokens);
            json.put("decoder_ms", decoderMs);
            json.put("generation_cap_hits", cappedOutputs);
            json.put("decoder_tokens_per_second", decoderMs == 0 ? 0.0
                    : Math.round(tokens * 10000.0 / decoderMs) / 10.0);
            return json;
        }

        private static long percentile(List<Long> sorted, double quantile) {
            int index = Math.max(0,
                    Math.min(sorted.size() - 1, (int) Math.ceil(quantile * sorted.size()) - 1));
            return sorted.get(index);
        }
    }
}
