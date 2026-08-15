package app.lingualive.caption;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class TranslationModelCompatibilityTest {
    @Test
    public void flexibleManifestLanguagesAcceptAnySelection() {
        assertTrue(TranslationModelCompatibility.matches("ja", "multilingual"));
        assertTrue(TranslationModelCompatibility.matches("ko", "auto"));
        assertTrue(TranslationModelCompatibility.matches("en", ""));
    }

    @Test
    public void fixedDirectionRejectsAutoAndOtherLanguages() {
        assertFalse(TranslationModelCompatibility.matches("auto", "en"));
        assertFalse(TranslationModelCompatibility.matches("ja", "en"));
        assertTrue(TranslationModelCompatibility.matches("en", "en"));
    }

    @Test
    public void regionalTagsMatchTheirBaseLanguage() {
        assertTrue(TranslationModelCompatibility.matches("zh", "zh-CN"));
        assertTrue(TranslationModelCompatibility.matches("zh_CN", "zh-CN"));
        assertEquals("zh-cn", TranslationModelCompatibility.fixedLanguage("zh_CN"));
    }

    @Test
    public void capabilityListAllowsExplicitLanguageAndRejectsUnsupportedLanguage() {
        assertTrue(TranslationModelCompatibility.matchesCapabilities("ru", "auto",
                List.of("en", "ru", "ar")));
        assertFalse(TranslationModelCompatibility.matchesCapabilities("ja", "auto",
                List.of("en", "ru", "ar")));
    }

    @Test
    public void autoRequiresFlexibleDeclarationWhenCapabilitiesArePresent() {
        assertFalse(TranslationModelCompatibility.matchesCapabilities("auto", "",
                List.of("en", "ja")));
        assertTrue(TranslationModelCompatibility.matchesCapabilities("auto", "auto",
                List.of("en", "ja")));
        assertTrue(TranslationModelCompatibility.matchesCapabilities("auto", "",
                List.of("multilingual", "en")));
    }

    @Test
    public void emptyCapabilityListKeepsImportedModelPermissive() {
        assertTrue(TranslationModelCompatibility.matchesCapabilities("xx", "", List.of()));
    }
}
