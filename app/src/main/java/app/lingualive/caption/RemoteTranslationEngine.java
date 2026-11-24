package app.lingualive.caption;

import org.json.JSONArray;
import org.json.JSONObject;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Minimal SSE client for the optional user-configured remote translator. */
final class RemoteTranslationEngine implements AutoCloseable {
    interface PartialListener {
        void onPartial(String text);
    }

    interface MonotonicClock {
        long nowMs();
    }

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 45_000;
    private static final int MAX_ERROR_BYTES = 4096;
    private static final long REQUEST_DEADLINE_MS = 30_000L;
    private static final long PARTIAL_CALLBACK_INTERVAL_MS = 40L;
    private static final MediaType JSON_MEDIA_TYPE =
            MediaType.get("application/json; charset=utf-8");

    private final String apiUrl;
    private final String model;
    private final String apiKey;
    private final RemoteApiFormat apiFormat;
    private final boolean disableReasoning;
    private final Call.Factory callFactory;
    private final MonotonicClock clock;
    private final ScheduledExecutorService watchdogScheduler;
    private final long requestDeadlineMs;
    private volatile boolean closed;
    private volatile ActiveRequest activeRequest;

    private static final class ActiveRequest {
        volatile boolean cancelled;
        volatile Call call;
    }

    RemoteTranslationEngine(String apiUrl, String model, String apiKey) {
        this(apiUrl, model, apiKey, RemoteApiFormat.ANTHROPIC_MESSAGES, true);
    }

    RemoteTranslationEngine(String apiUrl, String model, String apiKey,
                            RemoteApiFormat apiFormat) {
        this(apiUrl, model, apiKey, apiFormat, true);
    }

    RemoteTranslationEngine(String apiUrl, String model, String apiKey,
                            RemoteApiFormat apiFormat, boolean disableReasoning) {
        this(apiUrl, model, apiKey, apiFormat, disableReasoning,
                newHttpClient(),
                android.os.SystemClock::elapsedRealtime,
                newWatchdogScheduler(), REQUEST_DEADLINE_MS);
    }

    RemoteTranslationEngine(String apiUrl, String model, String apiKey,
                            Call.Factory callFactory, MonotonicClock clock,
                            ScheduledExecutorService watchdogScheduler,
                            long requestDeadlineMs) {
        this(apiUrl, model, apiKey, RemoteApiFormat.ANTHROPIC_MESSAGES,
                true, callFactory, clock, watchdogScheduler, requestDeadlineMs);
    }

    RemoteTranslationEngine(String apiUrl, String model, String apiKey,
                            RemoteApiFormat apiFormat, Call.Factory callFactory,
                            MonotonicClock clock,
                            ScheduledExecutorService watchdogScheduler,
                            long requestDeadlineMs) {
        this(apiUrl, model, apiKey, apiFormat, true, callFactory, clock,
                watchdogScheduler, requestDeadlineMs);
    }

    RemoteTranslationEngine(String apiUrl, String model, String apiKey,
                            RemoteApiFormat apiFormat, boolean disableReasoning,
                            Call.Factory callFactory, MonotonicClock clock,
                            ScheduledExecutorService watchdogScheduler,
                            long requestDeadlineMs) {
        this.apiFormat = apiFormat == null
                ? RemoteApiFormat.ANTHROPIC_MESSAGES : apiFormat;
        this.disableReasoning = disableReasoning;
        this.apiUrl = normalizeApiUrl(require(apiUrl, "远程 API 地址为空"), this.apiFormat);
        this.model = require(model, "远程模型名为空");
        this.apiKey = validatedApiKey(apiKey);
        if (!this.apiUrl.toLowerCase(java.util.Locale.ROOT).startsWith("https://")) {
            throw new IllegalArgumentException("远程 API 必须使用 HTTPS");
        }
        if (callFactory == null || clock == null || watchdogScheduler == null) {
            throw new IllegalArgumentException("远程翻译运行依赖为空");
        }
        this.callFactory = callFactory;
        this.clock = clock;
        this.watchdogScheduler = watchdogScheduler;
        this.requestDeadlineMs = Math.max(1L, requestDeadlineMs);
    }

