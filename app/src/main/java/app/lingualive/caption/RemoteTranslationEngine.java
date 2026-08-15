package app.lingualive.caption;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CancellationException;

/** Minimal Anthropic Messages SSE client used by the optional remote translator. */
final class RemoteTranslationEngine implements AutoCloseable {
    interface PartialListener {
        void onPartial(String text);
    }

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 45_000;
    private static final int MAX_ERROR_BYTES = 4096;
    private static final long PARTIAL_CALLBACK_INTERVAL_MS = 40L;

    private final String apiUrl;
    private final String model;
    private final String apiKey;
    private volatile boolean closed;
    private volatile HttpURLConnection activeConnection;

    RemoteTranslationEngine(String apiUrl, String model, String apiKey) {
        this.apiUrl = require(apiUrl, "远程 API 地址为空");
        this.model = require(model, "远程模型名为空");
        this.apiKey = require(apiKey, "远程 API Key 为空");
        if (!this.apiUrl.toLowerCase(java.util.Locale.ROOT).startsWith("https://")) {
            throw new IllegalArgumentException("远程 API 必须使用 HTTPS");
        }
    }

    String translate(String source, String inputLanguage, String targetLanguage,
                     PartialListener listener) throws Exception {
        return translateWithMetrics(source, inputLanguage, targetLanguage, listener).text;
    }

    Result translateWithMetrics(String source, String inputLanguage, String targetLanguage,
                                PartialListener listener) throws Exception {
        if (closed) {
            throw new CancellationException("远程翻译已关闭");
        }
        long startedAt = android.os.SystemClock.elapsedRealtime();
        HttpURLConnection connection = (HttpURLConnection) new URL(apiUrl).openConnection();
        activeConnection = connection;
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "text/event-stream");
            connection.setRequestProperty("x-api-key", apiKey);
            connection.setRequestProperty("anthropic-version", "2023-06-01");

            byte[] request = requestBody(source, inputLanguage, targetLanguage)
                    .toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(request.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(request);
            }

            int status = connection.getResponseCode();
            long headersAt = android.os.SystemClock.elapsedRealtime();
            if (status < 200 || status >= 300) {
                String detail = readError(connection.getErrorStream());
                throw new RemoteApiException(status, detail);
            }

