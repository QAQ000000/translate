package app.lingualive.caption;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Complete source-file index for one capture session, including closed rotation parts. */
final class DiagnosticLogSession {
    private static final Pattern LOG_NAME = Pattern.compile(
            "^LinguaLive-(.+)-(?:all|asr|translation)(?:-part[1-9][0-9]*)?\\.log\\.txt$");

    final String name;
    private final List<Part> parts = new ArrayList<>();

    DiagnosticLogSession(String name) {
        this.name = name;
    }

    void add(String uri, String fileName) {
        if (uri == null || uri.isEmpty() || fileName == null || fileName.isEmpty()
                || fileName.contains("/") || fileName.contains("\\")) {
            throw new IllegalArgumentException("Invalid diagnostic log part");
        }
        for (Part part : parts) {
            // Restore may enumerate the same MediaStore item through another volume URI.
            if (part.uri.equals(uri) || part.fileName.equals(fileName)) {
                return;
            }
        }
        parts.add(new Part(uri, fileName));
    }

    boolean isEmpty() {
        return parts.isEmpty();
    }

    String encode() throws JSONException {
        JSONObject result = new JSONObject();
        result.put("name", name);
        JSONArray files = new JSONArray();
        for (Part part : parts) {
            JSONObject file = new JSONObject();
            file.put("uri", part.uri);
            file.put("name", part.fileName);
            files.put(file);
        }
        result.put("files", files);
        return result.toString();
    }

    static DiagnosticLogSession decode(String encoded) throws JSONException {
        JSONObject value = new JSONObject(encoded);
        DiagnosticLogSession result = new DiagnosticLogSession(value.getString("name"));
        JSONArray files = value.getJSONArray("files");
        for (int index = 0; index < files.length(); index++) {
            JSONObject file = files.getJSONObject(index);
            result.add(file.getString("uri"), file.getString("name"));
        }
        return result;
    }

    static String sessionName(String fileName) {
        Matcher match = LOG_NAME.matcher(fileName == null ? "" : fileName);
        return match.matches() ? match.group(1) : null;
    }

    /**
     * The caller holds the capture I/O lock through flush and copy. The archive is a separate
     * closed byte stream; later writes and rotations of source files cannot change it.
     */
    void writeSnapshot(OutputStream output, Flusher flusher, SourceOpener opener)
            throws IOException {
        if (parts.isEmpty()) {
            throw new IOException("No diagnostic log session");
        }
        flusher.flush();
        try (ZipOutputStream archive = new ZipOutputStream(output)) {
            byte[] buffer = new byte[16 * 1024];
            for (Part part : parts) {
                archive.putNextEntry(new ZipEntry(part.fileName));
                try (InputStream input = opener.open(part.uri)) {
                    if (input == null) {
                        throw new IOException("Diagnostic log part is unavailable");
                    }
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        archive.write(buffer, 0, read);
                    }
                }
                archive.closeEntry();
            }
        }
    }

    interface Flusher {
        void flush() throws IOException;
    }

    interface SourceOpener {
        InputStream open(String uri) throws IOException;
    }

    static final class Part {
        final String uri;
        final String fileName;

        private Part(String uri, String fileName) {
            this.uri = uri;
            this.fileName = fileName;
        }
    }
}
