package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ModelDownloadSourceTest {
    private static final String MODELSCOPE_URL = "https://modelscope.example/model";
    private static final String HUGGING_FACE_URL = "https://huggingface.example/model";

    @Test
    public void automaticModeKeepsModelScopeFirstAndHuggingFaceAsFallback() {
        ModelDownloadSource.Selection selection = ModelDownloadSource.select(
                ModelDownloadSource.AUTO, MODELSCOPE_URL, HUGGING_FACE_URL);

        assertEquals(MODELSCOPE_URL, selection.primaryUrl);
        assertEquals(HUGGING_FACE_URL, selection.fallbackUrl);
        assertTrue(selection.isAvailable());
    }

    @Test
    public void explicitModeNeverSilentlyFallsBack() {
        ModelDownloadSource.Selection modelScope = ModelDownloadSource.select(
                ModelDownloadSource.MODELSCOPE, MODELSCOPE_URL, HUGGING_FACE_URL);
        ModelDownloadSource.Selection huggingFace = ModelDownloadSource.select(
                ModelDownloadSource.HUGGING_FACE, MODELSCOPE_URL, HUGGING_FACE_URL);

        assertEquals(MODELSCOPE_URL, modelScope.primaryUrl);
        assertEquals("", modelScope.fallbackUrl);
        assertEquals(HUGGING_FACE_URL, huggingFace.primaryUrl);
        assertEquals("", huggingFace.fallbackUrl);
    }

    @Test
    public void unavailableExplicitSourceIsReportedBeforeDownload() {
        ModelDownloadSource.Selection selection = ModelDownloadSource.select(
                ModelDownloadSource.HUGGING_FACE, MODELSCOPE_URL, "");

        assertFalse(selection.isAvailable());
    }

    @Test
    public void automaticModeUsesHuggingFaceWhenModelScopeIsUnavailable() {
        ModelDownloadSource.Selection selection = ModelDownloadSource.select(
                ModelDownloadSource.AUTO, "", HUGGING_FACE_URL);

        assertEquals(HUGGING_FACE_URL, selection.primaryUrl);
        assertEquals("", selection.fallbackUrl);
        assertTrue(selection.isAvailable());
    }

    @Test
    public void unknownPreferenceReturnsToAutomaticMode() {
        assertEquals(ModelDownloadSource.AUTO, ModelDownloadSource.normalize("broken"));
    }

}
