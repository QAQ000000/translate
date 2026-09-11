package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

public final class RemoteTranslationEngineTest {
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
    public void acceptsDoneMarkerAsTerminalEvent() throws Exception {
        String stream = "data: {\"type\":\"content_block_delta\","
                + "\"delta\":{\"type\":\"text_delta\",\"text\":\"兼容\"}}\n\n"
                + "data: [DONE]\n\n";

        assertEquals("兼容", readStream(stream).text);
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
        FakeConnection connection = new FakeConnection(input);
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key",
                ignored -> connection, RemoteTranslationEngineTest::nowMs,
                scheduler, 100L);
        try {
            engine.translate("source", "en", "zh", null);
            fail("Expected request deadline");
        } catch (SocketTimeoutException expected) {
            assertTrue(expected.getMessage().contains("总时限"));
        } finally {
            engine.close();
        }
        assertTrue(connection.disconnectCount >= 1);
    }

    @Test
    public void completedRequestCancelsItsWatchdog() throws Exception {
        String stream = "data: {\"type\":\"message_stop\"}\n\n";
        FakeConnection connection = new FakeConnection(new ByteArrayInputStream(
                stream.getBytes(StandardCharsets.UTF_8)));
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine engine = new RemoteTranslationEngine(
                "https://example.test/messages", "test-model", "test-key",
                ignored -> connection, RemoteTranslationEngineTest::nowMs,
                scheduler, 100L);
        try {
            engine.translate("source", "en", "zh", null);
            Thread.sleep(180L);
            assertEquals(1, connection.disconnectCount);
        } finally {
            engine.close();
        }
    }

    @Test
    public void cancelActiveRequestAbortsInFlightRequestWithoutClosingEngine() throws Exception {
        java.util.concurrent.atomic.AtomicReference<FakeConnection> next =
                new java.util.concurrent.atomic.AtomicReference<>(
                        new FakeConnection(new BlockingInputStream()));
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
            engine.cancelActiveRequest();
            worker.join(5_000L);
            assertTrue("in-flight request must fail after cancel, got " + failure.get(),
                    failure.get() instanceof EOFException);

            String stream = "data: {\"type\":\"message_stop\"}\n\n";
            next.set(new FakeConnection(new ByteArrayInputStream(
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

    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    private static final class FakeConnection extends HttpURLConnection {
        private final InputStream input;
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        int disconnectCount;

        FakeConnection(InputStream input) throws Exception {
            super(new URL("https://example.test/messages"));
            this.input = input;
        }

        @Override
        public void disconnect() {
            disconnectCount++;
            try {
                input.close();
            } catch (IOException ignored) {
            }
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void connect() {
        }

        @Override
        public OutputStream getOutputStream() {
            return output;
        }

        @Override
        public int getResponseCode() {
            return HTTP_OK;
        }

        @Override
        public InputStream getInputStream() {
            return input;
        }
    }

    private static final class BlockingInputStream extends InputStream {
        private boolean closed;

        @Override
        public synchronized int read() throws IOException {
            while (!closed) {
                try {
                    wait();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", error);
                }
            }
            return -1;
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }
    }
}