    String translate(String source, String inputLanguage, String targetLanguage,
                     PartialListener listener) throws Exception {
        return translateWithMetrics(source, inputLanguage, targetLanguage, listener).text;
    }

    Result translateWithMetrics(String source, String inputLanguage, String targetLanguage,
                                PartialListener listener) throws Exception {
        return translateWithMetrics(source, inputLanguage, targetLanguage, listener, () -> false);
    }

    Result translateWithMetrics(String source, String inputLanguage, String targetLanguage,
                                PartialListener listener,
                                BooleanSupplier cancellationRequested) throws Exception {
        long startedAt = clock.nowMs();
        AtomicBoolean deadlineExceeded = new AtomicBoolean();
        ActiveRequest requestState = new ActiveRequest();
        activeRequest = requestState;
        Call call = null;
        ScheduledFuture<?> watchdog = null;
        try {
            checkCancelled(requestState, cancellationRequested);
            String requestJson = requestBody(source, inputLanguage, targetLanguage).toString();
            Request.Builder requestBuilder = new Request.Builder()
                    .url(apiUrl)
                    .post(RequestBody.create(requestJson, JSON_MEDIA_TYPE))
                    .header("Accept", "text/event-stream");
            if (apiFormat == RemoteApiFormat.OPENAI_RESPONSES) {
                requestBuilder.header("Authorization", "Bearer " + apiKey);
            } else {
                requestBuilder.header("x-api-key", apiKey)
                        .header("anthropic-version", "2023-06-01");
            }
            call = callFactory.newCall(requestBuilder.build());
            requestState.call = call;
            // Cancellation belongs to the controller request, not just to a published Call.
            // A stable subtitle may have superseded this draft while newCall was executing.
            checkCancelled(requestState, cancellationRequested);
            final Call deadlineCall = call;
            watchdog = watchdogScheduler.schedule(() -> {
                deadlineExceeded.set(true);
                deadlineCall.cancel();
            }, requestDeadlineMs, TimeUnit.MILLISECONDS);
            try (Response response = call.execute()) {
                long headersAt = clock.nowMs();
                ResponseBody body = response.body();
                if (!response.isSuccessful()) {
                    String detail = body == null ? "" : readError(body.byteStream(), apiKey);
                    throw new RemoteApiException(response.code(), detail);
                }
                if (body == null) {
                    throw new EOFException("远程翻译响应为空");
                }
                checkCancelled(requestState, cancellationRequested);
                StreamResult stream;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        body.byteStream(), StandardCharsets.UTF_8))) {
                    stream = readEventStream(reader, partial -> {
                        checkCancelled(requestState, cancellationRequested);
                        if (listener != null) {
                            listener.onPartial(partial);
                        }
                    }, clock, apiFormat);
                }
                checkCancelled(requestState, cancellationRequested);
                if (deadlineExceeded.get()) {
                    throw new SocketTimeoutException("远程翻译超过总时限");
                }
                String translation = stream.text;
                long finishedAt = stream.finishedAtMs;
                return new Result(translation,
                        Math.max(0L, headersAt - startedAt),
                        stream.firstDeltaAtMs < 0L
                                ? -1L : Math.max(0L, stream.firstDeltaAtMs - startedAt),
                        Math.max(0L, finishedAt - headersAt),
                        Math.max(0L, finishedAt - startedAt),
                        stream.deltaCount,
                        source == null ? 0 : source.length(),
                        translation.length(), stream.inputTokens,
                        stream.cachedInputTokens, stream.outputTokens);
            }
        } catch (Exception error) {
            if (closed || requestState.cancelled || cancellationRequested.getAsBoolean()) {
                if (call != null) {
                    call.cancel();
                }
                throw new CancellationException("远程翻译已取消");
            }
            if (deadlineExceeded.get()) {
                throw new SocketTimeoutException("远程翻译超过总时限");
            }
            throw sanitizedFailure(error);
        } finally {
            if (watchdog != null) {
                watchdog.cancel(false);
            }
            if (activeRequest == requestState) {
                activeRequest = null;
            }
        }
    }

    private void checkCancelled(ActiveRequest requestState,
                                BooleanSupplier cancellationRequested) {
        if (closed || requestState.cancelled || cancellationRequested.getAsBoolean()) {
            throw new CancellationException("远程翻译已取消");
        }
    }

    private Exception sanitizedFailure(Exception error) {
        String message = RemoteErrorSanitizer.redact(error.getMessage(), apiKey);
        if (message.isEmpty()) {
            message = error.getClass().getSimpleName();
        }
        // Do not retain a raw cause/suppressed exception containing headers or provider input.
        if (error instanceof RemoteApiException) {
            RemoteApiException apiError = (RemoteApiException) error;
            return new RemoteApiException(apiError.statusCode,
                    RemoteErrorSanitizer.redact(apiError.detail, apiKey));
        }
        if (error instanceof OutputTruncatedException) {
            return new OutputTruncatedException();
        }
        if (error instanceof CancellationException) {
            return new CancellationException(message);
        }
        if (error instanceof SocketTimeoutException) {
            return new SocketTimeoutException(message);
        }
        if (error instanceof EOFException) {
            return new EOFException(message);
        }
        if (error instanceof IOException) {
            return new IOException(message);
        }
        if (error instanceof IllegalArgumentException) {
            return new IllegalArgumentException(message);
        }
        if (error instanceof IllegalStateException) {
            return new IllegalStateException(message);
        }
        if (error instanceof InterruptedException) {
            return new InterruptedException(message);
        }
        return new Exception(message);
    }

    static StreamResult readEventStream(BufferedReader reader, PartialListener listener,
                                        MonotonicClock clock) throws Exception {
        return readEventStream(reader, listener, clock,
                RemoteApiFormat.ANTHROPIC_MESSAGES);
    }

    static StreamResult readEventStream(BufferedReader reader, PartialListener listener,
                                        MonotonicClock clock,
                                        RemoteApiFormat apiFormat) throws Exception {
        StringBuilder result = new StringBuilder();
        String completedText = "";
        long lastPartialAt = 0L;
        long firstDeltaAt = -1L;
        int deltaCount = 0;
        boolean terminalSeen = false;
        String stopReason = "";
        int inputTokens = -1;
        int cachedInputTokens = -1;
        int outputTokens = -1;
        String data;
        while ((data = readEventData(reader)) != null) {
            data = data.trim();
            if (data.isEmpty()) {
                continue;
            }
            if ("[DONE]".equals(data)) {
                if (apiFormat == RemoteApiFormat.OPENAI_RESPONSES) {
                    throw new EOFException("远程翻译流在完成事件前断开");
                }
                terminalSeen = true;
                break;
            }
            JSONObject event = new JSONObject(data);
            String type = event.optString("type");
            JSONObject usage = usagePayload(event, apiFormat);
            if (usage != null) {
                inputTokens = nonNegativeOrPrevious(
                        usage.optInt("input_tokens", -1), inputTokens);
                outputTokens = nonNegativeOrPrevious(
                        usage.optInt("output_tokens", -1), outputTokens);
                if (apiFormat == RemoteApiFormat.OPENAI_RESPONSES) {
                    JSONObject details = usage.optJSONObject("input_tokens_details");
                    if (details != null) {
                        cachedInputTokens = nonNegativeOrPrevious(
                                details.optInt("cached_tokens", -1), cachedInputTokens);
                    }
                } else {
                    cachedInputTokens = nonNegativeOrPrevious(
                            usage.optInt("cache_read_input_tokens", -1), cachedInputTokens);
                }
            }
            if (isTerminalEvent(type, apiFormat)) {
                terminalSeen = true;
                break;
            }
            if ("error".equals(type)) {
                throw streamFailure(event.optJSONObject("error"),
                        event.optString("message", "远程翻译返回错误"));
            }
            if (apiFormat == RemoteApiFormat.OPENAI_RESPONSES) {
                if ("response.failed".equals(type)) {
                    JSONObject response = event.optJSONObject("response");
                    throw streamFailure(response == null ? null
                            : response.optJSONObject("error"), "远程翻译请求失败");
                }
                if ("response.incomplete".equals(type)) {
                    JSONObject response = event.optJSONObject("response");
                    JSONObject detail = response == null ? null
                            : response.optJSONObject("incomplete_details");
                    if (detail != null && "max_output_tokens".equals(
                            detail.optString("reason", ""))) {
                        throw new OutputTruncatedException();
                    }
                    throw new IllegalStateException("远程翻译响应未完成");
                }
                if ("response.output_text.done".equals(type)) {
                    completedText = event.optString("text", "");
                    continue;
                }
            }
            if (apiFormat == RemoteApiFormat.ANTHROPIC_MESSAGES
                    && "message_delta".equals(type)) {
                JSONObject deltaPayload = event.optJSONObject("delta");
                if (deltaPayload != null) {
                    String reason = deltaPayload.optString("stop_reason", "");
                    if (!reason.isEmpty()) {
                        stopReason = reason;
                    }
                }
                continue;
            }
            String delta = textDelta(event, apiFormat);
            if (delta.isEmpty()) {
                continue;
            }
            long now = clock.nowMs();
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
        if (!terminalSeen) {
            throw new EOFException("远程翻译流在完成事件前断开");
        }
        if ("max_tokens".equals(stopReason)) {
            throw new OutputTruncatedException();
        }
        if (result.length() == 0 && !completedText.isEmpty()) {
            result.append(completedText);
        }
        String translation = result.toString().trim();
        if (listener != null && !translation.isEmpty()) {
            listener.onPartial(translation);
        }
        return new StreamResult(translation, firstDeltaAt, clock.nowMs(), deltaCount,
                inputTokens, cachedInputTokens, outputTokens);
    }

    private static String readEventData(BufferedReader reader) throws IOException {
        StringBuilder data = new StringBuilder();
        boolean hasData = false;
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                if (hasData) {
                    return data.toString();
                }
                continue;
            }
            int colon = line.indexOf(':');
            String field = colon < 0 ? line : line.substring(0, colon);
            if (!"data".equals(field)) {
                continue;
            }
            String value = colon < 0 ? "" : line.substring(colon + 1);
            if (value.startsWith(" ")) {
                value = value.substring(1);
            }
            if (hasData) {
                data.append('\n');
            }
            data.append(value);
            hasData = true;
        }
        // EOF does not dispatch an event that has no blank-line delimiter.
        return null;
    }

    private static JSONObject usagePayload(JSONObject event, RemoteApiFormat apiFormat) {
        if (event == null) {
            return null;
        }
        if (apiFormat == RemoteApiFormat.OPENAI_RESPONSES) {
            JSONObject response = event.optJSONObject("response");
            return response == null ? null : response.optJSONObject("usage");
        }
        JSONObject message = event.optJSONObject("message");
        JSONObject usage = message == null ? null : message.optJSONObject("usage");
        return usage != null ? usage : event.optJSONObject("usage");
    }

    private static int nonNegativeOrPrevious(int value, int previous) {
        return value >= 0 ? value : previous;
    }

    private JSONObject requestBody(String source, String inputLanguage,
                                   String targetLanguage) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("stream", true);
        if (apiFormat == RemoteApiFormat.OPENAI_RESPONSES) {
            body.put("max_output_tokens", 512);
            body.put("store", false);
            if (disableReasoning) {
                // DeepSeek accepts "none"; strict OpenAI Responses providers may reject it.
                body.put("reasoning", new JSONObject().put("effort", "none"));
            }
            body.put("instructions", translationInstruction(inputLanguage, targetLanguage));
            body.put("input", source == null ? "" : source.trim());
            return body;
        }
        body.put("max_tokens", 512);
        if (disableReasoning) {
            body.put("thinking", new JSONObject().put("type", "disabled"));
        }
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
                + "The user message may start with an optional \"Previous context:\" line; "
                + "it is provided only to disambiguate the subtitle and must never be "
                + "translated, repeated or echoed. When it is present, translate only the "
                + "text after \"Current subtitle:\". Return only the translation. "
                + "Preserve names, numbers, tone and punctuation. "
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
        return textDelta(event, RemoteApiFormat.ANTHROPIC_MESSAGES);
    }

    static String textDelta(JSONObject event, RemoteApiFormat apiFormat) {
        if (event == null) {
            return "";
        }
        String type = event.optString("type", "");
        if (apiFormat == RemoteApiFormat.OPENAI_RESPONSES) {
            return "response.output_text.delta".equals(type)
                    ? event.optString("delta", "") : "";
        }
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

    private static boolean isTerminalEvent(String type, RemoteApiFormat apiFormat) {
        return apiFormat == RemoteApiFormat.OPENAI_RESPONSES
                ? "response.completed".equals(type)
                : "message_stop".equals(type);
    }

    private static IllegalStateException streamFailure(JSONObject error, String fallback) {
        return new IllegalStateException(error == null
                ? fallback : error.optString("message", fallback));
    }

    private static String readError(InputStream input, String apiKey) {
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
            message = RemoteErrorSanitizer.redact(message, apiKey);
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

    private static String validatedApiKey(String value) {
        String key = require(value, "远程 API Key 为空");
        for (int index = 0; index < key.length(); index++) {
            char character = key.charAt(index);
            if (character < 0x21 || character > 0x7e) {
                throw new IllegalArgumentException("远程 API Key 包含非法字符");
            }
        }
        return key;
    }

    static String normalizeApiUrl(String value, RemoteApiFormat apiFormat) {
        String url = value == null ? "" : value.trim();
        if (apiFormat != RemoteApiFormat.OPENAI_RESPONSES || url.isEmpty()) {
            return url;
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url.endsWith("/responses") ? url : url + "/responses";
    }

    private static ScheduledExecutorService newWatchdogScheduler() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "LinguaLiveRemoteDeadline");
            thread.setDaemon(true);
            return thread;
        });
    }

    static OkHttpClient newHttpClient() {
        return new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build();
    }

    /**
     * Aborts the in-flight request without closing the engine. The blocked translate call
     * fails with a CancellationException; subsequent requests proceed normally. Used when a stable
     * subtitle supersedes an in-flight draft and must not wait for it.
     */
    void cancelActiveRequest() {
        ActiveRequest request = activeRequest;
        if (request != null) {
            request.cancelled = true;
            Call call = request.call;
            if (call != null) {
                call.cancel();
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        cancelActiveRequest();
        watchdogScheduler.shutdownNow();
    }

    static final class StreamResult {
        final String text;
        final long firstDeltaAtMs;
        final long finishedAtMs;
        final int deltaCount;
        final int inputTokens;
        final int cachedInputTokens;
        final int outputTokens;

        StreamResult(String text, long firstDeltaAtMs, long finishedAtMs, int deltaCount,
                     int inputTokens, int cachedInputTokens, int outputTokens) {
            this.text = text;
            this.firstDeltaAtMs = firstDeltaAtMs;
            this.finishedAtMs = finishedAtMs;
            this.deltaCount = deltaCount;
            this.inputTokens = inputTokens;
            this.cachedInputTokens = cachedInputTokens;
            this.outputTokens = outputTokens;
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
        final int inputTokens;
        final int cachedInputTokens;
        final int outputTokens;

        Result(String text, long headersMs, long firstDeltaMs, long streamMs, long totalMs,
               int deltaCount, int inputCharacters, int outputCharacters,
               int inputTokens, int cachedInputTokens, int outputTokens) {
            this.text = text == null ? "" : text;
            this.headersMs = headersMs;
            this.firstDeltaMs = firstDeltaMs;
            this.streamMs = streamMs;
            this.totalMs = totalMs;
            this.deltaCount = deltaCount;
            this.inputCharacters = inputCharacters;
            this.outputCharacters = outputCharacters;
            this.inputTokens = inputTokens;
            this.cachedInputTokens = cachedInputTokens;
            this.outputTokens = outputTokens;
        }
    }

    static final class RemoteApiException extends Exception {
        final int statusCode;
        final String detail;

        RemoteApiException(int statusCode, String detail) {
            super("远程 API 返回 HTTP " + statusCode
                    + (detail == null || detail.isEmpty() ? "" : "：" + detail));
            this.statusCode = statusCode;
            this.detail = detail;
        }
    }

    /** The stream ended because the server hit max_tokens; the text is incomplete. */
    static final class OutputTruncatedException extends Exception {
        OutputTruncatedException() {
            super("远程翻译输出达到长度上限，结果不完整");
        }
    }
}
