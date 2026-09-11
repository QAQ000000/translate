package app.lingualive.caption;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Static helpers for model file import, catalog manifests and capability checks.
 * Model files remain outside the APK; these helpers never touch Activity state.
 */
final class ModelFiles {

    private ModelFiles() {
    }

    static String remoteTranslationConfigurationError(
            String apiUrl, String model, String apiKey) {
        if (apiUrl.isEmpty()) {
            return "请输入远程 API 地址";
        }
        Uri uri = Uri.parse(apiUrl);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || TextUtils.isEmpty(uri.getHost())) {
            return "远程 API 必须使用有效的 HTTPS 地址";
        }
        if (model.isEmpty()) {
            return "请输入远程模型名";
        }
        if (apiKey.isEmpty()) {
            return "请输入远程 API Key";
        }
        return null;
    }

    static String downloadSourceLabel(ModelCatalog.Entry entry, String preference) {
        if (entry.usesOfficialDownloads() && !entry.requiresRepositoryDownloads()) {
            return entry.source.toLowerCase(java.util.Locale.ROOT).contains("mozilla")
                    ? "Mozilla 模型官方源" : "模型官方源";
        }
        return ModelDownloadSource.label(preference);
    }

    static void writeRecommendedManifest(File directory, ModelCatalog.Entry entry)
            throws Exception {
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IllegalStateException("无法创建模型目录");
        }
        JSONObject manifest = new JSONObject();
        manifest.put("id", entry.id);
        manifest.put("name", entry.displayName);
        manifest.put("displayName", entry.displayName);
        manifest.put("summary", entry.summary);
        manifest.put("role", entry.role);
        manifest.put("size", entry.size);
        manifest.put("version", entry.version);
        manifest.put("engine", entry.engine);
        manifest.put("format", entry.format);
        manifest.put("entry", entry.entry);
        manifest.put("source", entry.source);
        manifest.put("sourceLanguage", entry.sourceLanguage);
        manifest.put("targetLanguage", entry.targetLanguage);
        manifest.put("performance", entry.performance);
        manifest.put("strengths", entry.strengths);
        manifest.put("requirements", entry.requirements);
        manifest.put("languages", new JSONArray(entry.languages));
        JSONArray files = new JSONArray();
        for (ModelCatalog.DownloadFile file : entry.files) {
            files.put(file.path);
        }
        manifest.put("files", files);
        File manifestFile = new File(directory, "manifest.json");
        try (FileOutputStream output = new FileOutputStream(manifestFile)) {
            output.write(manifest.toString(2).getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
    }

    static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    return cursor.getString(column);
                }
            }
        }
        return "imported-model.bin";
    }

    static String documentDisplayName(ContentResolver resolver, Uri uri) {
        String[] projection = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (RuntimeException ignored) {
        }
        return "imported-model";
    }

    static File uniqueFile(File directory, String name) {
        File candidate = new File(directory, name);
        int suffix = 2;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        while (candidate.exists()) {
            candidate = new File(directory, stem + "-" + suffix + extension);
            suffix++;
        }
        return candidate;
    }

    static File uniqueDirectory(File directory, String name) {
        File candidate = new File(directory, name);
        int suffix = 2;
        while (candidate.exists()) {
            candidate = new File(directory, name + "-" + suffix);
            suffix++;
        }
        return candidate;
    }

    static String sanitizeFileName(String name) {
        return name == null ? "" : name.replaceAll("[^A-Za-z0-9._-]", "_")
                .replace("..", "_");
    }

    /** Import names provide a conservative hint; users can also copy folders directly. */
    static boolean looksLikeTranslationModel(Uri source) {
        String value = source == null ? "" : source.toString().toLowerCase(java.util.Locale.ROOT);
        return value.contains("translat") || value.contains("opus")
                || value.contains("qwen") || value.contains("marian");
    }

    static void copyDocumentTree(ContentResolver resolver, Uri treeUri,
                                 File destination) throws Exception {
        String rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri);
        copyTreeChildren(resolver, treeUri, rootDocumentId, destination);
    }

    private static void copyTreeChildren(ContentResolver resolver, Uri treeUri,
                                         String parentDocumentId, File destination) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId);
        String[] projection = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        try (Cursor cursor = resolver.query(children, projection, null, null, null)) {
            if (cursor == null) {
                throw new IllegalStateException("无法读取模型目录");
            }
            int idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
            int nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
            int typeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE);
            while (cursor.moveToNext()) {
                String childId = cursor.getString(idColumn);
                String name = sanitizeFileName(cursor.getString(nameColumn));
                if (name.isEmpty()) {
                    name = "unnamed";
                }
                String mimeType = cursor.getString(typeColumn);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                    File childDirectory = uniqueDirectory(destination, name);
                    if (!childDirectory.mkdirs()) {
                        throw new IllegalStateException("无法创建子目录：" + name);
                    }
                    copyTreeChildren(resolver, treeUri, childId, childDirectory);
                } else {
                    Uri document = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                    copyUriToFile(resolver, document, uniqueFile(destination, name));
                }
            }
        }
    }

    static void copyUriToFile(ContentResolver resolver, Uri uri,
                              File destination) throws Exception {
        try (InputStream input = resolver.openInputStream(uri);
             OutputStream output = new FileOutputStream(destination)) {
            if (input == null) {
                throw new IllegalStateException("无法读取所选文件");
            }
            byte[] buffer = new byte[1024 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
        }
    }

    static int defaultModelSelection(List<ModelRepository.ModelInfo> models) {
        int selected = 0;
        for (int index = 1; index < models.size(); index++) {
            if (models.get(index).priority > models.get(selected).priority) {
                selected = index;
            }
        }
        return selected;
    }

    static boolean isSupportedAsr(ModelRepository.ModelInfo model) {
        return SpeechRecognitionEngine.supports(model.engine, model.format);
    }

    static boolean isSupportedTranslation(ModelRepository.ModelInfo model) {
        return ("onnxruntime-marian".equalsIgnoreCase(model.engine)
                && "onnx".equalsIgnoreCase(model.format))
                || ("llama.cpp".equalsIgnoreCase(model.engine)
                && "gguf".equalsIgnoreCase(model.format))
                || ("bergamot".equalsIgnoreCase(model.engine)
                && "bergamot".equalsIgnoreCase(model.format));
    }
}
