package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class OverlayCaptionDisplayPolicyTest {
    @Test
    public void editorKeepsFullTextForStartEllipsisToShowNewestTail() {
        assertEquals("旧内容以及刚刚识别出的最新内容",
                OverlayCaptionDisplayPolicy.recognitionText(
                        "旧内容以及刚刚识别出的最新内容", 8, true));
    }

    @Test
    public void collapsedCaptionStillKeepsNewestSuffixWithinBudget() {
        assertEquals("…出的最新内容",
                OverlayCaptionDisplayPolicy.recognitionText(
                        "旧内容以及刚刚识别出的最新内容", 7, false));
    }

    @Test
    public void normalizesLineBreaksWithoutDroppingNewContent() {
        assertEquals("旧内容 最新内容",
                OverlayCaptionDisplayPolicy.recognitionText(
                        "旧内容\n最新内容", 20, true));
    }
}
