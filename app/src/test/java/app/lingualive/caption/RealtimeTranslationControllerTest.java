package app.lingualive.caption;

import org.junit.Test;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class RealtimeTranslationControllerTest {
    private static final RealtimeTranslationController.Listener LISTENER =
            new RealtimeTranslationController.Listener() {
                public void onStatus(String status) { }
                public void onTranslation(String source, String translation) { }
                public void onError(String message) { }
            };

    @Test
    public void fatalOldRequestSettlesLatestIdAndSourceBeforeCallingListener() throws Exception {
        for (Throwable error : new Throwable[] {
                new IOException("upstream disconnected"),
                new OutOfMemoryError("test allocation failure"),
                new UnsatisfiedLinkError("test runtime failure")}) {
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch ready = new CountDownLatch(1);
            CountDownLatch failed = new CountDownLatch(1);
            AtomicReference<RealtimeTranslationController.Failure> failure = new AtomicReference<>();
            AtomicReference<RealtimeTranslationController> current = new AtomicReference<>();
            AtomicReference<Long> submissionDuringFailure = new AtomicReference<>();
            AtomicReference<Boolean> runningDuringFailure = new AtomicReference<>();
            InputStream blocked = new InputStream() {
                @Override
                public int read() throws IOException {
                    entered.countDown();
                    await(release);
                    if (error instanceof IOException) {
                        throw (IOException) error;
                    }
                    throw (Error) error;
                }
            };
            ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
            RemoteTranslationEngine remote = remote(scheduler,
                    request -> new RemoteTranslationEngineTest.FakeCall(blocked, request));
            RealtimeTranslationController controller = controller(remote,
                    new RealtimeTranslationController.Listener() {
                        public void onStatus(String status) {
                            if ("翻译就绪".equals(status)) {
                                ready.countDown();
                            }
                        }
                        public void onTranslation(String source, String translation) { }
                        public void onError(String message) { }
                        public void onFailure(RealtimeTranslationController.Failure value) {
                            failure.set(value);
                            runningDuringFailure.set(current.get().isRunning());
                            submissionDuringFailure.set(current.get().submit("too late"));
                            failed.countDown();
                        }
                    });
            current.set(controller);
            try {
                controller.start();
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                long oldId = controller.submit("ASR A", "old prompt", true);
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                long newestId = controller.submit("ASR B", "new prompt", true);
                assertTrue(newestId > oldId);
                release.countDown();
                assertTrue("fatal callback: " + error, failed.await(5, TimeUnit.SECONDS));
                assertEquals(newestId, failure.get().requestId);
                assertEquals("ASR B", failure.get().source);
                assertEquals(RealtimeTranslationController.FailurePhase.INFERENCE,
                        failure.get().phase);
                assertEquals(false, runningDuringFailure.get());
                assertEquals(Long.valueOf(-1L), submissionDuringFailure.get());
            } finally {
                release.countDown();
                controller.close();
                remote.close();
            }
        }
    }

    @Test
    public void draftSupersededWhileCallIsBeingCreatedNeverExecutesAndStableAdvances()
            throws Exception {
        CountDownLatch creatingDraft = new CountDownLatch(1);
        CountDownLatch publishDraft = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch translated = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();
        AtomicInteger partials = new AtomicInteger();
        AtomicReference<Long> superseded = new AtomicReference<>();
        AtomicReference<Long> completed = new AtomicReference<>();
        AtomicReference<String> completedSource = new AtomicReference<>();
        AtomicReference<RemoteTranslationEngineTest.FakeCall> draft = new AtomicReference<>();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        RemoteTranslationEngine remote = remote(scheduler, request -> {
            if (calls.incrementAndGet() == 1) {
                RemoteTranslationEngineTest.FakeCall call =
                        new RemoteTranslationEngineTest.FakeCall(
                                new ByteArrayInputStream(new byte[0]), request);
                draft.set(call);
                creatingDraft.countDown();
                try {
                    await(publishDraft);
                } catch (IOException error) {
                    throw new IllegalStateException(error);
                }
                return call;
            }
            return new RemoteTranslationEngineTest.FakeCall(new ByteArrayInputStream(
                    ("data: {\"type\":\"content_block_delta\","
                            + "\"delta\":{\"type\":\"text_delta\",\"text\":\"稳定译文\"}}\n\n"
                            + "data: {\"type\":\"message_stop\"}\n\n")
                            .getBytes(StandardCharsets.UTF_8)), request);
        });
        RealtimeTranslationController controller = controller(remote,
                new RealtimeTranslationController.Listener() {
                    public void onStatus(String status) {
                        if ("翻译就绪".equals(status)) {
                            ready.countDown();
                        }
                    }
                    public void onTranslation(String source, String translation) { }
                    public void onTranslation(long requestId, String source, String translation) {
                        completed.set(requestId);
                        completedSource.set(source);
                        translated.countDown();
                    }
                    public void onTranslationPartial(long id, String source, String translation) {
                        if ("draft".equals(source)) {
                            partials.incrementAndGet();
                        }
                    }
                    public void onTranslationSuperseded(long requestId) {
                        superseded.set(requestId);
                    }
                    public void onError(String message) {
                        failures.incrementAndGet();
                    }
                });
        try {
            controller.start();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            long draftId = controller.submit("draft", "draft prompt", false);
            assertTrue(creatingDraft.await(5, TimeUnit.SECONDS));
            controller.supersedeInFlightDraft();
            long stableId = controller.submit("stable", "stable prompt", true);
            publishDraft.countDown();
            assertTrue(translated.await(5, TimeUnit.SECONDS));
            assertEquals(Long.valueOf(draftId), superseded.get());
            assertEquals(Long.valueOf(stableId), completed.get());
            assertEquals("stable", completedSource.get());
            assertFalse("cancelled draft must not reach execute()", draft.get().isExecuted());
            assertTrue(draft.get().isCanceled());
            assertEquals(0, failures.get());
            assertEquals(0, partials.get());
            assertTrue(controller.isRunning());
            assertEquals(2, calls.get());
        } finally {
            publishDraft.countDown();
            controller.close();
            remote.close();
        }
    }

    @Test
    public void controllerFailureAndTraceRemoveKnownKeyEvenWithoutAHeaderLabel() {
        String key = "synthetic-controller-secret";
        RealtimeTranslationController.Failure failure = RealtimeTranslationController.failure(
                RealtimeTranslationController.FailurePhase.INFERENCE,
                new IOException("upstream rejected " + key), 9L, "source", key);
        assertFalse(failure.message.contains(key));
        assertTrue(failure.message.contains("upstream rejected"));
        String trace = DiagnosticTrace.translationFailureSummary(failure);
        assertFalse(trace.contains(key));
        assertTrue(trace.contains("upstream rejected"));
    }

    private static RealtimeTranslationController controller(
            RemoteTranslationEngine remote, RealtimeTranslationController.Listener listener) {
        return new RealtimeTranslationController("https://example.test/messages",
                "test-model", "test-key", RemoteApiFormat.ANTHROPIC_MESSAGES, true,
                "en", "zh-CN", listener, new ExactTranslationCache(64), () -> remote);
    }

    private static RemoteTranslationEngine remote(ScheduledExecutorService scheduler,
                                                  okhttp3.Call.Factory factory) {
        return new RemoteTranslationEngine("https://example.test/messages",
                "test-model", "test-key", factory, () -> System.nanoTime() / 1_000_000L,
                scheduler, 10_000L);
    }

    private static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IOException("test barrier timed out");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("test interrupted", error);
        }
    }

    @Test
    public void remoteControllerNeverMatchesLocalModel() {
        for (RemoteApiFormat format : RemoteApiFormat.values()) {
            RealtimeTranslationController controller = new RealtimeTranslationController(
                    "https://example.test/v1", "model", "test-key",
                    format, "ja", "zh-CN", LISTENER);
            assertFalse(controller.uses(new File("local"), new File("local/model.onnx"),
                    "onnxruntime-marian", "zh-CN", 1L));
            assertTrue(controller.usesRemote("https://example.test/v1", "model",
                    "test-key", format, "ja", "zh-CN"));
        }
    }

    @Test
    public void localControllerMatchesOnlyItsOwnConfiguration() {
        File directory = new File("local");
        File model = new File(directory, "model.onnx");
        RealtimeTranslationController controller = new RealtimeTranslationController(
                directory, model, "onnxruntime-marian", "zh-CN", "zh-CN", 1L, LISTENER);
        assertTrue(controller.uses(directory, model, "onnxruntime-marian", "zh-CN", 1L));
        assertFalse(controller.uses(directory, new File(directory, "other.onnx"),
                "onnxruntime-marian", "zh-CN", 1L));
        assertFalse(controller.usesRemote("https://example.test/v1", "model", "test-key",
                RemoteApiFormat.OPENAI_RESPONSES, "ja", "zh-CN"));
    }
}
