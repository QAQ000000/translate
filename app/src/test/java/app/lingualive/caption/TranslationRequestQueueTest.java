package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class TranslationRequestQueueTest {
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
    public void semanticModeKeepsACompleteFortyCharacterRequest() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        String source = "1234567890123456789012345678901234567890";

        queue.offerStable(source, 10L, 40);

        assertEquals(source, queue.poll().text);
        assertNull(queue.poll());
    }

    @Test
    public void semanticModeKeepsTheFullDraftContext() {
        TranslationRequestQueue queue = new TranslationRequestQueue();
        String source = "1234567890123456789012345678901234567890tail";

        queue.offerDraft(source, 10L, 48);

        assertEquals(source, queue.poll().text);
    }
}
