package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;
import okio.Buffer;
import okio.Okio;
import okio.Timeout;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicReference;

public final class RemoteTranslationEngineTest {
    @Test
    public void rejectsInvalidKeysWithOnlyAFixedMessageForBothFormats() {
        for (RemoteApiFormat format : RemoteApiFormat.values()) {
            for (String suffix : new String[] {"\u200b", "\r\nInjected: value", "\tinside"}) {
                ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
                try {
                    new RemoteTranslationEngine("https://example.test/messages", "test-model",
                            "synthetic-invalid-key" + suffix, format,
                            request -> { throw new AssertionError("must not construct a Call"); },
                            RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
                    fail("Expected key validation");
                } catch (IllegalArgumentException expected) {
                    assertEquals("远程 API Key 包含非法字符", expected.getMessage());
                    assertFalse(expected.toString().contains("synthetic-invalid-key"));
                    assertNull(expected.getCause());
                } finally {
                    scheduler.shutdownNow();
                }
            }
        }
    }

    @Test
    public void productionClientDisablesAllAutomaticRedirects() {
        okhttp3.OkHttpClient client = RemoteTranslationEngine.newHttpClient();
        assertFalse(client.followRedirects());
        assertFalse(client.followSslRedirects());
    }

    @Test
    public void httpErrorsRedactKnownKeyBeforeTruncationAndKeepStatus() throws Exception {
        String key = "synthetic-secret-" + "k".repeat(80);
        String detail = "provider rejected: " + "x".repeat(180) + key + " retry later";
        String body = new JSONObject().put("error",
                new JSONObject().put("message", detail)).toString();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", key,
                request -> new FakeCall(new ByteArrayInputStream(
                        body.getBytes(StandardCharsets.UTF_8)), request, 401),
                RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
        try {
            engine.translate("source", "en", "zh", null);
            fail("Expected HTTP error");
        } catch (RemoteTranslationEngine.RemoteApiException expected) {
            assertEquals(401, expected.statusCode);
            assertTrue(expected.getMessage().contains("HTTP 401"));
            assertTrue(expected.getMessage().contains("provider rejected"));
            assertFalse(expected.getMessage().contains("synthetic-secret"));
            assertNull(expected.getCause());
        } finally {
            engine.close();
        }
    }

    @Test
    public void streamErrorsReachFailureAndTraceWithoutKnownCredential() throws Exception {
        String key = "synthetic-stream-credential";
        for (RemoteApiFormat format : RemoteApiFormat.values()) {
            JSONObject error = new JSONObject().put("message", "provider rejected " + key);
            JSONObject event = format == RemoteApiFormat.OPENAI_RESPONSES
                    ? new JSONObject().put("type", "response.failed")
                            .put("response", new JSONObject().put("error", error))
                    : new JSONObject().put("type", "error").put("error", error);
            String stream = "data: " + event + "\n\n";
            ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
            RemoteTranslationEngine engine = new RemoteTranslationEngine(
                    "https://example.test/messages", "test-model", key, format,
                    request -> new FakeCall(new ByteArrayInputStream(
                            stream.getBytes(StandardCharsets.UTF_8)), request),
                    RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
            try {
                engine.translate("source", "en", "zh", null);
                fail("Expected stream error");
            } catch (IllegalStateException expected) {
                assertFalse(expected.getMessage().contains(key));
                assertTrue(expected.getMessage().contains("provider rejected"));
                assertNull(expected.getCause());
                RealtimeTranslationController.Failure failure =
                        RealtimeTranslationController.failure(
                                RealtimeTranslationController.FailurePhase.INFERENCE,
                                expected, 7L, "source", key);
                assertFalse(failure.message.contains(key));
                String trace = DiagnosticTrace.translationFailureSummary(failure);
                assertFalse(trace.contains(key));
                assertTrue(trace.contains("provider rejected"));
            } finally {
                engine.close();
            }
        }
    }

    @Test
    public void requestConstructionErrorsDoNotRetainRawCredentialsOrCauses() throws Exception {
        String key = "synthetic-construction-secret";
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", key,
                request -> {
                    IllegalArgumentException error = new IllegalArgumentException(
                            "bad request " + key, new IOException("inner " + key));
                    error.addSuppressed(new IOException("suppressed " + key));
                    throw error;
                }, RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
        try {
            engine.translate("source", "en", "zh", null);
            fail("Expected request construction error");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("bad request"));
            assertFalse(expected.toString().contains(key));
            assertNull(expected.getCause());
            assertEquals(0, expected.getSuppressed().length);
        } finally {
            engine.close();
        }
    }

    @Test
    public void requestCancelledBeforePublicationDoesNotCreateACallOrPoisonNextRequest()
            throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key",
                request -> {
                    calls.incrementAndGet();
                    return new FakeCall(new ByteArrayInputStream(
                            "data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8)), request);
                }, RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
        try {
            try {
                engine.translateWithMetrics("old", "en", "zh", null, () -> true);
                fail("Expected request cancellation");
            } catch (CancellationException expected) {
                assertEquals(0, calls.get());
            }
            assertEquals("", engine.translate("new", "en", "zh", null));
            assertEquals(1, calls.get());
        } finally {
            engine.close();
        }
    }

    @Test
    public void cancelActiveRequestPersistsWhileFactoryHasNotPublishedCall() throws Exception {
        CountDownLatch creating = new CountDownLatch(1);
        CountDownLatch publish = new CountDownLatch(1);
        FakeCall call = new FakeCall(new ByteArrayInputStream(
                "data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8)));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key", request -> {
                    creating.countDown();
                    try {
                        if (!publish.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("publish barrier timed out");
                        }
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("test interrupted", error);
                    }
                    return call;
                }, RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
        Thread worker = new Thread(() -> {
            try {
                engine.translate("draft", "en", "zh", null);
            } catch (Throwable error) {
                failure.set(error);
            }
        }, "cancel-before-publication-test");
        try {
            worker.start();
            assertTrue(creating.await(5, TimeUnit.SECONDS));
            engine.cancelActiveRequest();
            publish.countDown();
            worker.join(5_000L);
            assertFalse(worker.isAlive());
            assertTrue(failure.get() instanceof CancellationException);
            assertTrue(call.isCanceled());
            assertFalse(call.isExecuted());
        } finally {
            publish.countDown();
            engine.close();
            worker.join(1_000L);
        }
    }

    @Test
    public void cancellationSuppressesLaterPartialAndFinalCallbacks() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        AtomicInteger partials = new AtomicInteger();
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"draft\"}}\n\n"
                + "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\" late\"}}\n\n"
                + "data: {\"type\":\"message_stop\"}\n\n";
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key",
                request -> new FakeCall(new ByteArrayInputStream(
                        stream.getBytes(StandardCharsets.UTF_8)), request),
                RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
        try {
            engine.translateWithMetrics("draft", "en", "zh", text -> {
                partials.incrementAndGet();
                cancelled.set(true);
            }, cancelled::get);
            fail("Expected cancellation before a final result");
        } catch (CancellationException expected) {
            assertEquals(1, partials.get());
        } finally {
            engine.close();
        }
    }

    @Test
    public void combinesDataLinesAndIgnoresCommentsUntilEventDelimiter() throws Exception {
        String stream = ": heartbeat\r\n\r\n"
                + "event: content_block_delta\r\n"
                + "id: first\r\n"
                + "data: {\"type\":\"content_block_delta\",\r\n"
                + ": comment between data fields\r\n"
                + "data:\r\n"
                + "data: \"delta\":{\"type\":\"text_delta\",\"text\":\"多行事件\"}}\r\n\r\n"
                + "data: {\"type\":\r\n"
                + "data: \"message_stop\"}\r\n\r\n";
        assertEquals("多行事件", readStream(stream).text);
    }

    @Test
    public void responsesMultiLineCompletionStillRequiresCompletedEvent() throws Exception {
        String stream = "event: response.output_text.delta\n"
                + "data:{\"type\":\"response.output_text.delta\",\n"
                + "data: \"delta\":\"译文\"}\n\n"
                + "data: {\"type\":\"response.completed\",\n"
                + "data: \"response\":{\"usage\":{\"input_tokens\":9,\"output_tokens\":2}}}\n\n";
        RemoteTranslationEngine.StreamResult result = readResponsesStream(stream);
        assertEquals("译文", result.text);
        assertEquals(9, result.inputTokens);
        assertEquals(2, result.outputTokens);
    }

    @Test
    public void eofDoesNotDispatchAnUnterminatedEvent() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"半截\"}}\n\n"
                + "data: {\"type\":\"message_stop\"}\n";
        try {
            readStream(stream);
            fail("Expected missing delimited completion event");
        } catch (EOFException expected) {
            assertTrue(expected.getMessage().contains("完成事件前断开"));
        }
    }

    @Test
    public void rejectsPlainHttpEndpoint() {
        try {
            new RemoteTranslationEngine("http://example.test/messages", "test-model", "test-key");
            fail("Expected HTTPS validation failure");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("HTTPS"));
        }
    }

    @Test
    public void extractsAnthropicTextDelta() throws Exception {
        JSONObject event = new JSONObject()
                .put("type", "content_block_delta")
                .put("delta", new JSONObject()
                        .put("type", "text_delta")
                        .put("text", "实时译文"));

        assertEquals("实时译文", RemoteTranslationEngine.textDelta(event));
    }

    @Test
    public void ignoresThinkingDelta() throws Exception {
        JSONObject event = new JSONObject()
                .put("type", "content_block_delta")
                .put("delta", new JSONObject()
                        .put("type", "thinking_delta")
                        .put("thinking", "hidden"));

        assertEquals("", RemoteTranslationEngine.textDelta(event));
    }

    @Test
    public void extractsTextFromContentBlockStart() throws Exception {
        JSONObject event = new JSONObject()
                .put("type", "content_block_start")
                .put("content_block", new JSONObject()
                        .put("type", "text")
                        .put("text", "开始"));

        assertEquals("开始", RemoteTranslationEngine.textDelta(event));
    }

    @Test
    public void extractsOpenAiResponsesTextDelta() throws Exception {
        JSONObject event = new JSONObject()
                .put("type", "response.output_text.delta")
                .put("delta", "实时译文");

        assertEquals("实时译文", RemoteTranslationEngine.textDelta(
                event, RemoteApiFormat.OPENAI_RESPONSES));
    }

    @Test
    public void openAiBaseUrlResolvesToResponsesEndpoint() {
        assertEquals("https://api.deepseek.com/responses",
                RemoteTranslationEngine.normalizeApiUrl(
                        "https://api.deepseek.com/", RemoteApiFormat.OPENAI_RESPONSES));
        assertEquals("https://api.openai.com/v1/responses",
                RemoteTranslationEngine.normalizeApiUrl(
                        "https://api.openai.com/v1/responses",
                        RemoteApiFormat.OPENAI_RESPONSES));
        assertEquals("https://api.deepseek.com/anthropic/v1/messages",
                RemoteTranslationEngine.normalizeApiUrl(
                        "https://api.deepseek.com/anthropic/v1/messages",
                        RemoteApiFormat.ANTHROPIC_MESSAGES));
    }

    @Test
    public void openAiDoneTextDoesNotDuplicateStreamedDeltas() throws Exception {
        String stream = "data: {\"type\":\"response.output_text.delta\","
                + "\"delta\":\"完整\"}\n\n"
                + "data: {\"type\":\"response.output_text.done\","
                + "\"text\":\"完整\"}\n\n"
                + "data: {\"type\":\"response.completed\",\"response\":{}}\n\n";

        RemoteTranslationEngine.StreamResult result = readResponsesStream(stream);

        assertEquals("完整", result.text);
        assertEquals(1, result.deltaCount);
    }

    @Test
    public void openAiDoneTextIsFallbackWhenGatewayOmitsDeltas() throws Exception {
        String stream = "data: {\"type\":\"response.output_text.done\","
                + "\"text\":\"完整译文\"}\n\n"
                + "data: {\"type\":\"response.completed\",\"response\":{}}\n\n";

        assertEquals("完整译文", readResponsesStream(stream).text);
    }

    @Test
    public void readsOpenAiResponsesCachedTokenUsageFromTerminalEvent() throws Exception {
        String stream = "data: {\"type\":\"response.output_text.delta\","
                + "\"delta\":\"译文\"}\n\n"
                + "data: {\"type\":\"response.completed\",\"response\":{"
                + "\"usage\":{\"input_tokens\":1200,\"output_tokens\":8,"
                + "\"input_tokens_details\":{\"cached_tokens\":1024}}}}\n\n";

        RemoteTranslationEngine.StreamResult result = readResponsesStream(stream);

        assertEquals(1200, result.inputTokens);
        assertEquals(1024, result.cachedInputTokens);
        assertEquals(8, result.outputTokens);
    }

    @Test
    public void rejectsOpenAiIncompleteMaxOutputTokens() throws Exception {
        String stream = "data: {\"type\":\"response.output_text.delta\","
                + "\"delta\":\"半截\"}\n\n"
                + "data: {\"type\":\"response.incomplete\",\"response\":{"
                + "\"incomplete_details\":{\"reason\":\"max_output_tokens\"}}}\n\n";

        try {
            readResponsesStream(stream);
            fail("Expected OutputTruncatedException");
        } catch (RemoteTranslationEngine.OutputTruncatedException expected) {
            assertTrue(expected.getMessage().contains("长度上限"));
        }
    }

    @Test
    public void openAiResponsesRequestUsesBearerAuthAndResponsesBody() throws Exception {
        String stream = "data: {\"type\":\"response.completed\",\"response\":{}}\n\n";
        AtomicReference<Request> captured = new AtomicReference<>();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://api.example.test/v1", "test-model", "test-key",
                RemoteApiFormat.OPENAI_RESPONSES,
                request -> {
                    captured.set(request);
                    return new FakeCall(new ByteArrayInputStream(
                            stream.getBytes(StandardCharsets.UTF_8)), request);
                }, RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
        try {
            engine.translate("Current subtitle: hello", "en", "zh", null);
            Request request = captured.get();
            assertEquals("https://api.example.test/v1/responses", request.url().toString());
            assertEquals("Bearer test-key", request.header("Authorization"));
            assertEquals(null, request.header("x-api-key"));
            Buffer buffer = new Buffer();
            request.body().writeTo(buffer);
            JSONObject body = new JSONObject(buffer.readUtf8());
            assertEquals("test-model", body.getString("model"));
            assertEquals("Current subtitle: hello", body.getString("input"));
            assertEquals(true, body.getBoolean("stream"));
            assertEquals(false, body.getBoolean("store"));
            assertEquals(512, body.getInt("max_output_tokens"));
            assertEquals("none", body.getJSONObject("reasoning").getString("effort"));
            assertTrue(body.getString("instructions").contains("Return only the translation"));
        } finally {
            engine.close();
        }
    }

    @Test
    public void omitsReasoningControlsWhenSuppressionIsDisabled() throws Exception {
        for (RemoteApiFormat format : RemoteApiFormat.values()) {
            AtomicReference<Request> captured = new AtomicReference<>();
            ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
            RemoteTranslationEngine engine = new RemoteTranslationEngine(
                    "https://api.example.test/v1", "test-model", "test-key", format, false,
                    request -> {
                        captured.set(request);
                        String terminal = format == RemoteApiFormat.OPENAI_RESPONSES
                                ? "data: {\"type\":\"response.completed\",\"response\":{}}\n\n"
                                : "data: [DONE]\n\n";
                        return new FakeCall(new ByteArrayInputStream(
                                terminal.getBytes(StandardCharsets.UTF_8)), request);
                    }, RemoteTranslationEngineTest::nowMs, scheduler, 10_000L);
            try {
                engine.translate("hello", "en", "zh", null);
                Buffer buffer = new Buffer();
                captured.get().body().writeTo(buffer);
                JSONObject body = new JSONObject(buffer.readUtf8());
                assertEquals(format + " must omit reasoning", false, body.has("reasoning"));
                assertEquals(format + " must omit thinking", false, body.has("thinking"));
            } finally {
                engine.close();
            }
        }
    }

    @Test
    public void rejectsDeltaWhenStreamEndsBeforeTerminalEvent() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"半截\"}}\n\n";

        try {
            readStream(stream);
            fail("Expected EOFException");
        } catch (EOFException expected) {
            assertTrue(expected.getMessage().contains("完成事件前断开"));
        }
    }

