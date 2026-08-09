package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class StreamingTranscriptAssemblerTest {
    @Test
    public void finalCorrectionRemainsMutableUntilEndpoint() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        StreamingTranscriptAssembler.Update first = assembler.accept("hello world. next", false);
        StreamingTranscriptAssembler.Update second = assembler.accept(
                "hello world. next words", true, false);

        assertEquals("", first.stableText);
        assertEquals("", second.stableText);
        assertEquals("hello world. next words", second.displayText);
    }

    @Test
    public void endpointFlushesAnUnpunctuatedTail() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("a short unfinished phrase", false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept("", true);

        assertEquals("a short unfinished phrase", endpoint.stableText);
        assertEquals("", endpoint.displayText);
    }

    @Test
    public void endpointCommitsCorrectedLatinPhraseOnlyOnce() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("this is a stable phrase waiting", false);
        StreamingTranscriptAssembler.Update correction = assembler.accept(
                "this is a stable phrase waiting for translation", true, false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept("", true);

        assertEquals("", correction.stableText);
        assertEquals("this is a stable phrase waiting for translation",
                endpoint.stableText);
        assertEquals("", endpoint.displayText);
    }

    @Test
    public void firstFinalCorrectionReplacesTheNoisyDraft() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("we saw a big cat", false);
        StreamingTranscriptAssembler.Update correction = assembler.accept(
                "we saw a small cat near the door", true, false);

        assertEquals("", correction.stableText);
        assertEquals("we saw a small cat near the door", correction.displayText);
    }

    @Test
    public void laterFinalCorrectionRevisesAnOverlappingTail() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("hello world. next words", true, false);
        assembler.accept("words guessed badly", false, false);
        StreamingTranscriptAssembler.Update correction = assembler.accept(
                "next words corrected at the endpoint", true, false);

        assertEquals("hello world. next words corrected at the endpoint",
                correction.displayText);
        assertEquals("", correction.stableText);
    }

    @Test
    public void cjkFinalCorrectionWaitsForEndpoint() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("这是一个实时字幕工具", false);
        StreamingTranscriptAssembler.Update second = assembler.accept(
                "这是一个实时字幕工具正在翻译", true, false);

        assertEquals("", second.stableText);
        assertEquals("这是一个实时字幕工具正在翻译", second.displayText);
    }

    @Test
    public void partialErrorsAreNotCommittedBeforeFinalCorrection() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        StreamingTranscriptAssembler.Update first = assembler.accept(
                "夏つの中国器国企業の支援が", false, false);
        StreamingTranscriptAssembler.Update partial = assembler.accept(
                "視野が急激に伸びているので", false, false);
        StreamingTranscriptAssembler.Update correction = assembler.accept(
                "2つの中国企業のシェアが急激に伸びているのです", true, false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept("", true);

        assertEquals("", first.stableText);
        assertEquals("", partial.stableText);
        assertEquals("", correction.stableText);
        assertEquals("2つの中国企業のシェアが急激に伸びているのです",
                endpoint.stableText);
    }

    @Test
    public void overlappingJapaneseFinalsProduceOneRevisedEndpointClause() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("この二つの赤い資格の実力はどれほどなのか今後どこまで",
                true, false);
        assembler.accept("ここまでシェアをの矢を伸ばすのか", false, false);
        StreamingTranscriptAssembler.Update revised = assembler.accept(
                "れほどなのか今後どこまでシェアを伸ばすのかそして記憶", true, false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept(
                "そして記憶シアなど日本企業への影響を読み解きます", true, true);

        assertEquals("この二つの赤い資格の実力はどれほどなのか今後どこまでシェアを伸ばすのかそして記憶",
                revised.displayText);
        assertEquals("", revised.stableText);
        assertEquals("この二つの赤い資格の実力はどれほどなのか今後どこまでシェアを伸ばすのかそして記憶シアなど日本企業への影響を読み解きます",
                endpoint.stableText);
        assertEquals("", endpoint.displayText);
    }
}
