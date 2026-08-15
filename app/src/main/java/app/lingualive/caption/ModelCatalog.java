package app.lingualive.caption;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Data-driven metadata and download catalog for local models. */
final class ModelCatalog {
    private static final int MAX_CATALOG_BYTES = 2 * 1024 * 1024;
    private static final int MAX_CATALOG_ENTRIES = 256;
    private static final int MAX_EXTERNAL_FILES = 32;
    private static final int MAX_INLINE_CONTENT_BYTES = 64 * 1024;
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern REPOSITORY = Pattern.compile("[^/\\\\\\s]+/[^/\\\\\\s]+");

    private final Map<String, Entry> entries;

    private ModelCatalog(Map<String, Entry> entries) {
        this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    static ModelCatalog empty() {
        return new ModelCatalog(Collections.emptyMap());
    }

    static ModelCatalog fromJson(String value) {
        try {
            JSONObject root = new JSONObject(value);
            if (root.optInt("schemaVersion", 1) != 1) {
                throw new IllegalArgumentException("unsupported catalog schemaVersion");
            }
            JSONArray models = root.optJSONArray("models");
            if (models == null) {
                throw new IllegalArgumentException("catalog.models must be an array");
            }
            if (models.length() > MAX_CATALOG_ENTRIES) {
                throw new IllegalArgumentException("catalog has too many model entries");
            }
            Map<String, Entry> parsed = new LinkedHashMap<>();
            for (int index = 0; index < models.length(); index++) {
                JSONObject json = models.optJSONObject(index);
                if (json == null) {
                    throw new IllegalArgumentException("catalog model entry must be an object");
                }
                Entry entry = Entry.fromJson(json);
                if (parsed.put(entry.id.toLowerCase(Locale.ROOT), entry) != null) {
                    throw new IllegalArgumentException("duplicate model id: " + entry.id);
                }
            }
            return new ModelCatalog(parsed);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalArgumentException("invalid model catalog", error);
        }
    }

    static ModelCatalog load(InputStream bundled, File externalDirectory) {
        ModelCatalog result = empty();
        if (bundled != null) {
            try {
                result = fromJson(readUtf8(bundled));
            } catch (Exception ignored) {
                // A broken optional catalog must not prevent the app from starting.
            }
        }
        if (externalDirectory == null || !externalDirectory.isDirectory()) {
            return result;
        }
        File[] files = externalDirectory.listFiles((dir, name) ->
                name.toLowerCase(Locale.ROOT).endsWith(".json"));
        if (files == null) {
            return result;
        }
        List<File> sorted = new ArrayList<>();
        Collections.addAll(sorted, files);
        sorted.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        for (int index = 0; index < sorted.size() && index < MAX_EXTERNAL_FILES; index++) {
            File file = sorted.get(index);
            try (InputStream input = new FileInputStream(file)) {
                result = result.merge(fromJson(readUtf8(input)));
            } catch (Exception ignored) {
                // Ignore one invalid override and keep the bundled/previous entries.
            }
        }
        return result;
    }

    private static String readUtf8(InputStream input) throws Exception {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_CATALOG_BYTES) {
                    throw new IllegalArgumentException("model catalog is too large");
                }
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    ModelCatalog merge(ModelCatalog override) {
        if (override == null || override.entries.isEmpty()) {
            return this;
        }
        Map<String, Entry> merged = new LinkedHashMap<>(entries);
        merged.putAll(override.entries);
        return new ModelCatalog(merged);
    }

    Entry find(String id) {
        if (id == null) {
            return null;
        }
        return entries.get(id.trim().toLowerCase(Locale.ROOT));
    }

    List<Entry> recommended(String role) {
        List<Entry> result = available(role);
        result.removeIf(entry -> !entry.recommended);
        return result;
    }

    List<Entry> available(String role) {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (!entry.retired && entry.role.equalsIgnoreCase(role)) {
                result.add(entry);
            }
        }
        result.sort((left, right) -> {
            int priority = Integer.compare(right.priority, left.priority);
            return priority != 0 ? priority : left.displayName.compareToIgnoreCase(right.displayName);
        });
        return result;
    }

    static final class Entry {
        final String id;
        final String displayName;
        final String summary;
        final String role;
        final String format;
        final String engine;
        final String entry;
        final String source;
        final String version;
        final String size;
        final String performance;
        final String strengths;
        final String requirements;
        final String sourceLanguage;
        final String targetLanguage;
        final List<String> languages;
        final boolean retired;
        final boolean recommended;
        final int priority;
        final String directoryName;
        final String modelScopeRepository;
        final String huggingFaceRepository;
        final String modelScopeRevision;
        final String huggingFaceRevision;
        final List<DownloadFile> files;

