package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class StreamingTranslationHistoryTest {
    @Test
    public void draftKeepsConfirmedTranslationVisible() {
        assertEquals("The door opened. A man entered",
                StreamingTranslationHistory.compose(
                        "The door opened.", "A man entered", value -> true));
    }

    @Test
    public void newerDraftReplacesOnlyTheMutableTail() {
        String confirmed = "The door opened.";

        assertEquals("The door opened. A man entered quietly",
                StreamingTranslationHistory.compose(
                        confirmed, "A man entered quietly", value -> true));
    }

    @Test
    public void stableResultExtendsConfirmedHistory() {
        assertEquals("门打开了。一个男人走了进来。",
                StreamingTranslationHistory.appendCommitted(
                        "门打开了。", "一个男人走了进来。", value -> true));
    }

    @Test
    public void independentStableEventsWithIdenticalTextAreBothAppended() {
        String page = StreamingTranslationHistory.appendCommitted("", "谢谢。", value -> true);

        assertEquals("谢谢。谢谢。",
                StreamingTranslationHistory.appendCommitted(page, "谢谢。", value -> true));
        assertEquals("Thanks. Thanks.",
                StreamingTranslationHistory.appendCommitted("Thanks.", "Thanks.", value -> true));
    }

    @Test
    public void independentStableEventMatchingTheOldSuffixIsStillAppended() {
        assertEquals("门打开了。打开了。",
                StreamingTranslationHistory.appendCommitted("门打开了。", "打开了。", value -> true));
    }

    @Test
    public void stableResultStartsAtFirstLineOfANewPageWhenCurrentPageIsFull() {
        StreamingTranslationHistory.Capacity tenCharacters = value -> value.length() <= 10;
        String page = StreamingTranslationHistory.appendCommitted(
                "", "One.", tenCharacters);
        page = StreamingTranslationHistory.appendCommitted(page, "Two.", tenCharacters);

        assertEquals("One. Two.", page);
        assertEquals("Three.", StreamingTranslationHistory.appendCommitted(
                page, "Three.", tenCharacters));
    }

    @Test
    public void overflowingDraftReplacesOnlyTheVisibleDraftPage() {
        StreamingTranslationHistory.Capacity twentyOneCharacters = value -> value.length() <= 21;

        assertEquals("A man entered quietly", StreamingTranslationHistory.compose(
                "The door opened.", "A man entered quietly", twentyOneCharacters));
        assertEquals("The door opened.", StreamingTranslationHistory.compose(
                "The door opened.", "", twentyOneCharacters));
    }

    @Test
    public void oneLongStableResultShowsItsNewestPageInsteadOfLosingTheTail() {
        StreamingTranslationHistory.Capacity fiveCharacters = value -> value.length() <= 5;

        assertEquals("…nce.",
                StreamingTranslationHistory.appendCommitted(
                        "Old.", "A complete translated sentence.", fiveCharacters));
    }

    @Test
    public void oneLongDraftAlsoKeepsItsNewestTailVisible() {
        StreamingTranslationHistory.Capacity sixCharacters = value -> value.length() <= 6;

        assertEquals("…draft", StreamingTranslationHistory.compose(
                "", "A changing live draft", sixCharacters));
    }

    @Test
    public void reflowClipsALongLatestStableToItsNewestTailWithoutANewResult() {
        String latest = "A complete translated sentence.";
        String committed = StreamingTranslationHistory.appendCommitted("", latest, value -> true);

        committed = StreamingTranslationHistory.reflowCommitted(
                committed, latest, value -> value.length() <= 12);
        assertEquals("…d sentence.", committed);
        assertEquals("…nce.", StreamingTranslationHistory.reflowCommitted(
                committed, latest, value -> value.length() <= 5));
    }

    @Test
    public void reflowKeepsTheWholePageWhileItFitsAndStartsWithTheLatestSentenceOtherwise() {
        String page = "One. Two. Three.";
        assertEquals(page, StreamingTranslationHistory.reflowCommitted(
                page, "Three.", value -> value.length() <= 20));
        assertEquals("Three.", StreamingTranslationHistory.reflowCommitted(
                page, "Three.", value -> value.length() <= 10));
    }

    @Test
    public void reflowCanClipExistingCommittedTextWithoutASeparateLatestSentence() {
        assertEquals("…尾句", StreamingTranslationHistory.reflowCommitted(
                "已有正式字幕和尾句", "", value -> value.length() <= 3));
    }

    @Test
    public void newestPageKeepsTheFinalCodePointWhenTheEllipsisDoesNotFit() {
        assertEquals("😀", StreamingTranslationHistory.latestPage(
                "Older text😀", value -> value.codePointCount(0, value.length()) <= 1));
    }

    @Test
    public void newestPageNeverFallsBackToAnOrphanedSurrogate() {
        assertEquals("", StreamingTranslationHistory.latestPage(
                "Older text😀", value -> value.length() <= 1));
        assertEquals("", StreamingTranslationHistory.latestPage("正文", value -> false));
    }
}
