package app.lingualive.caption;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** Resumable downloader used by the model catalog. HttpURLConnection honors ProxySelector. */
public final class ModelDownloader {
    private static final int BUFFER_SIZE = 1024 * 1024;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+|\\*)");

    public interface Progress {
        void onProgress(long downloaded, long total);
    }

    private ModelDownloader() {
    }

    public static File download(File destination, String primaryUrl, String fallbackUrl,
                                String sha256, Progress progress) throws Exception {
        Exception primaryError = null;
        if (primaryUrl != null && !primaryUrl.trim().isEmpty()) {
            try {
                return downloadOne(destination, primaryUrl, sha256, progress);
            } catch (Exception error) {
                primaryError = error;
            }
        }
        if (fallbackUrl != null && !fallbackUrl.trim().isEmpty()) {
            return downloadOne(destination, fallbackUrl, sha256, progress);
        }
        throw primaryError == null ? new IllegalArgumentException("没有可用的模型下载地址") : primaryError;
    }

    public static File downloadGzip(File destination, String primaryUrl, String fallbackUrl,
                                    String archiveSha256, String outputSha256,
                                    Progress progress) throws Exception {
        File archive = new File(destination.getAbsolutePath() + ".gz.download");
        if (archive.isFile() && archiveSha256 != null
                && archiveSha256.equalsIgnoreCase(sha256(archive))) {
            // A previous inflate failure can reuse the already verified archive.
        } else {
            if (archive.exists() && !archive.delete()) {
                throw new IllegalStateException("无法清理损坏的模型压缩包");
            }
            download(archive, primaryUrl, fallbackUrl, archiveSha256, progress);
        }
        inflateGzip(archive, destination, outputSha256);
        if (!archive.delete() && archive.exists()) {
            archive.deleteOnExit();
        }
        return destination;
    }

    static File inflateGzip(File archive, File destination, String outputSha256)
            throws Exception {
        File parent = destination.getCanonicalFile().getParentFile();
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw new IllegalStateException("无法创建模型目录");
        }
        File partial = new File(destination.getAbsolutePath() + ".inflate.part");
        if (partial.exists() && !partial.delete()) {
            throw new IllegalStateException("无法清理模型解压临时文件");
        }
        try (InputStream input = new GZIPInputStream(new java.io.FileInputStream(archive));
             FileOutputStream output = new FileOutputStream(partial)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            output.getFD().sync();
        } catch (Exception error) {
            partial.delete();
            throw error;
        }
        if (outputSha256 != null && !outputSha256.trim().isEmpty()
                && !outputSha256.equalsIgnoreCase(sha256(partial))) {
            partial.delete();
            throw new IllegalStateException("模型解压后 SHA-256 校验失败");
        }
        if (destination.exists() && !destination.delete()) {
            partial.delete();
            throw new IllegalStateException("无法替换模型文件");
        }
        if (!partial.renameTo(destination)) {
            partial.delete();
            throw new IllegalStateException("无法完成模型解压写入");
        }
        return destination;
    }

    static File installInlineContent(File destination, String content, String outputSha256)
            throws Exception {
        File parent = destination.getCanonicalFile().getParentFile();
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw new IllegalStateException("无法创建模型目录");
        }
        File partial = new File(destination.getAbsolutePath() + ".inline.part");
        try (FileOutputStream output = new FileOutputStream(partial)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
        if (outputSha256 != null && !outputSha256.trim().isEmpty()
                && !outputSha256.equalsIgnoreCase(sha256(partial))) {
            partial.delete();
            throw new IllegalStateException("内置模型配置 SHA-256 校验失败");
        }
        if (destination.exists() && !destination.delete()) {
            partial.delete();
            throw new IllegalStateException("无法替换模型配置");
        }
        if (!partial.renameTo(destination)) {
            partial.delete();
            throw new IllegalStateException("无法完成模型配置写入");
        }
        return destination;
    }

    static boolean isVerified(File file, String expectedSha256) throws Exception {
        return file.isFile() && file.length() > 0
                && (expectedSha256 == null || expectedSha256.trim().isEmpty()
                || expectedSha256.equalsIgnoreCase(sha256(file)));
    }

    private static File downloadOne(File destination, String source, String sha256,
                                    Progress progress) throws Exception {
        File parent = destination.getCanonicalFile().getParentFile();
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw new IllegalStateException("无法创建模型目录");
        }
        File partial = new File(destination.getAbsolutePath() + ".part");
        File metadata = new File(partial.getAbsolutePath() + ".meta");
        // A bad range or changed object gets one fresh request, then the other source.
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return transfer(destination, source, sha256, progress, partial, metadata);
            } catch (ResetRequired error) {
                resetPartial(partial, metadata);
                if (attempt == 1) {
                    throw new IOException("模型下载源持续返回无效的续传响应", error);
                }
            }
        }
        throw new AssertionError("unreachable");
    }

    private static File transfer(File destination, String source, String expectedSha256,
                                 Progress progress, File partial, File metadata) throws Exception {
        long offset = partial.isFile() ? partial.length() : 0L;
        String expectedHash = expectedSha256 == null ? ""
                : expectedSha256.trim().toLowerCase(Locale.ROOT);
        Properties saved = loadMetadata(metadata);
        String previousEtag = strongEtag(saved.getProperty("etag", ""));
        long previousTotal = positiveLong(saved.getProperty("total", ""));
        if (offset > 0L && (!source.equals(saved.getProperty("source", ""))
                || !expectedHash.equals(saved.getProperty("sha256", ""))
                || previousTotal <= offset
                || (expectedHash.isEmpty() && previousEtag.isEmpty()))) {
            resetPartial(partial, metadata);
            offset = 0L;
        }
        // Opening without an explicit Proxy delegates to Android's system ProxySelector.
        HttpURLConnection connection = (HttpURLConnection) new URL(source).openConnection();
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(60_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (offset > 0) {
            connection.setRequestProperty("Range", "bytes=" + offset + "-");
            String validator = !previousEtag.isEmpty() ? previousEtag
                    : saved.getProperty("lastModified", "");
            if (!validator.isEmpty()) {
                connection.setRequestProperty("If-Range", validator);
            }
        }
        try {
            int status = connection.getResponseCode();
            if (offset > 0L && status == 416) {
                throw new ResetRequired("续传范围已失效");
            }
            boolean ranged = status == HttpURLConnection.HTTP_PARTIAL;
            if (status != HttpURLConnection.HTTP_OK && !ranged) {
                throw new IOException("模型下载失败（HTTP " + status + "）");
            }
            long contentLength = connection.getContentLengthLong();
            long total = contentLength;
            long responseLength = contentLength;
            if (ranged) {
                long[] range = parseContentRange(connection.getHeaderField("Content-Range"));
                if (range == null || range[0] != offset
                        || (contentLength >= 0L && contentLength != range[1] - range[0] + 1L)) {
                    throw new ResetRequired("续传区间或长度无效");
                }
                total = range[2];
                responseLength = range[1] - range[0] + 1L;
                if (offset > 0L) {
                    String modified = saved.getProperty("lastModified", "");
                    if ((!previousEtag.isEmpty()
                            && !previousEtag.equals(connection.getHeaderField("ETag")))
                            || (!modified.isEmpty()
                            && !modified.equals(connection.getHeaderField("Last-Modified")))
                            || (total > 0L && total != previousTotal)) {
                        throw new ResetRequired("续传对象已改变");
                    }
                }
            } else {
                // If-Range mismatch or a server that ignores Range sends a whole new object.
                offset = 0L;
            }
            Properties current = new Properties();
            current.setProperty("source", source);
            current.setProperty("sha256", expectedHash);
            current.setProperty("total", Long.toString(total));
            String etag = connection.getHeaderField("ETag");
            if (etag != null) {
                current.setProperty("etag", etag);
            }
            String modified = connection.getHeaderField("Last-Modified");
            if (modified != null) {
                current.setProperty("lastModified", modified);
            }
            long downloaded = offset;
            // Truncate before replacing metadata so a failed fresh request cannot label an
            // old prefix with the new object's validator.
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(partial, offset > 0L)) {
                saveMetadata(metadata, current);
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (responseLength >= 0L && downloaded - offset > responseLength - count) {
                        throw new ResetRequired("下载内容超出声明区间");
                    }
                    output.write(buffer, 0, count);
                    downloaded += count;
                    if (progress != null) {
                        progress.onProgress(downloaded, total);
                    }
                }
                output.getFD().sync();
            }
            if ((responseLength >= 0L && downloaded - offset != responseLength)
                    || (total >= 0L && downloaded != total) || downloaded <= 0L
                    || (ranged && total < 0L)) {
                // Keep a correctly identified prefix for a later resume; never publish it.
                throw new IOException("模型文件尚未下载完整");
            }
            if (!expectedHash.isEmpty() && !expectedHash.equalsIgnoreCase(sha256(partial))) {
                resetPartial(partial, metadata);
                throw new IOException("模型 SHA-256 校验失败");
            }
            if (destination.exists() || !partial.renameTo(destination)) {
                throw new IOException("无法完成模型文件写入");
            }
            metadata.delete();
            return destination;
        } finally {
            connection.disconnect();
        }
    }

    private static Properties loadMetadata(File file) {
        Properties properties = new Properties();
        if (!file.isFile()) {
            return properties;
        }
        try (InputStream input = new java.io.FileInputStream(file)) {
            properties.load(input);
        } catch (Exception ignored) {
            // An unreadable sidecar must not make a potentially recoverable download unsafe.
        }
        return properties;
    }

    private static void saveMetadata(File file, Properties properties) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) {
            properties.store(output, "LinguaLive model download");
            output.getFD().sync();
        }
    }

    private static void resetPartial(File partial, File metadata) throws IOException {
        if ((partial.exists() && !partial.delete()) || (metadata.exists() && !metadata.delete())) {
            throw new IOException("无法清理失效的模型续传文件");
        }
    }

    private static String strongEtag(String value) {
        return value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2
                ? value : "";
    }

    private static long positiveLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static long[] parseContentRange(String value) {
        Matcher match = CONTENT_RANGE.matcher(value == null ? "" : value.trim());
        if (!match.matches()) {
            return null;
        }
        long start = positiveLong(match.group(1));
        long end = positiveLong(match.group(2));
        long total = "*".equals(match.group(3)) ? -1L : positiveLong(match.group(3));
        if (start < 0L || end < start || end == Long.MAX_VALUE
                || (!"*".equals(match.group(3)) && (total <= end || total <= 0L))) {
            return null;
        }
        return new long[]{start, end, total};
    }

    private static final class ResetRequired extends IOException {
        ResetRequired(String message) {
            super(message);
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }
        StringBuilder value = new StringBuilder(64);
        for (byte item : digest.digest()) {
            value.append(String.format(Locale.ROOT, "%02x", item & 0xff));
        }
        return value.toString();
    }
}