        private Entry(String id, String displayName, String summary, String role,
                      String format, String engine, String entry, String source,
                      String version, String size, String performance, String strengths,
                      String requirements, String sourceLanguage, String targetLanguage,
                      List<String> languages, boolean retired, boolean recommended,
                      int priority, String directoryName, String modelScopeRepository,
                      String huggingFaceRepository, String modelScopeRevision,
                      String huggingFaceRevision, List<DownloadFile> files) {
            this.id = id;
            this.displayName = displayName;
            this.summary = summary;
            this.role = role;
            this.format = format;
            this.engine = engine;
            this.entry = entry;
            this.source = source;
            this.version = version;
            this.size = size;
            this.performance = performance;
            this.strengths = strengths;
            this.requirements = requirements;
            this.sourceLanguage = sourceLanguage;
            this.targetLanguage = targetLanguage;
            this.languages = Collections.unmodifiableList(new ArrayList<>(languages));
            this.retired = retired;
            this.recommended = recommended;
            this.priority = priority;
            this.directoryName = directoryName;
            this.modelScopeRepository = modelScopeRepository;
            this.huggingFaceRepository = huggingFaceRepository;
            this.modelScopeRevision = modelScopeRevision;
            this.huggingFaceRevision = huggingFaceRevision;
            this.files = Collections.unmodifiableList(new ArrayList<>(files));
        }

        static Entry fromJson(JSONObject json) {
            String id = required(json, "id");
            validateComponent(id, "id");
            String role = required(json, "role").toLowerCase(Locale.ROOT);
            if (!"asr".equals(role) && !"translation".equals(role)) {
                throw new IllegalArgumentException("unsupported model role: " + role);
            }
            String format = clean(json.optString("format", "unknown"));
            String engine = clean(json.optString("engine", "unknown"));
            String entry = clean(json.optString("entry", ""));
            if (!entry.isEmpty()) {
                validateRelativePath(entry, "entry");
            }
            List<DownloadFile> files = new ArrayList<>();
            JSONObject download = json.optJSONObject("download");
            JSONArray fileArray = download == null ? null : download.optJSONArray("files");
            if (fileArray != null) {
                for (int index = 0; index < fileArray.length(); index++) {
                    JSONObject file = fileArray.optJSONObject(index);
                    if (file == null) {
                        throw new IllegalArgumentException("download.files entry must be an object");
                    }
                    files.add(DownloadFile.fromJson(file));
                }
            }
            String directory = clean(download == null ? "" : download.optString("directory", ""));
            if (!directory.isEmpty()) {
                validateComponent(directory, "download.directory");
            }
            String modelScope = clean(download == null ? "" : download.optString("modelScopeRepository", ""));
            String huggingFace = clean(download == null ? "" : download.optString("huggingFaceRepository", ""));
            validateRepository(modelScope, "download.modelScopeRepository");
            validateRepository(huggingFace, "download.huggingFaceRepository");
            String modelScopeRevision = clean(download == null ? "master"
                    : download.optString("modelScopeRevision", "master"));
            String huggingFaceRevision = clean(download == null ? "main"
                    : download.optString("huggingFaceRevision", "main"));
            validateRevision(modelScopeRevision, "download.modelScopeRevision");
            validateRevision(huggingFaceRevision, "download.huggingFaceRevision");
            boolean recommended = json.optBoolean("recommended", false);
            if (recommended) {
                boolean entryIncluded = false;
                for (DownloadFile file : files) {
                    entryIncluded |= file.path.equals(entry);
                }
                if (directory.isEmpty() || files.isEmpty() || entry.isEmpty()
                        || "unknown".equalsIgnoreCase(format)
                        || "unknown".equalsIgnoreCase(engine)
                        || !allFilesObtainable(files, modelScope, huggingFace) || !entryIncluded) {
                    throw new IllegalArgumentException(
                            "recommended model needs complete download metadata: " + id);
                }
            }
            return new Entry(id, clean(json.optString("displayName", json.optString("name", id))),
                    clean(json.optString("summary", "")), role,
                    format, engine,
                    entry, clean(json.optString("source", "")), clean(json.optString("version", "")),
                    clean(json.optString("size", "")), clean(json.optString("performance", "")),
                    clean(json.optString("strengths", "")), clean(json.optString("requirements", "")),
                    clean(json.optString("sourceLanguage", "")), clean(json.optString("targetLanguage", "")),
                    readStrings(json.optJSONArray("languages")), json.optBoolean("retired", false),
                    recommended, json.optInt("priority", 0), directory, modelScope, huggingFace,
                    modelScopeRevision, huggingFaceRevision, files);
        }

        boolean canDownload() {
            return !directoryName.isEmpty() && !entry.isEmpty() && !files.isEmpty()
                    && allFilesObtainable(files, modelScopeRepository, huggingFaceRepository);
        }

        boolean usesOfficialDownloads() {
            for (DownloadFile file : files) {
                if (!file.url.isEmpty()) {
                    return true;
                }
            }
            return false;
        }

