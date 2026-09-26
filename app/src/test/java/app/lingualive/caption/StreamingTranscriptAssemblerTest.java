package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class StreamingTranscriptAssemblerTest {
    @Test
    public void offlineWindowsRemainMutableUntilAuthoritativeEndpoint() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler(false);

        StreamingTranscriptAssembler.Update growing = assembler.accept(
                "昨日の審判は十七歳の松本", false, false);
        assembler.accept("昨日の審判は十七歳の松本京子です", false, false);
        assembler.accept("昨日の審判は十七歳の松本京子さんです", true, false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept(
                "昨日の審判は47歳の松本京子さんです", true, true);

        assertEquals("", growing.stableText);
        assertEquals("昨日の審判は47歳の松本京子さんです", endpoint.stableText);
        assertEquals("昨日の審判は47歳の松本京子さんです", endpoint.displayText);
    }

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
        assertEquals("a short unfinished phrase", endpoint.displayText);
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
        assertEquals("this is a stable phrase waiting for translation",
                endpoint.displayText);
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
    public void offlineRollingWindowsReplaceInsteadOfAppending() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler(false);

        StreamingTranscriptAssembler.Update first = assembler.acceptRollingWindow("4点差の9回");
        StreamingTranscriptAssembler.Update second = assembler.acceptRollingWindow("1点差の9回");

        assertEquals("4点差の9回", first.displayText);
        assertEquals("1点差の9回", second.displayText);
        assertEquals("", second.stableText);
    }

    @Test
    public void offlineCorrectionSurvivesLaterPartialWindows() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler(false);

        assembler.acceptRollingWindow("今日は天気");
        StreamingTranscriptAssembler.Update firstCorrection = assembler.accept(
                "今日は天気がいい", true, false);
        StreamingTranscriptAssembler.Update unrelatedPartial = assembler.acceptRollingWindow(
                "別の短い誤認識");
        StreamingTranscriptAssembler.Update alignedPartial = assembler.acceptRollingWindow(
                "天気がいいですね");
        StreamingTranscriptAssembler.Update secondCorrection = assembler.accept(
                "天気がいいですね、散歩します", true, false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept(
                "今日は天気がいいですね、散歩します。", true, true);

        assertEquals("今日は天気がいい", firstCorrection.displayText);
        assertEquals("今日は天気がいい", unrelatedPartial.displayText);
        assertEquals(false, unrelatedPartial.changed);
        assertEquals("今日は天気がいいですね", alignedPartial.displayText);
        assertEquals("今日は天気がいいですね、散歩します", secondCorrection.displayText);
        assertEquals("今日は天気がいいですね、散歩します。", endpoint.displayText);
        assertEquals(endpoint.displayText, endpoint.stableText);
    }

    @Test
    public void offlineFinalProcessesSameTextAsLastPartialWithoutDuplicateDraft() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler(false);

        assembler.acceptRollingWindow("今日は晴れです");
        StreamingTranscriptAssembler.Update correction = assembler.accept(
                "今日は晴れです", true, false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept(
                "今日は晴れです", true, true);

        assertEquals(false, correction.changed);
        assertEquals(false, endpoint.changed);
        assertEquals("今日は晴れです", endpoint.stableText);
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
        assertEquals("この二つの赤い資格の実力はどれほどなのか今後どこまでシェアを伸ばすのかそして記憶シアなど日本企業への影響を読み解きます",
                endpoint.displayText);
    }

    @Test
    public void alignedGrowthPromotesOnlyAnOlderStablePrefix() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("I think we should go", false, false);
        StreamingTranscriptAssembler.Update growing = assembler.accept(
                "I think we should go there", false, false);
        StreamingTranscriptAssembler.Update endpoint = assembler.accept(
                "I think we should go there tomorrow", true, true);

        assertEquals("I think", growing.stableText);
        assertEquals("we should go there tomorrow", endpoint.stableText);
        assertEquals("I think we should go there tomorrow", endpoint.displayText);
    }

    @Test
    public void unalignedNoiseCannotBecomeAStablePrefix() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();

        assembler.accept("聞き違えた最初の断片", false, false);
        StreamingTranscriptAssembler.Update unrelated = assembler.accept(
                "まったく別の誤認識", false, false);

        assertEquals("", unrelated.stableText);
    }
}
