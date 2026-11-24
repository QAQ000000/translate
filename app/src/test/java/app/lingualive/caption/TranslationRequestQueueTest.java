package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class TranslationRequestQueueTest {
    @Test
    public void identicalTextFromANewEventIsKeptWhileFirstRequestIsInFlight() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("もう一度。", 10L, 20, "s:1", true);
        TranslationRequestQueue.Request inFlight = queue.poll();

        queue.offerStable("もう一度。", 20L, 20, "s:2", true);
        queue.offerStable("もう一度。", 30L, 20, "s:2", true);

        TranslationRequestQueue.Request next = queue.poll();
        assertEquals(inFlight.text, next.text);
        assertFalse(inFlight.key.equals(next.key));
        assertNull(queue.poll());
    }

    @Test
    public void adjacentStableRequestsAreBatchedWithoutLosingText() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerDraft("replaceable", 10L);
        queue.offerStable("first", 20L);
        queue.offerStable("second", 30L);

        TranslationRequestQueue.Request request = queue.poll();

        assertTrue(request.stable);
        assertEquals("first second", request.text);
        assertEquals(20L, request.queuedAtMs);
        assertNull(queue.poll());
    }

    @Test
    public void requestAfterEndpointIsNotMergedIntoPreviousEndpoint() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("first", 20L, 20, "s:1", true);
        queue.offerStable("second", 30L, 20, "s:2", false);

        assertEquals("first", queue.poll().text);
        assertEquals("second", queue.poll().text);
    }

    @Test
    public void draftsCoalesceToTheLatestValue() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerDraft("old", 10L);
        queue.offerDraft("latest", 20L);

        TranslationRequestQueue.Request request = queue.poll();

        assertFalse(request.stable);
        assertEquals("latest", request.text);
        assertEquals(20L, request.queuedAtMs);
        assertNull(queue.poll());
    }

    @Test
    public void stableDropsAnObsoleteDraft() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerDraft("obsolete", 10L);
        queue.offerStable("confirmed", 20L);

        assertTrue(queue.hasStable());
        assertEquals("confirmed", queue.poll().text);
        assertFalse(queue.hasPending());
    }

    @Test
    public void stableBatchStopsBeforeItBecomesAFullSentencePrompt() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("12345678901234567890", 10L);
        queue.offerStable("abcdefghijklmnopqrst", 20L);

        assertEquals("12345678901234567890", queue.poll().text);
        assertEquals("abcdefghijklmnopqrst", queue.poll().text);
    }

    @Test
    public void longStableTextIsSplitAtPunctuation() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("1234567890,abcdefghij1234567890", 10L);

        assertEquals("1234567890,", queue.poll().text);
        assertEquals("abcdefghij1234567890", queue.poll().text);
        assertNull(queue.poll());
    }

    @Test
    public void longDraftKeepsOnlyTheLatestTail() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerDraft("1234567890abcdefghijklmnopqrst", 10L);

        assertEquals("abcdefghijklmnopqrst", queue.poll().text);
    }

    @Test
    public void draftTailDropsAPairThatDoesNotFit() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerDraft("あい\ud83c\udf0dうえ", 10L, 3);

        String text = queue.poll().text;

        assertEquals("うえ", text);
        assertFalse(Character.isLowSurrogate(text.charAt(0)));
    }

    @Test
    public void draftTailKeepsPlainTextUnchanged() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerDraft("あいうえおかきくけこさしすせそ", 10L, 5);

        assertEquals("さしすせそ", queue.poll().text);
    }

    @Test
    public void staleDraftExpiresButStableRequestDoesNot() {
        TranslationRequestQueue draftQueue = new TranslationRequestQueue();
        draftQueue.offerDraft("过期草稿", 10L);
        assertNull(draftQueue.poll(10L + TranslationRequestQueue.MAXIMUM_QUEUE_AGE_MS + 1L));
        assertTrue(draftQueue.consumeOverload());

        TranslationRequestQueue stableQueue = new TranslationRequestQueue();
        stableQueue.offerStable("稳定字幕", 10L);
        assertEquals("稳定字幕",
                stableQueue.poll(10L + TranslationRequestQueue.MAXIMUM_QUEUE_AGE_MS + 1L).text);
    }

    @Test
    public void semanticModeKeepsACompleteFortyCharacterRequest() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        String source = "1234567890123456789012345678901234567890";

        queue.offerStable(source, 10L, 40);

        assertEquals(source, queue.poll().text);
        assertNull(queue.poll());
    }

    @Test
    public void endpointSplitMarksOnlyTheFinalChunkAsEndpoint() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("12345678901234567890123456789012345678901234567890",
                10L, 48, "segment:1", true);

        TranslationRequestQueue.Request first = queue.poll();
        TranslationRequestQueue.Request second = queue.poll();

        assertFalse(first.endpoint);
        assertTrue(second.endpoint);
    }

    @Test
    public void stableBacklogKeepsLatestRequestsWithinCapacity() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        for (int index = 0; index < 30; index++) {
            queue.offerStable(String.format("%02d", index), index, 2, "s:" + index);
        }

        int count = 0;
        String first = "";
        String last = "";
        TranslationRequestQueue.Request request;
        while ((request = queue.poll()) != null) {
            assertTrue(request.stable);
            if (count == 0) {
                first = request.text;
            }
            last = request.text;
            count++;
        }
        assertEquals(24, count);
        assertEquals("06", first);
        assertEquals("29", last);
        TranslationRequestQueue.DroppedStableSummary dropped =
                queue.consumeDroppedStableSummary();
        assertEquals(6, dropped.count);
        assertEquals("00", dropped.firstText);
        assertEquals("05", dropped.lastText);
        assertEquals(0, queue.consumeDroppedStableSummary().count);
        assertTrue(queue.consumeOverload());
    }

    @Test
    public void mergingAtCharacterLimitReportsTheEvictedStableRequest() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        String first = "A".repeat(1200);
        String second = "B".repeat(1200);
        queue.offerStable(first, 1L, 1200, "first", false);
        queue.offerStable(second, 2L, 1200, "second", false);

        queue.offerStable("C", 3L, 1202, "third", false);

        TranslationRequestQueue.DroppedStableSummary dropped =
                queue.consumeDroppedStableSummary();
        assertEquals(1, dropped.count);
        assertEquals(first, dropped.firstText);
        assertEquals(first, dropped.lastText);
        assertEquals(second + " C", queue.poll().text);
        assertNull(queue.poll());
    }

    @Test
    public void clearResetsDroppedStableSummary() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        for (int index = 0; index < 25; index++) {
            queue.offerStable(String.format("%02d", index), index, 2, "s:" + index);
        }

        queue.clear();

        TranslationRequestQueue.DroppedStableSummary dropped =
                queue.consumeDroppedStableSummary();
        assertEquals(0, dropped.count);
        assertEquals("", dropped.firstText);
        assertEquals("", dropped.lastText);
    }

    @Test
    public void stableRequestCanBeRequeuedAtTheFront() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("first", 1L, 20, "s:1");
        TranslationRequestQueue.Request request = queue.poll();
        queue.requeueFirst(request);
        TranslationRequestQueue.Request retried = queue.poll();
        assertEquals("first", retried.text);
        assertEquals(1, retried.attemptCount);
        assertEquals("s:1#0", retried.key);
        assertTrue(retried.endpoint);
    }

    @Test
    public void duplicateFailureCallbackDoesNotDuplicateRequeuedStableRequest() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("first", 1L, 20, "s:1");
        TranslationRequestQueue.Request request = queue.poll();

        queue.requeueFirst(request);
        queue.requeueFirst(request);

        assertEquals("first", queue.poll().text);
        assertNull(queue.poll());
    }

    @Test
    public void failedFirstChunkIsRequeuedAheadOfTheRemainingChunk() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        String source = "12345678901234567890abcdefghijklmnopqrst";
        queue.offerStable(source, 1L, 20, "session:1:1");
        TranslationRequestQueue.Request failed = queue.poll();

        queue.requeueFirst(failed);

        TranslationRequestQueue.Request retried = queue.poll();
        TranslationRequestQueue.Request remaining = queue.poll();
        assertEquals("12345678901234567890", retried.text);
        assertEquals("abcdefghijklmnopqrst", remaining.text);
        assertEquals("session:1:1#0", retried.key);
        assertEquals("session:1:1#1", remaining.key);
        assertEquals(1, retried.attemptCount);
        assertEquals(0, remaining.attemptCount);
        assertNull(queue.poll());
    }

    @Test
    public void duplicateFailureCallbackDoesNotDuplicateFirstChunk() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        String source = "12345678901234567890abcdefghijklmnopqrst";
        queue.offerStable(source, 1L, 20, "session:1:1");
        TranslationRequestQueue.Request failed = queue.poll();

        queue.requeueFirst(failed);
        queue.requeueFirst(failed);

        assertEquals("12345678901234567890", queue.poll().text);
        assertEquals("abcdefghijklmnopqrst", queue.poll().text);
        assertNull(queue.poll());
    }

    @Test
    public void identicalChunksFromOneEventKeepDistinctRequestIdentities() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                1L, 20, "session:1:1");

        TranslationRequestQueue.Request first = queue.poll();
        TranslationRequestQueue.Request second = queue.poll();
        assertEquals("aaaaaaaaaaaaaaaaaaaa", first.text);
        assertEquals(first.text, second.text);
        assertEquals("session:1:1#0", first.key);
        assertEquals("session:1:1#1", second.key);
        assertNull(queue.poll());
    }

    @Test
    public void retriedRequestDoesNotAbsorbNewStableText() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("failed", 1L, 20, "s:1");
        TranslationRequestQueue.Request failed = queue.poll();
        queue.requeueFirst(failed);
        queue.offerStable("new", 2L, 20, "s:2");

        TranslationRequestQueue.Request retried = queue.poll();
        TranslationRequestQueue.Request fresh = queue.poll();
        assertEquals("failed", retried.text);
        assertEquals(1, retried.attemptCount);
        assertEquals("new", fresh.text);
        assertEquals(0, fresh.attemptCount);
    }

    @Test
    public void semanticModeKeepsTheFullDraftContext() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        String source = "1234567890123456789012345678901234567890tail";

        queue.offerDraft(source, 10L, 48);

        assertEquals(source, queue.poll().text);
    }

    @Test
    public void sameTextFromDifferentEventsIsNotDeduplicated() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("重复字幕", 10L, 20, "session:1:1");
        queue.offerStable("重复字幕", 20L, 20, "session:2:1");

        TranslationRequestQueue.Request request = queue.poll();
        assertEquals("重复字幕重复字幕", request.text);
        assertTrue(request.key.contains("session:1:1"));
        assertTrue(request.key.contains("session:2:1"));
        assertNull(queue.poll());
    }

    @Test
    public void replayOfTheSameEventIsIdempotent() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        queue.offerStable("同一事件", 10L, 20, "session:1:1");
        queue.offerStable("同一事件", 20L, 20, "session:1:1");

        assertEquals("同一事件", queue.poll().text);
        assertNull(queue.poll());
    }

    @Test
    public void overloadedEventKeyCanBeRetriedAfterCapacityIsFreed() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        for (int index = 0; index < 24; index++) {
            queue.offerStable("句子" + String.format("%018d", index), index, 20,
                    "session:1:" + index);
        }
        queue.offerStable("待重试", 30L, 20, "session:1:retry");
        assertTrue(queue.consumeOverload());

        queue.poll();
        queue.offerStable("待重试", 40L, 20, "session:1:retry");
        boolean found = false;
        TranslationRequestQueue.Request request;
        while ((request = queue.poll()) != null) {
            found |= "待重试".equals(request.text);
        }
        assertTrue(found);
    }
}
