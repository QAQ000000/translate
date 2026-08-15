package app.lingualive.caption;

/** Resolves a user's preferred model host into a primary and optional fallback URL. */
final class ModelDownloadSource {
    static final String AUTO = "auto";
    static final String MODELSCOPE = "modelscope";
    static final String HUGGING_FACE = "huggingface";

    private ModelDownloadSource() {
    }

    static String normalize(String value) {
        if (MODELSCOPE.equals(value) || HUGGING_FACE.equals(value)) {
            return value;
        }
        return AUTO;
    }

    static String label(String value) {
        String source = normalize(value);
        if (MODELSCOPE.equals(source)) {
            return "魔搭社区";
        }
        if (HUGGING_FACE.equals(source)) {
            return "Hugging Face";
        }
        return "自动（魔搭优先）";
    }

    static Selection select(String value, String modelScopeUrl, String huggingFaceUrl) {
        String source = normalize(value);
        String modelScope = clean(modelScopeUrl);
        String huggingFace = clean(huggingFaceUrl);
        if (MODELSCOPE.equals(source)) {
            return new Selection(modelScope, "", source);
        }
        if (HUGGING_FACE.equals(source)) {
            return new Selection(huggingFace, "", source);
        }
        if (modelScope.isEmpty()) {
            return new Selection(huggingFace, "", source);
        }
        return new Selection(modelScope, huggingFace, source);
    }

    static Selection direct(String url) {
        return new Selection(clean(url), "", "direct");
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    static final class Selection {
        final String primaryUrl;
        final String fallbackUrl;
        final String source;

        private Selection(String primaryUrl, String fallbackUrl, String source) {
            this.primaryUrl = primaryUrl;
            this.fallbackUrl = fallbackUrl;
            this.source = source;
        }

        boolean isAvailable() {
            return !primaryUrl.isEmpty();
        }
    }

}
