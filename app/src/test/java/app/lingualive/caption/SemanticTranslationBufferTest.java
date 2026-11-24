package app.lingualive.caption;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SemanticTranslationBufferTest {
    @Test
    public void stableChunkLimitMatchesDeviceTranslationBudget() {
        assertEquals(100, SemanticTranslationBuffer.MAXIMUM_CHUNK_CHARACTERS);
        assertEquals(64, SemanticTranslationBuffer.MAXIMUM_DRAFT_CHARACTERS);
    }

    @Test
    public void remoteLimitKeepsACompleteLongJapaneseClauseTogether() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        String clause = "女性が登用されたことはなく今回初めて女性審判が試合を担当することになりました。";

        assertEquals(List.of(clause), buffer.offerStable(clause, true, 120));
    }

    @Test
    public void remoteDraftUsesItsOwnRuntimeLimit() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        String draft = "123456789012345678901234567890123456789012345678901234567890tail";

        assertEquals(64, buffer.composeDraft(draft, 64).length());
    }

    @Test
    public void stableFragmentsWaitForAnEndpoint() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();

        assertTrue(buffer.offerStable("1234567890", false).isEmpty());
        assertTrue(buffer.offerStable("abcdefghij", false).isEmpty());
        assertEquals("1234567890 abcdefghij tail", buffer.composeDraft("tail"));

        assertEquals(List.of("1234567890 abcdefghij"),
                buffer.offerStable("", true));
        assertEquals("", buffer.pendingText());
    }

    @Test
    public void sentenceBoundaryFlushesWithoutWaitingForEndpoint() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();

        assertEquals(List.of("これは一つ目の文です。"),
                buffer.offerStable("これは一つ目の文です。次の文", false));
        assertEquals("次の文", buffer.pendingText());
    }

    @Test
    public void prefixIsConsumedBeforeEndpointOnlyFlushesTheTail() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        String prefix = "1234567890123456789012345678901234567890123456789012345678901234567890123456789012345678901234567890";

        List<String> first = buffer.offerStable(prefix, false);
        List<String> tail = buffer.offerStable("tail", true);

        assertEquals(List.of(prefix), first);
        assertEquals(List.of("tail"), tail);
        assertEquals("", buffer.pendingText());
    }

    @Test
    public void continuousSpeechIsBoundedWithoutLosingText() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        String source = "12345678901234567890123456789012345678901234567890123456789012345678901234567890123456789012345678901234567890123456789012345678901234567890tail";

        List<String> first = buffer.offerStable(source, false);
        List<String> last = buffer.offerStable("", true);

        assertTrue(first.stream().allMatch(fragment -> fragment.length() <= 100));
        assertTrue(last.stream().allMatch(fragment -> fragment.length() <= 100));
        assertEquals(source, String.join("", first) + String.join("", last));
    }

    @Test
    public void technicalRolloverKeepsPendingTextUntilNaturalEndpoint() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();

        assertTrue(buffer.offerStable("技术切段前", false).isEmpty());
        assertEquals("技术切段前", buffer.pendingText());
        assertEquals(List.of("技术切段前继续说完"),
                buffer.offerStable("继续说完", true));
        assertEquals("", buffer.pendingText());
    }

    @Test
    public void rolloverDraftCombinesPendingTextWithOnlyTheNewMutableTail() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        buffer.offerStable("技术切段前", false);

        assertEquals("技术切段前继续说完", buffer.composeDraft("继续说完"));
    }

    @Test
    public void normalEndpointClauseStaysInOneTranslationRequest() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        String clause = "台風の中心付近では最大瞬間風速が二十五メートルに達する見込みです。";

        assertEquals(List.of(clause), buffer.offerStable(clause, true));
        assertEquals("", buffer.pendingText());
    }

    @Test
    public void draftIsBoundedForLowLatencyTranslation() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        buffer.offerStable("1234567890123456789012345678901234567890", false);

        assertEquals("1234567890123456789012345678901234567890 abcdefghijklmnopqrstuvw",
                buffer.composeDraft("abcdefghijklmnopqrstuvwxyz"));
    }

    @Test
    public void clearDropsPendingClause() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        buffer.offerStable("pending", false);

        buffer.clear();

        assertEquals("", buffer.pendingText());
        assertEquals("draft", buffer.composeDraft("draft"));
    }

    @Test
    public void maturePendingTextCanBeDrainedWithoutSyntheticPunctuation() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        buffer.offerStable("this is a stable subtitle", false);

        assertTrue(buffer.canDrainPending());
        assertEquals("this is a stable subtitle", buffer.drainPending());
        assertEquals("", buffer.pendingText());
    }

    @Test
    public void shortPendingTextWaitsForMoreInformation() {
        SemanticTranslationBuffer buffer = new SemanticTranslationBuffer();
        buffer.offerStable("你好世界", false);

        assertFalse(buffer.canDrainPending());
    }
}