    @Test
    public void acceptsMessageStopAsTerminalEvent() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"完整\"}}\n\n"
                + "data: {\"type\":\"message_stop\"}\n\n";

        RemoteTranslationEngine.StreamResult result = readStream(stream);

        assertEquals("完整", result.text);
        assertEquals(1, result.deltaCount);
    }

    @Test
    public void readsAnthropicCompatibleCachedTokenUsage() throws Exception {
        String stream = "data: {\"type\":\"message_start\",\"message\":{"
                + "\"usage\":{\"input_tokens\":140,"
                + "\"cache_read_input_tokens\":96}}}\n\n"
                + "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"译文\"}}\n\n"
                + "data: {\"type\":\"message_delta\",\"usage\":{"
                + "\"output_tokens\":7}}\n\n"
                + "data: {\"type\":\"message_stop\"}\n\n";

        RemoteTranslationEngine.StreamResult result = readStream(stream);

        assertEquals(140, result.inputTokens);
        assertEquals(96, result.cachedInputTokens);
        assertEquals(7, result.outputTokens);
    }

    @Test
    public void acceptsDoneMarkerAsTerminalEvent() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"兼容\"}}\n\n"
                + "data: [DONE]\n\n";

        assertEquals("兼容", readStream(stream).text);
    }

    @Test
    public void responsesRejectsDoneMarkerWithoutCompletedEvent() throws Exception {
        String[] prefixes = {
                "",
                "data: {\"type\":\"response.output_text.delta\",\"delta\":\"半截\"}\n\n",
                "data: {\"type\":\"response.output_text.done\",\"text\":\"半截\"}\n\n"
        };
        for (String prefix : prefixes) {
            try {
                RemoteTranslationEngine.readEventStream(
                        new BufferedReader(new StringReader(prefix + "data: [DONE]\n\n")),
                        null, RemoteTranslationEngineTest::nowMs,
                        RemoteApiFormat.OPENAI_RESPONSES);
                fail("Responses requires response.completed");
            } catch (EOFException expected) {
                assertTrue(expected.getMessage().contains("完成事件前断开"));
            }
        }
    }

    @Test
    public void acceptsEndTurnStopReasonAsComplete() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"完整译文\"}}\n\n"
                + "data: {\"type\":\"message_delta\","
                + "\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n"
                + "data: {\"type\":\"message_stop\"}\n\n";

        assertEquals("完整译文", readStream(stream).text);
    }

    @Test
    public void rejectsMaxTokensStopReasonAsTruncated() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"半截译文\"}}\n\n"
                + "data: {\"type\":\"message_delta\","
                + "\"delta\":{\"stop_reason\":\"max_tokens\"}}\n\n"
                + "data: {\"type\":\"message_stop\"}\n\n";

        try {
            readStream(stream);
            fail("Expected OutputTruncatedException");
        } catch (RemoteTranslationEngine.OutputTruncatedException expected) {
            assertTrue(expected.getMessage().contains("长度上限"));
        }
    }

    @Test
    public void rejectsMaxTokensStopReasonBeforeDoneMarker() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"半截\"}}\n\n"
                + "data: {\"type\":\"message_delta\","
                + "\"delta\":{\"stop_reason\":\"max_tokens\"}}\n\n"
                + "data: [DONE]\n\n";

        try {
            readStream(stream);
            fail("Expected OutputTruncatedException");
        } catch (RemoteTranslationEngine.OutputTruncatedException expected) {
            // Expected: truncation is reported even for compat [DONE] terminals.
        }
    }

    @Test
    public void errorEventFailsWithoutReturningAccumulatedText() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"草稿\"}}\n\n"
                + "data: {\"type\":\"error\",\"error\":{\"message\":\"denied\"}}\n\n";

        try {
            readStream(stream);
            fail("Expected stream error");
        } catch (IllegalStateException expected) {
            assertEquals("denied", expected.getMessage());
        }
    }

    @Test
    public void requestDeadlineUnblocksAStreamThatNeverTerminates() throws Exception {
        BlockingInputStream input = new BlockingInputStream();
        FakeCall call = new FakeCall(input);
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key",
                ignored -> call, RemoteTranslationEngineTest::nowMs,
                scheduler, 100L);
        try {
            engine.translate("source", "en", "zh", null);
            fail("Expected request deadline");
        } catch (SocketTimeoutException expected) {
            assertTrue(expected.getMessage().contains("总时限"));
        } finally {
            engine.close();
        }
        assertTrue(call.cancelCount >= 1);
    }

    @Test
    public void completedRequestCancelsItsWatchdog() throws Exception {
        String stream = "data: {\"type\":\"message_stop\"}\n\n";
        FakeCall call = new FakeCall(new ByteArrayInputStream(
                stream.getBytes(StandardCharsets.UTF_8)));
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key",
                ignored -> call, RemoteTranslationEngineTest::nowMs,
                scheduler, 100L);
        try {
            engine.translate("source", "en", "zh", null);
            Thread.sleep(180L);
            assertEquals(0, call.cancelCount);
        } finally {
            engine.close();
        }
    }

    @Test
    public void cancelActiveRequestAbortsInFlightRequestWithoutClosingEngine() throws Exception {
        java.util.concurrent.atomic.AtomicReference<FakeCall> next =
                new java.util.concurrent.atomic.AtomicReference<>(
                        new FakeCall(new BlockingInputStream()));
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key",
                ignored -> next.get(), RemoteTranslationEngineTest::nowMs,
                scheduler, 10_000L);
        java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                engine.translate("source", "en", "zh", null);
            } catch (Throwable error) {
                failure.set(error);
            }
        }, "cancel-active-request-test");
        try {
            worker.start();
            Thread.sleep(200L);
            Thread cancelThread = Thread.currentThread();
            engine.cancelActiveRequest();
            worker.join(5_000L);
            assertTrue("in-flight request must fail after cancel, got " + failure.get(),
                    failure.get() instanceof CancellationException);
            BlockingInputStream canceledInput = (BlockingInputStream) next.get().input;
            assertTrue("response stream must be closed by its worker, not the cancel caller",
                    canceledInput.closeThread != cancelThread);
            assertEquals(worker, canceledInput.closeThread);

            String stream = "data: {\"type\":\"message_stop\"}\n\n";
            next.set(new FakeCall(new ByteArrayInputStream(
                    stream.getBytes(StandardCharsets.UTF_8))));
            assertEquals("engine stays usable after request-scoped cancel",
                    "", engine.translate("source", "en", "zh", null));
        } finally {
            engine.close();
            worker.join(1_000L);
        }
    }

    private static RemoteTranslationEngine.StreamResult readStream(String value) throws Exception {
        try (BufferedReader reader = new BufferedReader(new StringReader(value))) {
            return RemoteTranslationEngine.readEventStream(
                    reader, null, RemoteTranslationEngineTest::nowMs);
        }
    }

    private static RemoteTranslationEngine.StreamResult readResponsesStream(String value)
            throws Exception {
        try (BufferedReader reader = new BufferedReader(new StringReader(value))) {
            return RemoteTranslationEngine.readEventStream(
                    reader, null, RemoteTranslationEngineTest::nowMs,
                    RemoteApiFormat.OPENAI_RESPONSES);
        }
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    static final class FakeCall implements Call {
        private final InputStream input;
        private final Request request;
        private final int statusCode;
        private volatile boolean executed;
        private volatile boolean canceled;
        int cancelCount;

        FakeCall(InputStream input) {
            this(input, new Request.Builder()
                    .url("https://example.test/messages")
                    .build());
        }

        FakeCall(InputStream input, Request request) {
            this(input, request, 200);
        }

        FakeCall(InputStream input, Request request, int statusCode) {
            this.input = input;
            this.request = request;
            this.statusCode = statusCode;
        }

        @Override
        public Request request() {
            return request;
        }

        @Override
        public synchronized Response execute() {
            executed = true;
            BufferedSource source = Okio.buffer(Okio.source(input));
            ResponseBody body = new ResponseBody() {
                @Override
                public MediaType contentType() {
                    return MediaType.get("text/event-stream; charset=utf-8");
                }

                @Override
                public long contentLength() {
                    return -1L;
                }

                @Override
                public BufferedSource source() {
                    return source;
                }
            };
            return new Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusCode)
                    .message("OK")
                    .body(body)
                    .build();
        }

        @Override
        public void enqueue(Callback responseCallback) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public void cancel() {
            canceled = true;
            cancelCount++;
            if (input instanceof BlockingInputStream) {
                ((BlockingInputStream) input).cancelRead();
            }
        }

        @Override
        public boolean isExecuted() {
            return executed;
        }

        @Override
        public boolean isCanceled() {
            return canceled;
        }

        @Override
        public Timeout timeout() {
            return Timeout.NONE;
        }

        @Override
        public <T> T tag(Class<? extends T> type) {
            return null;
        }

        @Override
        public <T> T tag(kotlin.reflect.KClass<T> type) {
            return null;
        }

        @Override
        public <T> T tag(Class<T> type,
                         kotlin.jvm.functions.Function0<? extends T> compute) {
            return compute.invoke();
        }

        @Override
        public <T> T tag(kotlin.reflect.KClass<T> type,
                         kotlin.jvm.functions.Function0<? extends T> compute) {
            return compute.invoke();
        }

        @Override
        public Call clone() {
            return new FakeCall(input);
        }
    }

    private static final class BlockingInputStream extends InputStream {
        private boolean ended;
        volatile Thread closeThread;

        @Override
        public synchronized int read() throws IOException {
            while (!ended) {
                try {
                    wait();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", error);
                }
            }
            return -1;
        }

        synchronized void cancelRead() {
            ended = true;
            notifyAll();
        }

        @Override
        public synchronized void close() {
            closeThread = Thread.currentThread();
            ended = true;
            notifyAll();
        }
    }
}