        boolean requiresRepositoryDownloads() {
            for (DownloadFile file : files) {
                if (file.url.isEmpty() && file.content.isEmpty()) {
                    return true;
                }
            }
            return false;
        }

        private static boolean allFilesObtainable(List<DownloadFile> files,
                                                   String modelScope,
                                                   String huggingFace) {
            boolean repositoryAvailable = !modelScope.isEmpty() || !huggingFace.isEmpty();
            for (DownloadFile file : files) {
                if (!repositoryAvailable && file.url.isEmpty() && file.content.isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        private static String required(JSONObject json, String key) {
            String value = clean(json.optString(key, ""));
            if (value.isEmpty()) {
                throw new IllegalArgumentException("catalog field is required: " + key);
            }
            return value;
        }

        private static void validateComponent(String value, String field) {
            if (value.contains("/") || value.contains("\\") || value.contains("..")) {
                throw new IllegalArgumentException(field + " must be a single safe path component");
            }
        }

        private static void validateRelativePath(String value, String field) {
            if (value.startsWith("/") || value.startsWith("\\") || value.contains("..")) {
                throw new IllegalArgumentException(field + " must be a safe relative path");
            }
        }

        private static void validateRepository(String value, String field) {
            if (!value.isEmpty() && !REPOSITORY.matcher(value).matches()) {
                throw new IllegalArgumentException(field + " must be owner/name");
            }
        }

        private static void validateRevision(String value, String field) {
            if (value.isEmpty() || value.contains("..") || value.contains("?")
                    || value.contains("#") || value.contains("\\")) {
                throw new IllegalArgumentException(field + " is invalid");
            }
        }

        private static List<String> readStrings(JSONArray array) {
            List<String> values = new ArrayList<>();
            if (array == null) {
                return values;
            }
            for (int index = 0; index < array.length(); index++) {
                String value = clean(array.optString(index, ""));
                if (!value.isEmpty()) {
                    values.add(value);
                }
            }
            return values;
        }
    }

    static final class DownloadFile {
        final String path;
        final String sha256;
        final String url;
        final String compression;
        final String archiveSha256;
        final String content;

        private DownloadFile(String path, String sha256, String url, String compression,
                             String archiveSha256, String content) {
            this.path = path;
            this.sha256 = sha256;
            this.url = url;
            this.compression = compression;
            this.archiveSha256 = archiveSha256;
            this.content = content;
        }

        private static DownloadFile fromJson(JSONObject json) {
            String path = clean(json.optString("path", ""));
            if (path.isEmpty()) {
                throw new IllegalArgumentException("download file path is required");
            }
            if (path.startsWith("/") || path.startsWith("\\") || path.contains("..")) {
                throw new IllegalArgumentException("download file path must be safe: " + path);
            }
            String sha256 = clean(json.optString("sha256", ""));
            if (!sha256.isEmpty() && !SHA256.matcher(sha256).matches()) {
                throw new IllegalArgumentException("invalid SHA-256 for " + path);
            }
            String url = clean(json.optString("url", ""));
            if (!url.isEmpty()) {
                try {
                    URI parsed = new URI(url);
                    if (!"https".equalsIgnoreCase(parsed.getScheme())
                            || parsed.getHost() == null || parsed.getHost().isEmpty()
                            || parsed.getUserInfo() != null) {
                        throw new IllegalArgumentException(
                                "download URL must use HTTPS for " + path);
                    }
                } catch (java.net.URISyntaxException error) {
                    throw new IllegalArgumentException("invalid download URL for " + path, error);
                }
            }
            String compression = clean(json.optString("compression", "")).toLowerCase(Locale.ROOT);
            if (!compression.isEmpty() && !"gzip".equals(compression)) {
                throw new IllegalArgumentException("unsupported compression for " + path);
            }
            String archiveSha256 = clean(json.optString("archiveSha256", ""));
            if (!archiveSha256.isEmpty() && !SHA256.matcher(archiveSha256).matches()) {
                throw new IllegalArgumentException("invalid archive SHA-256 for " + path);
            }
            String content = json.has("content") ? json.optString("content", "") : "";
            if (content.getBytes(StandardCharsets.UTF_8).length > MAX_INLINE_CONTENT_BYTES) {
                throw new IllegalArgumentException("inline content is too large for " + path);
            }
            if (!content.isEmpty() && (!url.isEmpty() || !compression.isEmpty()
                    || !archiveSha256.isEmpty())) {
                throw new IllegalArgumentException("inline content cannot also be downloaded: " + path);
            }
            if (!compression.isEmpty() && (url.isEmpty() || archiveSha256.isEmpty()
                    || sha256.isEmpty())) {
                throw new IllegalArgumentException(
                        "compressed download needs URL and both SHA-256 values for " + path);
            }
            return new DownloadFile(path, sha256, url, compression, archiveSha256, content);
        }
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
