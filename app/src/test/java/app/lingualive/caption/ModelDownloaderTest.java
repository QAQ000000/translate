package app.lingualive.caption;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

public final class ModelDownloaderTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void inflateGzipWritesVerifiedOutput() throws Exception {
        byte[] expected = "verified model data".getBytes(StandardCharsets.UTF_8);
        File archive = gzip("model.gz", expected);
        File output = new File(temporaryFolder.getRoot(), "models/model.bin");

        ModelDownloader.inflateGzip(archive, output, sha256(expected));

        assertArrayEquals(expected, Files.readAllBytes(output.toPath()));
        assertFalse(new File(output.getAbsolutePath() + ".inflate.part").exists());
    }

    @Test
    public void inflateGzipRejectsOutputHashMismatch() throws Exception {
        File archive = gzip("bad.gz", "model data".getBytes(StandardCharsets.UTF_8));
        File output = new File(temporaryFolder.getRoot(), "bad/model.bin");

        assertThrows(IllegalStateException.class, () ->
                ModelDownloader.inflateGzip(archive, output, sha256(
                        "different".getBytes(StandardCharsets.UTF_8))));
        assertFalse(output.exists());
        assertFalse(new File(output.getAbsolutePath() + ".inflate.part").exists());
    }

    @Test
    public void inlineContentIsWrittenAndVerified() throws Exception {
        String content = "models:\n  - model.bin\n";
        File output = new File(temporaryFolder.getRoot(), "inline/config.yml");

        ModelDownloader.installInlineContent(output, content,
                sha256(content.getBytes(StandardCharsets.UTF_8)));

        assertArrayEquals(content.getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(output.toPath()));
    }

    @Test
    public void verifiedArchiveIsReusedAfterAnInflateRetry() throws Exception {
        byte[] expected = "retry without redownload".getBytes(StandardCharsets.UTF_8);
        File output = new File(temporaryFolder.getRoot(), "retry/model.bin");
        File archive = new File(output.getAbsolutePath() + ".gz.download");
        assertFalse(archive.getParentFile().exists());
        archive.getParentFile().mkdirs();
        try (GZIPOutputStream stream = new GZIPOutputStream(new FileOutputStream(archive))) {
            stream.write(expected);
        }

        ModelDownloader.downloadGzip(output, "https://invalid.example/model.gz", "",
                sha256(Files.readAllBytes(archive.toPath())), sha256(expected), null);

        assertArrayEquals(expected, Files.readAllBytes(output.toPath()));
        assertFalse(archive.exists());
    }

    private File gzip(String name, byte[] content) throws Exception {
        File archive = new File(temporaryFolder.getRoot(), name);
        try (GZIPOutputStream output = new GZIPOutputStream(new FileOutputStream(archive))) {
            output.write(content);
        }
        return archive;
    }

    private static String sha256(byte[] content) throws Exception {
        StringBuilder value = new StringBuilder(64);
        for (byte item : MessageDigest.getInstance("SHA-256").digest(content)) {
            value.append(String.format(Locale.ROOT, "%02x", item & 0xff));
        }
        return value.toString();
    }
}
