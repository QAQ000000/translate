package app.lingualive.caption;

import java.util.Locale;

/** Shared language-direction checks for manifest-driven translation models. */
final class TranslationModelCompatibility {
    private TranslationModelCompatibility() {
    }

    static String fixedLanguage(String declaredLanguage) {
        String normalized = normalize(declaredLanguage);
        if (normalized.isEmpty() || "auto".equals(normalized) || "*".equals(normalized)
                || "multi".equals(normalized) || "multilingual".equals(normalized)) {
            return "";
        }
        return normalized;
    }

    static boolean matches(String selectedLanguage, String declaredLanguage) {
        String fixed = fixedLanguage(declaredLanguage);
        if (fixed.isEmpty()) {
            return true;
        }
        String selected = normalize(selectedLanguage);
        if (selected.isEmpty() || "auto".equals(selected)) {
            return false;
        }
        return selected.equals(fixed) || baseLanguage(selected).equals(baseLanguage(fixed));
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().replace('_', '-').toLowerCase(Locale.ROOT);
    }

    private static String baseLanguage(String value) {
        int separator = value.indexOf('-');
        return separator < 0 ? value : value.substring(0, separator);
    }
}
