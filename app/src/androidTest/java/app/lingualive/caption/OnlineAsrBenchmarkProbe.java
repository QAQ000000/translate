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

/** Test-only streaming Zipformer benchmark. It is never packaged into the production APK. */
final class OnlineAsrBenchmarkProbe {
    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK_SAMPLES = 1600;

    private OnlineAsrBenchmarkProbe() {
    }

    static void run(Context target, Bundle arguments, Bundle resultBundle) throws Exception {
        File externalRoot = target.getExternalFilesDir(null);
        if (externalRoot == null) {
            throw new IllegalStateException("External app files directory is unavailable");
        }
        String modelName = safeName(required(arguments, "model"), "model");
        String entryName = safeName(required(arguments, "entry"), "entry");
        String audioName = safeName(required(arguments, "audio"), "audio");
        String reportName = safeName(value(arguments, "report", "online-asr-benchmark.json"),
                "report");
        long cpuMask = parseMask(value(arguments, "cpu_mask", "0x70"));

        File modelDirectory = child(new File(externalRoot, "models/asr"), modelName);
        File modelFile = child(modelDirectory, entryName);
        File audioFile = child(new File(externalRoot, "benchmarks/input"), audioName);
        if (!modelFile.isFile() || modelFile.length() <= 0L) {
            throw new IllegalArgumentException("Model entry is missing: " + modelFile);
        }
        if (!audioFile.isFile() || audioFile.length() <= 0L) {
            throw new IllegalArgumentException("PCM input is missing: " + audioFile);
        }
        if ((audioFile.length() & 1L) != 0L) {
            throw new IllegalArgumentException("PCM input must contain 16-bit samples");
        }

        JSONObject report = new JSONObject();
        report.put("schema", 1);
        report.put("engine", "sherpa-onnx-online-transducer");
        report.put("model", modelName);
        report.put("entry", entryName);
        report.put("audio", audioName);
        report.put("audio_bytes", audioFile.length());
        report.put("sample_rate", SAMPLE_RATE);
        report.put("chunk_ms", CHUNK_SAMPLES * 1000 / SAMPLE_RATE);
        report.put("cpu_mask", String.format("0x%x", cpuMask));
        report.put("threads", Long.bitCount(cpuMask));
        report.put("device", deviceJson());
        report.put("started_at_epoch_ms", System.currentTimeMillis());

        long loadStartedAt = SystemClock.elapsedRealtimeNanos();
        long audioSamples = 0L;
        long totalDecodeMs = 0L;
        long totalDecodeSteps = 0L;
        long firstPartialAudioMs = -1L;
        long firstPartialWallMs = -1L;
        int partialChanges = 0;
        int endpointCount = 0;
        int nonEmptyEndpointCount = 0;
        String previousText = "";
        List<Long> chunkDecodeTimes = new ArrayList<>();
        JSONArray endpoints = new JSONArray();
        long processingStartedAt;
        long processingFinishedAt;
        try (OnlineZipformerEngine engine =
                     new OnlineZipformerEngine(modelDirectory, modelFile, cpuMask);
             BufferedInputStream input = new BufferedInputStream(new FileInputStream(audioFile))) {
            report.put("cold_load_ms", milliseconds(
                    SystemClock.elapsedRealtimeNanos() - loadStartedAt));
            processingStartedAt = SystemClock.elapsedRealtime();
            byte[] bytes = new byte[CHUNK_SAMPLES * 2];
            int read;
            while ((read = readChunk(input, bytes)) > 0) {
                int sampleCount = read / 2;
                short[] samples = new short[sampleCount];
                for (int index = 0; index < sampleCount; index++) {
                    int offset = index * 2;
                    samples[index] = (short) ((bytes[offset] & 0xff)
                            | (bytes[offset + 1] << 8));
                }
                StreamingSpeechRecognitionEngine.Update update =
                        engine.acceptAudio(samples, sampleCount);
                audioSamples += sampleCount;
                totalDecodeMs += update.decodeMs;
                totalDecodeSteps += update.decodeSteps;
                chunkDecodeTimes.add(update.decodeMs);
                long audioMs = audioSamples * 1000L / SAMPLE_RATE;
                if (!update.text.isEmpty() && firstPartialAudioMs < 0L) {
                    firstPartialAudioMs = audioMs;
                    firstPartialWallMs = SystemClock.elapsedRealtime() - processingStartedAt;
                }
                if (!update.text.equals(previousText)) {
                    partialChanges++;
                    previousText = update.text;
                }
                if (update.endpoint) {
                    JSONObject endpoint = new JSONObject();
                    endpoint.put("index", ++endpointCount);
                    endpoint.put("audio_ms", audioMs);
                    endpoint.put("wall_ms",
                            SystemClock.elapsedRealtime() - processingStartedAt);
                    endpoint.put("text", update.text);
                    endpoints.put(endpoint);
                    if (!update.text.trim().isEmpty()) {
                        nonEmptyEndpointCount++;
                    }
                    engine.resetStream();
                    previousText = "";
                }
            }
            processingFinishedAt = SystemClock.elapsedRealtime();
        }

        long audioDurationMs = audioSamples * 1000L / SAMPLE_RATE;
        long processingMs = processingFinishedAt - processingStartedAt;
        Collections.sort(chunkDecodeTimes);
        JSONObject metrics = new JSONObject();
        metrics.put("audio_duration_ms", audioDurationMs);
        metrics.put("processing_ms", processingMs);
        metrics.put("decode_ms", totalDecodeMs);
        metrics.put("realtime_factor", ratio(processingMs, audioDurationMs));
        metrics.put("decode_realtime_factor", ratio(totalDecodeMs, audioDurationMs));
        metrics.put("decode_steps", totalDecodeSteps);
        metrics.put("decode_steps_per_second", rate(totalDecodeSteps, totalDecodeMs));
        metrics.put("first_partial_audio_ms", firstPartialAudioMs);
        metrics.put("first_partial_wall_ms", firstPartialWallMs);
        metrics.put("partial_changes", partialChanges);
        metrics.put("endpoints", endpointCount);
        metrics.put("non_empty_endpoints", nonEmptyEndpointCount);
        metrics.put("empty_endpoints", endpointCount - nonEmptyEndpointCount);
        metrics.put("chunk_decode_p50_ms", percentile(chunkDecodeTimes, 0.50));
        metrics.put("chunk_decode_p95_ms", percentile(chunkDecodeTimes, 0.95));
        metrics.put("chunk_decode_max_ms", chunkDecodeTimes.isEmpty()
                ? 0L : chunkDecodeTimes.get(chunkDecodeTimes.size() - 1));
        report.put("metrics", metrics);
        report.put("endpoint_results", endpoints);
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
        resultBundle.putLong("audio_duration_ms", audioDurationMs);
        resultBundle.putLong("processing_ms", processingMs);
        resultBundle.putFloat("realtime_factor", (float) ratio(processingMs, audioDurationMs));
        resultBundle.putFloat("decode_steps_per_second",
                (float) rate(totalDecodeSteps, totalDecodeMs));
        resultBundle.putLong("first_partial_audio_ms", firstPartialAudioMs);
        resultBundle.putInt("endpoints", endpointCount);
        resultBundle.putInt("non_empty_endpoints", nonEmptyEndpointCount);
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

    private static String safeName(String value, String label) {
        if (value.contains("/") || value.contains("\\") || value.contains("..")) {
            throw new IllegalArgumentException(label + " must be a single safe path segment");
        }
        return value;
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

    private static long milliseconds(long elapsedNanos) {
        return Math.round(elapsedNanos / 1_000_000.0);
    }

    private static long percentile(List<Long> sorted, double percentile) {
        if (sorted.isEmpty()) {
            return 0L;
        }
        int index = (int) Math.ceil(percentile * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static double rate(long count, long elapsedMs) {
        return elapsedMs <= 0L ? 0.0 : count * 1000.0 / elapsedMs;
    }

    private static double ratio(long numerator, long denominator) {
        return denominator <= 0L ? 0.0 : (double) numerator / denominator;
    }
}
