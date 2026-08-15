package app.lingualive.caption;

import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Properties;
import java.util.zip.GZIPInputStream;

/** Resumable downloader used by the model catalog. HttpURLConnection honors ProxySelector. */
public final class ModelDownloader {
    private static final int BUFFER_SIZE = 1024 * 1024;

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
        long offset = partial.isFile() ? partial.length() : 0L;
        URL url = new URL(Uri.parse(source).toString());
        Properties saved = loadMetadata(metadata);
        if (offset > 0L && !source.equals(saved.getProperty("source", ""))) {
            resetPartial(partial, metadata);
            offset = 0L;
        }
        if (offset > 0L && saved.getProperty("total", "").isEmpty()) {
            resetPartial(partial, metadata);
            offset = 0L;
        }
        // Opening without an explicit Proxy delegates to Android's system ProxySelector.
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(60_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (offset > 0) {
            connection.setRequestProperty("Range", "bytes=" + offset + "-");
        }
        int status = connection.getResponseCode();
        boolean resumed = status == HttpURLConnection.HTTP_PARTIAL;
        if (offset > 0L && status == 416) {
            connection.disconnect();
            resetPartial(partial, metadata);
            return downloadOne(destination, source, sha256, progress);
        }
        if (status < 200 || status >= 300) {
            connection.disconnect();
            throw new IllegalStateException("模型下载失败（HTTP " + status + "）");
        }
        if (!resumed) {
            offset = 0L;
        }
        if (resumed) {
            String contentRange = connection.getHeaderField("Content-Range");
            if (!contentRangeStartsAt(contentRange, offset)) {
                connection.disconnect();
                resetPartial(partial, metadata);
                return downloadOne(destination, source, sha256, progress);
            }
            String previousEtag = saved.getProperty("etag", "");
            String currentEtag = connection.getHeaderField("ETag");
            if (!previousEtag.isEmpty() && currentEtag != null
                    && !previousEtag.equals(currentEtag)) {
                connection.disconnect();
                resetPartial(partial, metadata);
                return downloadOne(destination, source, sha256, progress);
            }
        }
        long contentLength = connection.getContentLengthLong();
        long total = resumed ? contentRangeTotal(connection.getHeaderField("Content-Range"))
                : (contentLength < 0 ? -1L : contentLength);
        if (total > 0L) {
            saved.setProperty("total", Long.toString(total));
        }
        saved.setProperty("source", source);
        String etag = connection.getHeaderField("ETag");
        if (etag != null && !etag.trim().isEmpty()) {
            saved.setProperty("etag", etag);
        }
        String modified = connection.getHeaderField("Last-Modified");
        if (modified != null && !modified.trim().isEmpty()) {
            saved.setProperty("lastModified", modified);
        }
        saveMetadata(metadata, saved);
        try (InputStream input = connection.getInputStream();
             FileOutputStream output = new FileOutputStream(partial, resumed)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            long downloaded = offset;
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                downloaded += count;
                if (progress != null) {
                    progress.onProgress(downloaded, total);
                }
            }
            output.getFD().sync();
        } finally {
            connection.disconnect();
        }
        if (sha256 != null && !sha256.trim().isEmpty()
                && !sha256.equalsIgnoreCase(sha256(partial))) {
            resetPartial(partial, metadata);
            throw new IllegalStateException("模型 SHA-256 校验失败");
        }
        if (!partial.renameTo(destination)) {
            throw new IllegalStateException("无法完成模型文件写入");
        }
        metadata.delete();
        return destination;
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

    private static void resetPartial(File partial, File metadata) {
        partial.delete();
        metadata.delete();
    }

    private static boolean contentRangeStartsAt(String value, long offset) {
        if (value == null) {
            return false;
        }
        int space = value.indexOf(' ');
        int dash = value.indexOf('-', space + 1);
        if (space < 0 || dash < 0) {
            return false;
        }
        try {
            return Long.parseLong(value.substring(space + 1, dash).trim()) == offset;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static long contentRangeTotal(String value) {
        if (value == null) {
            return -1L;
        }
        int slash = value.indexOf('/');
        if (slash < 0) {
            return -1L;
        }
        try {
            return Long.parseLong(value.substring(slash + 1).trim());
        } catch (NumberFormatException ignored) {
            return -1L;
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
