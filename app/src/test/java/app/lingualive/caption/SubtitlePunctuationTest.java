package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class SubtitlePunctuationTest {
    @Test
    public void addsJapaneseStatementAndQuestionMarks() {
        assertEquals("先生に褒められた。",
                SubtitlePunctuation.atEndpoint("先生に褒められた", "ja"));
        assertEquals("本当に大丈夫ですか？",
                SubtitlePunctuation.atEndpoint("本当に大丈夫ですか", "ja"));
        assertEquals("それ水で濡れたら困るんじゃないの？",
                SubtitlePunctuation.atEndpoint("それ水で濡れたら困るんじゃないの", "ja"));
    }

    @Test
    public void addsCompleteSentenceMarkToOnlyTheStableSuffix() {
        assertEquals("じゃないの？", SubtitlePunctuation.fragmentAtEndpoint(
                "じゃないの", "それ水で濡れたら困るんじゃないの", "ja"));
        assertEquals("じゃないの？", SubtitlePunctuation.fragmentAtEndpoint(
                "じゃないの", "それ水で濡れたら困るんじゃないの？", "ja"));
        assertEquals("。", SubtitlePunctuation.fragmentAtEndpoint(
                "", "先生タオル借りたよ", "ja"));
        assertEquals("？", SubtitlePunctuation.fragmentAtEndpoint(
                "", "それ水で濡れたら困るんじゃないの？", "ja"));
    }

    @Test
    public void addsChineseQuestionMark() {
        assertEquals("你听明白了吗？",
                SubtitlePunctuation.atEndpoint("你听明白了吗", "zh-CN"));
    }

    @Test
    public void preservesExistingTerminalPunctuation() {
        assertEquals("もう終わった！",
                SubtitlePunctuation.atEndpoint("もう終わった！", "ja"));
        assertEquals("等等……",
                SubtitlePunctuation.atEndpoint("等等……", "zh-CN"));
    }

    @Test
    public void replacesSoftEndingAndPunctuatesInsideClosingQuote() {
        assertEquals("続けて話す。",
                SubtitlePunctuation.atEndpoint("続けて話す、", "ja"));
        assertEquals("「また明日。」",
                SubtitlePunctuation.atEndpoint("「また明日」", "ja"));
    }

    @Test
    public void usesLatinPunctuationForEnglish() {
        assertEquals("How are you?",
                SubtitlePunctuation.atEndpoint("How are you", "en"));
        assertEquals("This is ready.",
                SubtitlePunctuation.atEndpoint("This is ready", "en"));
    }
}
