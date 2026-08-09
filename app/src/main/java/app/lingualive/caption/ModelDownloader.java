package app.lingualive.caption;

import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/** Resumable downloader used by the model catalog. HttpURLConnection honors ProxySelector. */
public final class ModelDownloader {
    private static final int BUFFER_SIZE = 1024 * 1024;

    public interface Progress {
        void onProgress(long downloaded, long total);
    }

    private ModelDownloader() {
    }

    public static File download(File destination, String modelScopeUrl, String huggingFaceUrl,
                                String sha256, Progress progress) throws Exception {
        Exception primaryError = null;
        if (modelScopeUrl != null && !modelScopeUrl.trim().isEmpty()) {
            try {
                return downloadOne(destination, modelScopeUrl, sha256, progress);
            } catch (Exception error) {
                primaryError = error;
            }
        }
        if (huggingFaceUrl != null && !huggingFaceUrl.trim().isEmpty()) {
            return downloadOne(destination, huggingFaceUrl, sha256, progress);
        }
        throw primaryError == null ? new IllegalArgumentException("没有可用的模型下载地址") : primaryError;
    }

    private static File downloadOne(File destination, String source, String sha256,
                                    Progress progress) throws Exception {
        File parent = destination.getCanonicalFile().getParentFile();
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw new IllegalStateException("无法创建模型目录");
        }
        File partial = new File(destination.getAbsolutePath() + ".part");
        long offset = partial.isFile() ? partial.length() : 0L;
        URL url = new URL(Uri.parse(source).toString());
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
        if (status < 200 || status >= 300) {
            connection.disconnect();
            throw new IllegalStateException("模型下载失败（HTTP " + status + "）");
        }
        if (!resumed) {
            offset = 0L;
        }
        long contentLength = connection.getContentLengthLong();
        long total = contentLength < 0 ? -1L : offset + contentLength;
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
            throw new IllegalStateException("模型 SHA-256 校验失败");
        }
        if (!partial.renameTo(destination)) {
            throw new IllegalStateException("无法完成模型文件写入");
        }
        return destination;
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
