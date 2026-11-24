package app.lingualive.caption;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Discovers self-contained model folders without hard-coding folder names. */
public final class ModelRepository {
    private static final String MANIFEST_NAME = "manifest.json";
    private static final int MAX_DISCOVERY_DEPTH = 4;

    private ModelRepository() {
    }

    public static List<ModelInfo> discover(File root) {
        return discover(root, null, ModelCatalog.empty());
    }

    public static List<ModelInfo> discover(File root, String expectedRole) {
        return discover(root, expectedRole, ModelCatalog.empty());
    }

    static List<ModelInfo> discover(File root, String expectedRole, ModelCatalog catalog) {
        return discover(root, expectedRole, catalog, 0);
    }

    static List<ModelInfo> inspectInstallation(File staging, String expectedRole) {
        // The published folder will be one level below the role's discovery root.
        return discover(staging, expectedRole, ModelCatalog.empty(), 1);
    }

    private static List<ModelInfo> discover(File root, String expectedRole, ModelCatalog catalog,
                                            int initialDepth) {
        if (root == null || !root.isDirectory()) {
            return Collections.emptyList();
        }
        List<File> manifestFiles = new ArrayList<>();
        collectManifests(root, initialDepth, manifestFiles);
        List<ModelInfo> result = new ArrayList<>();
        for (File manifest : manifestFiles) {
            ModelInfo info = parseManifest(manifest, catalog);
            if (info != null && (expectedRole == null || expectedRole.equals(info.role))) {
                result.add(info);
            }
        }
        Collections.sort(result, new Comparator<ModelInfo>() {
            @Override
            public int compare(ModelInfo left, ModelInfo right) {
                int role = left.role.compareTo(right.role);
                return role != 0 ? role : left.name.compareToIgnoreCase(right.name);
            }
        });
        return result;
    }

    static String selectionIdentity(ModelInfo model) {
        try {
            return "directory:" + model.directory.getCanonicalPath();
        } catch (java.io.IOException ignored) {
            return "directory:" + model.directory.getAbsolutePath();
        }
    }

    static ModelInfo findSelected(List<ModelInfo> models, String identity) {
        for (ModelInfo model : models) {
            if (selectionIdentity(model).equals(identity)) {
                return model;
            }
        }
        // Preferences written before directory identities used only the catalog ID.
        if (identity != null && !identity.startsWith("directory:")) {
            for (ModelInfo model : models) {
                if (model.id.equals(identity)) {
                    return model;
                }
            }
        }
        return null;
    }

    public static int countFiles(File root) {
        return countFiles(root, 0);
    }

    private static int countFiles(File node, int depth) {
        if (node == null || !node.exists() || depth > 12) {
            return 0;
        }
        if (node.isFile()) {
            return 1;
        }
        File[] children = node.listFiles();
        if (children == null) {
            return 0;
        }
        int count = 0;
        for (File child : children) {
            count += countFiles(child, depth + 1);
        }
        return count;
    }

