package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class DiagnosticTraceTest {
    @Test
    public void escapesTextIntoOneLogcatLine() {
        assertEquals("a\\n\\\"b\\\"\\\\c\\t",
                DiagnosticTrace.escaped("a\n\"b\"\\c\t"));
    }

    @Test
    public void truncationDoesNotSplitSurrogatePair() {
        String value = "a".repeat(2_999) + "\uD83D\uDE00" + "tail";
        String escaped = DiagnosticTrace.escaped(value);

        assertTrue(escaped.endsWith("...[truncated]"));
        String body = escaped.substring(0, escaped.length() - "...[truncated]".length());
        assertFalse(Character.isHighSurrogate(body.charAt(body.length() - 1)));
    }
}
