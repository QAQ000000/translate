package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ModelProfileTest {
    @Test
    public void customModelsReceiveUsefulFallbackText() {
        String translation = ModelProfile.detail("translation",
                "onnxruntime-marian", "80 MB", "ja", "zh-CN");
        String recognition = ModelProfile.detail("asr",
                "sherpa-onnx", "50 MB", "ja", "");

        assertTrue(translation.contains("固定语言对离线翻译"));
        assertTrue(translation.contains("日语→简中"));
        assertTrue(recognition.contains("低延迟原生流式识别"));
    }

    @Test
    public void pickerSearchMatchesNameIdAndPositioning() {
        String summary = "质量优先 · 多语言直译简中 · 实际字幕 P50 约 1.35 秒";

        assertTrue(ModelProfile.matchesSearch(
                "HY-MT1.5 1.8B Q4_K_M", "hy-mt-q4", summary, "hy-mt"));
        assertTrue(ModelProfile.matchesSearch(
                "HY-MT1.5 1.8B Q4_K_M", "hy-mt-q4", summary, "质量优先"));
        assertTrue(ModelProfile.matchesSearch(
                "HY-MT1.5 1.8B Q4_K_M", "hy-mt-q4", summary, "Q4_K_M"));
        assertTrue(ModelProfile.matchesSearch(
                "HY-MT1.5 1.8B Q4_K_M", "hy-mt-q4", summary, "HY－MT"));
        assertTrue(ModelProfile.matchesSearch(
                "HY-MT1.5 1.8B Q4_K_M", "hy-mt-q4", summary, ""));
        assertFalse(ModelProfile.matchesSearch(
                "HY-MT1.5 1.8B Q4_K_M", "hy-mt-q4", summary, "日语极速"));
    }

    @Test
    public void genericStreamingSummaryUsesRuntimeCapabilities() {
        String summary = ModelProfile.optionSummary(
                "asr", "sherpa-onnx", "online-transducer",
                "324 MiB", "multilingual", "");

        assertTrue(summary.contains("原生流式识别"));
        assertTrue(summary.contains("324 MiB"));
    }
}
