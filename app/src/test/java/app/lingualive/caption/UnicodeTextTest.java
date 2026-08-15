package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class UnicodeTextTest {
    @Test
    public void wordContentRejectsPunctuationOnlyText() {
        assertTrue(!UnicodeText.hasWordContent("。！？…"));
        assertTrue(UnicodeText.hasWordContent("せ。"));
        assertTrue(UnicodeText.hasWordContent("47岁"));
    }

    @Test
    public void countsUnicodeWordsAndCombiningMarks() {
        assertEquals(2, UnicodeText.wordCount("cafe\u0301 арабский"));
        assertTrue(UnicodeText.isWordCodePoint('\u0301'));
    }

    @Test
    public void recognizesNonAsciiTerminalMarks() {
        assertTrue(UnicodeText.isTerminal('\u061f'));
        assertTrue(UnicodeText.isTerminal('\u0964'));
        assertTrue(UnicodeText.isTerminal('\u2026'));
    }

    @Test
    public void safeEndNeverSplitsEmojiSurrogatePair() {
        String text = "abc\ud83c\udf0dxyz";
        int end = UnicodeText.safeEnd(text, 4);
        assertEquals("abc", text.substring(0, end));
    }

    @Test
    public void joinsSpacedScriptsButNotCjk() {
        assertTrue(UnicodeText.shouldJoinWithSpace("Привет", "мир"));
        assertTrue(UnicodeText.shouldJoinWithSpace("مرحبا", "بالعالم"));
        assertTrue(!UnicodeText.shouldJoinWithSpace("你好", "世界"));
    }
}
