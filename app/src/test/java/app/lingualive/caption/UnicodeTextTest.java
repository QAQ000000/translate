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
    public void safePrefixDropsAPairThatDoesNotFit() {
        String text = "abc\ud83c\udf0dxyz";
        assertEquals("abc", UnicodeText.safePrefix(text, 4));
        assertEquals("", UnicodeText.safePrefix("\ud83c\udf0dxyz", 1));
        assertEquals("", UnicodeText.safePrefix("\ud840\udc00\u6f22\u5b57", 1));
        assertEquals("\ud840\udc00\u6f22", UnicodeText.safePrefix("\ud840\udc00\u6f22\u5b57", 3));
    }

    @Test
    public void safeSuffixNeverStartsOnAnOrphanedLowSurrogate() {
        String text = "abcd\ud83c\udf0d";
        assertEquals("", UnicodeText.safeSuffix(text, 1));
        assertEquals("\ud83c\udf0d", UnicodeText.safeSuffix(text, 2));
        assertEquals("xyz", UnicodeText.safeSuffix("\ud83c\udf0dxyz", 4));
        assertEquals("\ud83c\udf0d", UnicodeText.safeSuffix("abc\ud83c\udf0d", 2));
    }

    @Test
    public void safeTruncationKeepsBmpTextIntact() {
        assertEquals("こんに", UnicodeText.safePrefix("こんにちは", 3));
        assertEquals("は世界", UnicodeText.safeSuffix("こんにちは世界", 3));
        assertEquals("abc", UnicodeText.safePrefix("abc", 8));
        assertEquals("abc", UnicodeText.safeSuffix("abc", 8));
        assertEquals("", UnicodeText.safePrefix("abc", 0));
        assertEquals("", UnicodeText.safeSuffix("abc", 0));
    }

    @Test
    public void joinsSpacedScriptsButNotCjk() {
        assertTrue(UnicodeText.shouldJoinWithSpace("Привет", "мир"));
        assertTrue(UnicodeText.shouldJoinWithSpace("مرحبا", "بالعالم"));
        assertTrue(!UnicodeText.shouldJoinWithSpace("你好", "世界"));
    }
}
