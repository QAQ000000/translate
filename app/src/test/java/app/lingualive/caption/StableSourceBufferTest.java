package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class StableSourceBufferTest {
    @Test
    public void fullHypothesisDoesNotDuplicateStablePrefix() {
        StableSourceBuffer buffer = new StableSourceBuffer();
        buffer.append("I think we should");

        assertEquals("I think we should go tomorrow",
                buffer.composeDraft("I think we should go tomorrow"));
    }

    @Test
    public void endpointCombinesStablePrefixAndRemainingTailOnce() {
        StableSourceBuffer buffer = new StableSourceBuffer();
        buffer.append("I think we should");

        assertEquals("I think we should go tomorrow", buffer.finish("go tomorrow"));
        assertEquals("", buffer.stableText());
    }

    @Test
    public void japaneseChunksJoinWithoutSpaces() {
        StableSourceBuffer buffer = new StableSourceBuffer();
        buffer.append("明日は東京へ");

        assertEquals("明日は東京へ行きます", buffer.finish("行きます"));
    }

    @Test
    public void stableDeltasPreserveRepeatedWordsAtTheirBoundary() {
        StableSourceBuffer buffer = new StableSourceBuffer();
        buffer.append("what happened that");

        assertEquals("what happened that that night", buffer.finish("that night"));
    }

    @Test
    public void assemblerDeltasReconstructTheCompleteRepeatedPhrase() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();
        StableSourceBuffer buffer = new StableSourceBuffer();
        assembler.accept("I know that that should", false, false);
        StreamingTranscriptAssembler.Update prefix =
                assembler.accept("I know that that should work", false, false);
        buffer.append(prefix.stableText);
        StreamingTranscriptAssembler.Update endpoint =
                assembler.accept("I know that that should work", true, true);

        assertEquals("I know that", prefix.stableText);
        assertEquals("that should work", endpoint.stableText);
        assertEquals(endpoint.displayText, buffer.finish(endpoint.stableText));
    }

    @Test
    public void stableDeltasPreserveRepeatedChineseText() {
        StableSourceBuffer buffer = new StableSourceBuffer();
        buffer.append("他说谢谢");

        assertEquals("他说谢谢谢谢大家", buffer.finish("谢谢大家"));
    }

    @Test
    public void mutableTailExcludesAlreadyConfirmedPrefix() {
        StableSourceBuffer buffer = new StableSourceBuffer();
        buffer.append("I think we should");

        assertEquals("go tomorrow",
                buffer.mutableTail("I think we should go tomorrow"));
        assertEquals("", buffer.mutableTail("I think we should"));
    }

    @Test
    public void newSegmentRemainsAvailableAfterTechnicalRollover() {
        StableSourceBuffer buffer = new StableSourceBuffer();
        buffer.append("技术切段前");
        assertEquals("技术切段前", buffer.finish(""));

        assertEquals("继续说完", buffer.mutableTail("继续说完"));
    }
}
