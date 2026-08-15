package app.lingualive.caption;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

public final class RemoteTranslationEngineTest {
    @Test
    public void extractsAnthropicTextDelta() throws Exception {
        JSONObject event = new JSONObject()
                .put("type", "content_block_delta")
                .put("delta", new JSONObject()
                        .put("type", "text_delta")
                        .put("text", "实时译文"));

        assertEquals("实时译文", RemoteTranslationEngine.textDelta(event));
    }

    @Test
    public void ignoresThinkingDelta() throws Exception {
        JSONObject event = new JSONObject()
                .put("type", "content_block_delta")
                .put("delta", new JSONObject()
                        .put("type", "thinking_delta")
                        .put("thinking", "hidden"));

        assertEquals("", RemoteTranslationEngine.textDelta(event));
    }

    @Test
    public void extractsTextFromContentBlockStart() throws Exception {
        JSONObject event = new JSONObject()
                .put("type", "content_block_start")
                .put("content_block", new JSONObject()
                        .put("type", "text")
                        .put("text", "开始"));

        assertEquals("开始", RemoteTranslationEngine.textDelta(event));
    }
}
