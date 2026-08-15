package app.lingualive.caption;

import java.util.List;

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

    /** Checks a manifest's optional multilingual capability list. */
    static boolean matchesCapabilities(String selectedLanguage, String fixedDeclaredLanguage,
                                       List<String> capabilities) {
        String fixed = fixedLanguage(fixedDeclaredLanguage);
        if (!fixed.isEmpty()) {
            return matches(selectedLanguage, fixed);
        }
        if (capabilities == null || capabilities.isEmpty()) {
            return true;
        }
        String selected = normalize(selectedLanguage);
        if (selected.isEmpty()) {
            return false;
        }
        if ("auto".equals(selected) && isFlexible(normalize(fixedDeclaredLanguage))) {
            return true;
        }
        for (String capability : capabilities) {
            String declared = normalize(capability);
            if (isFlexible(declared)) {
                if ("auto".equals(selected)) {
                    return true;
                }
                continue;
            }
            if (matches(selected, declared)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String value) {
        return UnicodeText.normalizeLanguage(value);
    }

    private static boolean isFlexible(String value) {
        return "auto".equals(value) || "*".equals(value) || "multi".equals(value)
                || "multilingual".equals(value) || "any".equals(value);
    }

    private static String baseLanguage(String value) {
        int separator = value.indexOf('-');
        return separator < 0 ? value : value.substring(0, separator);
    }
}