    private static void collectManifests(File directory, int depth, List<File> target) {
        if (depth > MAX_DISCOVERY_DEPTH) {
            return;
        }
        File[] children = directory.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isFile() && MANIFEST_NAME.equals(child.getName())) {
                target.add(child);
            } else if (child.isDirectory() && !child.getName().startsWith(".")) {
                collectManifests(child, depth + 1, target);
            }
        }
    }

    private static ModelInfo parseManifest(File manifest, ModelCatalog catalog) {
        try {
            JSONObject json = new JSONObject(readUtf8(manifest));
            File directory = manifest.getParentFile();
            String id = nonEmpty(json.optString("id"), directory.getName());
            String role = nonEmpty(json.optString("role"), "other").toLowerCase(Locale.ROOT);
            ModelCatalog.Entry catalogEntry = catalog == null ? null : catalog.find(id);
            if (catalogEntry != null && !catalogEntry.role.equals(role)) {
                catalogEntry = null;
            }
            String name = nonEmpty(json.optString("name"), id);
            String displayName = nonEmpty(json.optString("displayName"),
                    catalogEntry == null ? name : nonEmpty(catalogEntry.displayName, name));
            String summary = nonEmpty(json.optString("summary"),
                    catalogEntry == null ? "" : catalogEntry.summary);
            String format = nonEmpty(json.optString("format"), "unknown");
            String engine = nonEmpty(json.optString("engine"), "unknown");
            String entry = json.optString("entry", "").trim();
            String source = json.optString("source", "").trim();
            String version = json.optString("version", "").trim();
            String size = json.optString("size", "").trim();
            String performance = nonEmpty(json.optString("performance", ""),
                    catalogEntry == null ? "" : catalogEntry.performance);
            String strengths = nonEmpty(json.optString("strengths", ""),
                    catalogEntry == null ? "" : catalogEntry.strengths);
            String requirements = nonEmpty(json.optString("requirements", ""),
                    catalogEntry == null ? "" : catalogEntry.requirements);
            String sourceLanguage = json.optString("sourceLanguage", "").trim();
            String targetLanguage = json.optString("targetLanguage", "").trim();
            List<String> languages = readStringArray(json.optJSONArray("languages"));
            List<String> declaredFiles = readStringArray(json.optJSONArray("files"));

            File entryFile = null;
            boolean safeEntry = !entry.isEmpty();
            String directoryPath = directory.getCanonicalPath();
            if (safeEntry) {
                entryFile = new File(directory, entry).getCanonicalFile();
                safeEntry = entryFile.getPath().startsWith(directoryPath + File.separator);
            }
            boolean declaredFilesReady = !declaredFiles.isEmpty();
            boolean entryDeclared = false;
            for (String relativePath : declaredFiles) {
                File requiredFile = new File(directory, relativePath).getCanonicalFile();
                if (entryFile != null && entryFile.equals(requiredFile)) {
                    entryDeclared = true;
                }
                if (!requiredFile.getPath().startsWith(directoryPath + File.separator)
                        || !requiredFile.isFile() || requiredFile.length() <= 0) {
                    declaredFilesReady = false;
                    break;
                }
            }
            declaredFilesReady = declaredFilesReady && entryDeclared;
            boolean ready = safeEntry && entryFile != null && entryFile.isFile()
                    && entryFile.length() > 0 && declaredFilesReady;
            return new ModelInfo(id, name, displayName, summary, role, format, engine,
                    entry, source, version, size,
                    performance, strengths, requirements, sourceLanguage, targetLanguage,
                    languages, directory, entryFile, ready,
                    catalogEntry != null && catalogEntry.retired,
                    catalogEntry == null ? 0 : catalogEntry.priority);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static List<String> readStringArray(JSONArray array) {
        List<String> values = new ArrayList<>();
        if (array == null) {
            return values;
        }
        for (int index = 0; index < array.length(); index++) {
            String value = array.optString(index, "").trim();
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return values;
    }

    private static String readUtf8(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static String nonEmpty(String value, String fallback) {
        String trimmed = value == null ? "" : value.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    public static final class ModelInfo {
        public final String id;
        public final String name;
        public final String displayName;
        public final String summary;
        public final String role;
        public final String format;
        public final String engine;
        public final String entry;
        public final String source;
        public final String version;
        public final String declaredSize;
        public final String performance;
        public final String strengths;
        public final String requirements;
        public final String sourceLanguage;
        public final String targetLanguage;
        public final List<String> languages;
        public final File directory;
        public final File entryFile;
        public final boolean ready;
        public final boolean retired;
        public final int priority;

        private ModelInfo(String id, String name, String displayName, String summary,
                          String role, String format, String engine,
                          String entry, String source, String version, String declaredSize,
                          String performance, String strengths, String requirements,
                          String sourceLanguage, String targetLanguage,
                          List<String> languages, File directory, File entryFile,
                          boolean ready, boolean retired, int priority) {
            this.id = id;
            this.name = name;
            this.displayName = displayName;
            this.summary = summary;
            this.role = role;
            this.format = format;
            this.engine = engine;
            this.entry = entry;
            this.source = source;
            this.version = version;
            this.declaredSize = declaredSize;
            this.performance = performance;
            this.strengths = strengths;
            this.requirements = requirements;
            this.sourceLanguage = sourceLanguage;
            this.targetLanguage = targetLanguage;
            this.languages = languages;
            this.directory = directory;
            this.entryFile = entryFile;
            this.ready = ready;
            this.retired = retired;
            this.priority = priority;
        }

        public String selectionLabel() {
            return displayName + (ready ? " · 已就绪" : " · 模型文件不完整");
        }
    }
}