            StringBuilder result = new StringBuilder();
            long lastPartialAt = 0L;
            long firstDeltaAt = -1L;
            int deltaCount = 0;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!closed && (line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).trim();
                    if (data.isEmpty() || "[DONE]".equals(data)) {
                        continue;
                    }
                    JSONObject event = new JSONObject(data);
                    if ("error".equals(event.optString("type"))) {
                        JSONObject error = event.optJSONObject("error");
                        throw new IllegalStateException(error == null
                                ? "远程翻译返回错误"
                                : error.optString("message", "远程翻译返回错误"));
                    }
                    String delta = textDelta(event);
                    if (delta.isEmpty()) {
                        continue;
                    }
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (firstDeltaAt < 0L) {
                        firstDeltaAt = now;
                    }
                    deltaCount++;
                    result.append(delta);
                    if (listener != null && now - lastPartialAt >= PARTIAL_CALLBACK_INTERVAL_MS) {
                        listener.onPartial(result.toString());
                        lastPartialAt = now;
                    }
                }
            }
            if (closed) {
                throw new CancellationException("远程翻译已取消");
            }
            String translation = result.toString().trim();
            if (listener != null && !translation.isEmpty()) {
                listener.onPartial(translation);
            }
            long finishedAt = android.os.SystemClock.elapsedRealtime();
            return new Result(translation,
                    Math.max(0L, headersAt - startedAt),
                    firstDeltaAt < 0L ? -1L : Math.max(0L, firstDeltaAt - startedAt),
                    Math.max(0L, finishedAt - headersAt),
                    Math.max(0L, finishedAt - startedAt),
                    deltaCount,
                    source == null ? 0 : source.length(),
                    translation.length());
        } finally {
            activeConnection = null;
            connection.disconnect();
        }
    }

    private JSONObject requestBody(String source, String inputLanguage,
                                   String targetLanguage) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("max_tokens", 512);
        body.put("stream", true);
        body.put("thinking", new JSONObject().put("type", "disabled"));
        body.put("system", translationInstruction(inputLanguage, targetLanguage));
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject()
                .put("role", "user")
                .put("content", source == null ? "" : source.trim()));
        body.put("messages", messages);
        return body;
    }

    private static String translationInstruction(String inputLanguage, String targetLanguage) {
        return "Translate live subtitles from " + languageName(inputLanguage)
                + " to " + languageName(targetLanguage) + ". "
                + "Return only the translation. Preserve names, numbers, tone and punctuation. "
                + "Do not explain, summarize or invent text that the speaker has not completed.";
    }

    private static String languageName(String code) {
        if (code == null) {
            return "the detected language";
        }
        switch (code.toLowerCase(java.util.Locale.ROOT)) {
            case "zh":
            case "zh-cn":
                return "Simplified Chinese";
            case "yue":
                return "Cantonese";
            case "en":
                return "English";
            case "ja":
                return "Japanese";
            case "ko":
                return "Korean";
            case "auto":
            default:
                return "the detected language";
        }
    }

    static String textDelta(JSONObject event) {
        if (event == null) {
            return "";
        }
        String type = event.optString("type", "");
        if ("content_block_delta".equals(type)) {
            JSONObject delta = event.optJSONObject("delta");
            return delta != null && "text_delta".equals(delta.optString("type"))
                    ? delta.optString("text", "") : "";
        }
        if ("content_block_start".equals(type)) {
            JSONObject block = event.optJSONObject("content_block");
            return block != null && "text".equals(block.optString("type"))
                    ? block.optString("text", "") : "";
        }
        return "";
    }

    private static String readError(InputStream input) {
        if (input == null) {
            return "";
        }
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[512];
            int total = 0;
            int count;
            while (total < MAX_ERROR_BYTES
                    && (count = stream.read(buffer, 0,
                    Math.min(buffer.length, MAX_ERROR_BYTES - total))) != -1) {
                output.write(buffer, 0, count);
                total += count;
            }
            String raw = output.toString(StandardCharsets.UTF_8.name()).trim();
            if (raw.isEmpty()) {
                return "";
            }
            JSONObject json = new JSONObject(raw);
            JSONObject error = json.optJSONObject("error");
            String message = error == null ? json.optString("message", "")
                    : error.optString("message", "");
            return message.length() > 240 ? message.substring(0, 240) : message;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String require(String value, String message) {
        String result = value == null ? "" : value.trim();
        if (result.isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return result;
    }

    @Override
    public void close() {
        closed = true;
        HttpURLConnection connection = activeConnection;
        if (connection != null) {
            connection.disconnect();
        }
    }

    static final class Result {
        final String text;
        final long headersMs;
        final long firstDeltaMs;
        final long streamMs;
        final long totalMs;
        final int deltaCount;
        final int inputCharacters;
        final int outputCharacters;

        Result(String text, long headersMs, long firstDeltaMs, long streamMs, long totalMs,
               int deltaCount, int inputCharacters, int outputCharacters) {
            this.text = text == null ? "" : text;
            this.headersMs = headersMs;
            this.firstDeltaMs = firstDeltaMs;
            this.streamMs = streamMs;
            this.totalMs = totalMs;
            this.deltaCount = deltaCount;
            this.inputCharacters = inputCharacters;
            this.outputCharacters = outputCharacters;
        }
    }

    static final class RemoteApiException extends Exception {
        final int statusCode;

        RemoteApiException(int statusCode, String detail) {
            super("远程 API 返回 HTTP " + statusCode
                    + (detail == null || detail.isEmpty() ? "" : "：" + detail));
            this.statusCode = statusCode;
        }
    }
}
