package app.lingualive.caption;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Produces concise model guidance from manifests and the data-driven catalog. */
final class ModelProfile {
    private ModelProfile() {
    }

    static boolean isRetired(ModelRepository.ModelInfo model) {
        return model != null && model.retired;
    }

    static String optionLabel(ModelRepository.ModelInfo model) {
        if (model == null) {
            return "";
        }
        return model.displayName + (model.ready ? " · 已就绪" : " · 模型文件不完整")
                + "\n" + optionSummary(model);
    }

    static String optionSummary(ModelRepository.ModelInfo model) {
        if (model == null) {
            return "";
        }
        if (!clean(model.summary).isEmpty()) {
            return model.summary;
        }
        if (hasDeclaredProfile(model)) {
            return join(" · ", model.performance, model.strengths,
                    shortRequirement(model.requirements));
        }
        return optionSummary(model.role, model.engine, model.format, model.declaredSize,
                model.sourceLanguage, model.targetLanguage);
    }

    static boolean matchesSearch(ModelRepository.ModelInfo model, String query) {
        return model != null && matchesSearch(
                model.displayName, model.id, optionSummary(model), query);
    }

    static boolean matchesSearch(String name, String id, String summary, String query) {
        String normalizedQuery = normalizeSearchText(query);
        if (normalizedQuery.isEmpty()) {
            return true;
        }
        String searchable = normalizeSearchText(join(" ", name, id, summary));
        return searchable.contains(normalizedQuery);
    }

    private static String normalizeSearchText(String value) {
        return clean(value).toLowerCase(Locale.ROOT)
                .replace('\uFF0D', '-')
                .replace('\u2010', '-')
                .replace('\u2011', '-')
                .replace('\u2012', '-')
                .replace('\u2013', '-')
                .replace('\u2014', '-');
    }

    static String detail(ModelRepository.ModelInfo model) {
        if (model == null) {
            return "尚未选择模型";
        }
        if (hasDeclaredProfile(model)) {
            return labeledDetail(model.performance, model.strengths, model.requirements);
        }
        return detail(model.role, model.engine, model.declaredSize,
                model.sourceLanguage, model.targetLanguage);
    }

    static String optionSummary(String role, String engine, String format, String size,
                                String sourceLanguage, String targetLanguage) {
        if ("asr".equalsIgnoreCase(role)
                && ("sherpa-onnx".equalsIgnoreCase(engine)
                || "online-transducer".equalsIgnoreCase(format))) {
            return "原生流式识别 · " + languageScope(sourceLanguage)
                    + " · " + sizeOrUnknown(size) + " · 建议性能核";
        }
        if ("translation".equalsIgnoreCase(role)) {
            if ("llama.cpp".equalsIgnoreCase(engine)) {
                return "语义型直译 · CPU 要求较高 · " + sizeOrUnknown(size)
                        + " · 建议性能核";
            }
            if ("bergamot".equalsIgnoreCase(engine)) {
                return "轻量离线翻译 · " + languagePair(sourceLanguage, targetLanguage)
                        + " · " + sizeOrUnknown(size);
            }
            return "低延迟定向翻译 · " + languagePair(sourceLanguage, targetLanguage)
                    + " · " + sizeOrUnknown(size);
        }
        return "本地识别 · " + languageScope(sourceLanguage) + " · "
                + sizeOrUnknown(size) + " · " + clean(engine);
    }

    static String detail(String role, String engine, String size,
                         String sourceLanguage, String targetLanguage) {
        if ("translation".equalsIgnoreCase(role)) {
            String characteristic = "llama.cpp".equalsIgnoreCase(engine)
                    ? "语义型生成翻译" : "固定语言对离线翻译";
            String requirement = "llama.cpp".equalsIgnoreCase(engine)
                    ? "建议优先选择性能核并减少草稿请求"
                    : "适合低延迟短句，但跨句上下文有限";
            return "定位：" + characteristic + "。\n"
                    + "特长：" + languagePair(sourceLanguage, targetLanguage) + "。\n"
                    + "要求：" + sizeOrUnknown(size) + "；" + requirement + "。";
        }
        String characteristic = "sherpa-onnx".equalsIgnoreCase(engine)
                ? "低延迟原生流式识别" : "本地语音识别";
        return "定位：" + characteristic + "。\n"
                + "特长：" + languageScope(sourceLanguage) + "。\n"
                + "要求：" + sizeOrUnknown(size) + "；运行时 " + clean(engine) + "。";
    }

    private static boolean hasDeclaredProfile(ModelRepository.ModelInfo model) {
        return !clean(model.performance).isEmpty()
                || !clean(model.strengths).isEmpty()
                || !clean(model.requirements).isEmpty();
    }

    private static String labeledDetail(String performance, String strengths,
                                        String requirements) {
        List<String> lines = new ArrayList<>();
        addLabeled(lines, "性能", performance);
        addLabeled(lines, "特长", strengths);
        addLabeled(lines, "要求", requirements);
        return join("\n", lines.toArray(new String[0]));
    }

    private static void addLabeled(List<String> values, String label, String value) {
        String cleaned = clean(value);
        if (!cleaned.isEmpty()) {
            values.add(label + "：" + cleaned);
        }
    }

    private static String languagePair(String source, String target) {
        return languageName(source) + "→" + languageName(target);
    }

    private static String languageScope(String language) {
        String value = clean(language);
        return value.isEmpty() || "auto".equalsIgnoreCase(value)
                || "multilingual".equalsIgnoreCase(value)
                ? "多语言" : languageName(value);
    }

    private static String languageName(String language) {
        String value = clean(language).toLowerCase(Locale.ROOT).replace('_', '-');
        if (value.startsWith("ja")) {
            return "日语";
        }
        if (value.startsWith("ko")) {
            return "韩语";
        }
        if (value.startsWith("en")) {
            return "英语";
        }
        if (value.startsWith("zh")) {
            return "简中";
        }
        return value.isEmpty() || "auto".equals(value) ? "多语言" : value;
    }

    private static String sizeOrUnknown(String value) {
        String size = clean(value);
        return size.isEmpty() ? "存储需求未声明" : size;
    }

    private static String shortRequirement(String value) {
        String requirement = clean(value);
        if (requirement.length() <= 32) {
            return requirement;
        }
        return requirement.substring(0, 31).trim() + "…";
    }

    private static String join(String separator, String... values) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            String cleaned = clean(value);
            if (cleaned.isEmpty()) {
                continue;
            }
            if (result.length() > 0) {
                result.append(separator);
            }
            result.append(cleaned);
        }
        return result.toString();
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }
}
