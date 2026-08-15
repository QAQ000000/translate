package app.lingualive.caption;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Test-only fixed-window offline ASR benchmark. It is never packaged into production. */
final class OfflineAsrBenchmarkProbe {
    private static final int SAMPLE_RATE = 16000;

    private OfflineAsrBenchmarkProbe() {
    }

    static void run(Context target, Bundle arguments, Bundle resultBundle) throws Exception {
        File externalRoot = target.getExternalFilesDir(null);
        if (externalRoot == null) {
            throw new IllegalStateException("External app files directory is unavailable");
        }
        String modelName = safeName(required(arguments, "model"), "model");
        String entryName = safeName(required(arguments, "entry"), "entry");
        String audioName = safeName(required(arguments, "audio"), "audio");
        String reportName = safeName(value(arguments, "report", "offline-asr-benchmark.json"),
                "report");
        String language = value(arguments, "source_language", "ja");
        String engineName = value(arguments, "engine", "onnxruntime");
        String format = value(arguments, "format", "onnx");
        int windowMs = boundedInt(arguments, "window_ms", 10000, 1000, 30000);
        long cpuMask = parseMask(value(arguments, "cpu_mask", "0x70"));

        File modelDirectory = child(new File(externalRoot, "models/asr"), modelName);
        File modelFile = child(modelDirectory, entryName);
        File audioFile = child(new File(externalRoot, "benchmarks/input"), audioName);
        if (!modelFile.isFile() || modelFile.length() <= 0L) {
            throw new IllegalArgumentException("Model entry is missing: " + modelFile);
        }
        if (!audioFile.isFile() || audioFile.length() <= 0L || (audioFile.length() & 1L) != 0L) {
            throw new IllegalArgumentException("PCM input is missing or invalid: " + audioFile);
        }

        JSONObject report = new JSONObject();
        report.put("schema", 1);
        report.put("engine", engineName);
        report.put("format", format);
        report.put("model", modelName);
        report.put("entry", entryName);
        report.put("audio", audioName);
        report.put("sample_rate", SAMPLE_RATE);
        report.put("window_ms", windowMs);
        report.put("source_language", language);
        report.put("cpu_mask", String.format("0x%x", cpuMask));
        report.put("threads", Long.bitCount(cpuMask));
        report.put("device", deviceJson());

        JSONArray windows = new JSONArray();
        List<Long> inferenceTimes = new ArrayList<>();
        int windowSamples = SAMPLE_RATE * windowMs / 1000;
        long audioSamples = 0L;
        long inferenceMs = 0L;
        long loadStartedAt = SystemClock.elapsedRealtime();
        try (SpeechRecognitionEngine engine = SpeechRecognitionEngine.open(
                engineName, format, modelDirectory, modelFile, language, cpuMask);
             BufferedInputStream input = new BufferedInputStream(new FileInputStream(audioFile))) {
            report.put("cold_load_ms", SystemClock.elapsedRealtime() - loadStartedAt);
            byte[] bytes = new byte[windowSamples * 2];
            int index = 0;
            int read;
            while ((read = readChunk(input, bytes)) > 0) {
                int sampleCount = read / 2;
                short[] samples = new short[sampleCount];
                for (int sample = 0; sample < sampleCount; sample++) {
                    int offset = sample * 2;
                    samples[sample] = (short) ((bytes[offset] & 0xff)
                            | (bytes[offset + 1] << 8));
                }
                long startedAt = SystemClock.elapsedRealtime();
                String text = engine.transcribe(samples, sampleCount);
                long elapsedMs = SystemClock.elapsedRealtime() - startedAt;
                inferenceTimes.add(elapsedMs);
                inferenceMs += elapsedMs;
                JSONObject window = new JSONObject();
                window.put("index", ++index);
                window.put("start_audio_ms", audioSamples * 1000L / SAMPLE_RATE);
                audioSamples += sampleCount;
                window.put("end_audio_ms", audioSamples * 1000L / SAMPLE_RATE);
                window.put("inference_ms", elapsedMs);
                window.put("text", text);
                windows.put(window);
            }
        }

        Collections.sort(inferenceTimes);
        long audioDurationMs = audioSamples * 1000L / SAMPLE_RATE;
        JSONObject metrics = new JSONObject();
        metrics.put("audio_duration_ms", audioDurationMs);
        metrics.put("inference_ms", inferenceMs);
        metrics.put("inference_realtime_factor", ratio(inferenceMs, audioDurationMs));
        metrics.put("windows", inferenceTimes.size());
        metrics.put("window_p50_ms", percentile(inferenceTimes, 0.50));
        metrics.put("window_p95_ms", percentile(inferenceTimes, 0.95));
        metrics.put("window_max_ms", inferenceTimes.isEmpty()
                ? 0L : inferenceTimes.get(inferenceTimes.size() - 1));
        report.put("metrics", metrics);
        report.put("window_results", windows);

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
        resultBundle.putLong("audio_duration_ms", audioDurationMs);
        resultBundle.putLong("inference_ms", inferenceMs);
        resultBundle.putFloat("inference_realtime_factor",
                (float) ratio(inferenceMs, audioDurationMs));
        resultBundle.putInt("windows", inferenceTimes.size());
    }

    private static int readChunk(BufferedInputStream input, byte[] target) throws Exception {
        int count = 0;
        while (count < target.length) {
            int read = input.read(target, count, target.length - count);
            if (read < 0) {
                break;
            }
            count += read;
        }
        return count - (count & 1);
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
        if (!candidate.getPath().startsWith(canonicalParent.getPath() + File.separator)) {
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

    private static String safeName(String value, String label) {
        if (!value.matches("[A-Za-z0-9._-]+") || value.equals(".") || value.equals("..")) {
            throw new IllegalArgumentException("Invalid " + label + ": " + value);
        }
        return value;
    }

    private static int boundedInt(Bundle arguments, String name, int fallback,
                                  int minimum, int maximum) {
        String raw = arguments.getString(name);
        int result = raw == null || raw.trim().isEmpty() ? fallback : Integer.parseInt(raw);
        if (result < minimum || result > maximum) {
            throw new IllegalArgumentException(name + " must be between "
                    + minimum + " and " + maximum);
        }
        return result;
    }

    private static long parseMask(String value) {
        String normalized = value.trim().toLowerCase();
        long result = normalized.startsWith("0x")
                ? Long.parseUnsignedLong(normalized.substring(2), 16)
                : Long.parseLong(normalized);
        if (result == 0L) {
            throw new IllegalArgumentException("cpu_mask must select at least one core");
        }
        return result;
    }

    private static long percentile(List<Long> sorted, double quantile) {
        if (sorted.isEmpty()) {
            return 0L;
        }
        int index = Math.max(0, Math.min(sorted.size() - 1,
                (int) Math.ceil(quantile * sorted.size()) - 1));
        return sorted.get(index);
    }

    private static double ratio(long numerator, long denominator) {
        return denominator <= 0L ? 0.0 : (double) numerator / denominator;
    }
}
