package app.lingualive.caption;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Real loopback HTTP responses, including servers that violate Range semantics. */
public final class ModelDownloaderHttpTest {
    @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();
    private ModelHttpServer server;
    private String origin;
    private File destination;

    @Before public void startServer() throws Exception {
        server = new ModelHttpServer();
        origin = server.origin();
        destination = new File(temporaryFolder.getRoot(), "model.bin");
    }

    @After public void stopServer() throws Exception {
        server.close();
    }

    @Test public void hashlessPrefixWithoutStrongIdentityStartsOver() throws Exception {
        seed("/model", "AAAA", 8, "", "", "Mon, 23 Nov 2026 00:00:00 GMT");
        AtomicReference<String> range = new AtomicReference<>();
        server.createContext("/model", exchange -> {
            range.set(exchange.getRequestHeaders().getFirst("Range"));
            respond(exchange, 200, null, null, null, "BBBBBBBB");
        });

        download("/model", "");

        assertNull(range.get());
        assertEquals("BBBBBBBB", read(destination));
    }

    @Test public void weakEtagCannotIdentifyAHashlessPrefix() throws Exception {
        seed("/model", "AAAA", 8, "W/\"v1\"", "", "");
        AtomicReference<String> range = new AtomicReference<>();
        server.createContext("/model", exchange -> {
            range.set(exchange.getRequestHeaders().getFirst("Range"));
            respond(exchange, 200, null, "W/\"v2\"", null, "BBBBBBBB");
        });

        download("/model", "");

        assertNull(range.get());
        assertEquals("BBBBBBBB", read(destination));
    }

    @Test public void strongEtagIsSentAsIfRangeAndResumes() throws Exception {
        seed("/model", "AAAA", 8, "\"v1\"", "", "");
        AtomicReference<String> range = new AtomicReference<>();
        AtomicReference<String> validator = new AtomicReference<>();
        server.createContext("/model", exchange -> {
            range.set(exchange.getRequestHeaders().getFirst("Range"));
            validator.set(exchange.getRequestHeaders().getFirst("If-Range"));
            respond(exchange, 206, "bytes 4-7/8", "\"v1\"", null, "BBBB");
        });

        download("/model", "");

        assertEquals("bytes=4-", range.get());
        assertEquals("\"v1\"", validator.get());
        assertEquals("AAAABBBB", read(destination));
        assertFalse(metadata().exists());
    }

    @Test public void expectedDigestAllowsVerifiedResumeWithoutEtag() throws Exception {
        String hash = hash("AAAABBBB");
        seed("/model", "AAAA", 8, "", hash, "");
        server.createContext("/model", exchange ->
                respond(exchange, 206, "bytes 4-7/8", null, null, "BBBB"));

        download("/model", hash);

        assertEquals("AAAABBBB", read(destination));
    }

    @Test public void vanishedEtagRestartsInsteadOfSplicing() throws Exception {
        changedIdentityRestarts(null, null, "");
    }

    @Test public void changedEtagRestartsInsteadOfSplicing() throws Exception {
        changedIdentityRestarts("\"v2\"", null, "");
    }

    @Test public void changedLastModifiedRestartsInsteadOfSplicing() throws Exception {
        changedIdentityRestarts("\"v1\"", "Tue, 24 Nov 2026 00:00:00 GMT",
                "Mon, 23 Nov 2026 00:00:00 GMT");
    }

    private void changedIdentityRestarts(String etag, String modified, String oldModified)
            throws Exception {
        seed("/model", "AAAA", 8, "\"v1\"", "", oldModified);
        AtomicInteger count = new AtomicInteger();
        AtomicReference<String> retryRange = new AtomicReference<>("unset");
        server.createContext("/model", exchange -> {
            if (count.incrementAndGet() == 1) {
                respond(exchange, 206, "bytes 4-7/8", etag, modified, "BBBB");
            } else {
                retryRange.set(exchange.getRequestHeaders().getFirst("Range"));
                respond(exchange, 200, null, "\"v2\"", modified, "BBBBBBBB");
            }
        });

        download("/model", "");

        assertEquals(2, count.get());
        assertNull(retryRange.get());
        assertEquals("BBBBBBBB", read(destination));
    }

    @Test public void fullResponseToRangeReplacesTheOldPrefix() throws Exception {
        seed("/model", "AAAA", 8, "\"v1\"", "", "");
        server.createContext("/model", exchange ->
                respond(exchange, 200, null, "\"v2\"", null, "BBBBBBBB"));

        download("/model", "");

        assertEquals("BBBBBBBB", read(destination));
    }

    @Test public void changedExpectedHashDoesNotReuseOldMetadata() throws Exception {
        seed("/model", "AAAA", 8, "\"v1\"", hash("AAAAAAAA"), "");
        AtomicReference<String> range = new AtomicReference<>();
        server.createContext("/model", exchange -> {
            range.set(exchange.getRequestHeaders().getFirst("Range"));
            respond(exchange, 200, null, "\"v1\"", null, "BBBBBBBB");
        });

        download("/model", hash("BBBBBBBB"));

        assertNull(range.get());
        assertEquals("BBBBBBBB", read(destination));
    }

    @Test public void shortRangeKeepsPrefixAndMetadataUntilTheObjectIsComplete() throws Exception {
        seed("/model", "AAAA", 10, "\"v1\"", "", "");
        AtomicInteger count = new AtomicInteger();
        AtomicReference<String> resumedRange = new AtomicReference<>();
        server.createContext("/model", exchange -> {
            if (count.incrementAndGet() == 1) {
                respond(exchange, 206, "bytes 4-7/10", "\"v1\"", null, "BBBB");
            } else {
                resumedRange.set(exchange.getRequestHeaders().getFirst("Range"));
                respond(exchange, 206, "bytes 8-9/10", "\"v1\"", null, "CC");
            }
        });

        assertThrows(IOException.class, () -> download("/model", ""));
        assertFalse(destination.exists());
        assertEquals("AAAABBBB", read(partial()));
        assertTrue(metadata().isFile());

        download("/model", "");

        assertEquals("bytes=8-", resumedRange.get());
        assertEquals("AAAABBBBCC", read(destination));
    }

    @Test public void truncatedBodyCannotBePublishedDespiteNormalEof() throws Exception {
        server.createContext("/model", exchange -> {
            exchange.getResponseHeaders().set("ETag", "\"v1\"");
            exchange.sendResponseHeaders(200, 10);
            exchange.getResponseBody().write("AAAABBBB".getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });

        assertThrows(IOException.class, () -> download("/model", ""));

        assertFalse(destination.exists());
        assertEquals("AAAABBBB", read(partial()));
        assertTrue(metadata().isFile());
    }

    @Test public void interruptedFreshResponseDoesNotRetainTheOldValidator() throws Exception {
        seed("/model", "AAAA", 10, "\"old\"", "", "");
        AtomicInteger requests = new AtomicInteger();
        AtomicReference<String> retryRange = new AtomicReference<>("unset");
        server.createContext("/model", exchange -> {
            if (requests.incrementAndGet() == 1) {
                // The new object has no validator. Its truncated prefix must not inherit "old".
                exchange.sendResponseHeaders(200, 10);
                exchange.getResponseBody().write("BBBB".getBytes(StandardCharsets.UTF_8));
                exchange.close();
            } else {
                retryRange.set(exchange.getRequestHeaders().getFirst("Range"));
                respond(exchange, 200, null, null, null, "CCCCCCCCCC");
            }
        });

        assertThrows(IOException.class, () -> download("/model", ""));
        assertEquals("BBBB", read(partial()));
        download("/model", "");

        assertNull(retryRange.get());
        assertEquals("CCCCCCCCCC", read(destination));
    }

    @Test public void contradictoryRangeLengthGetsOnlyOneFreshRetry() throws Exception {
        seed("/model", "AAAA", 8, "\"v1\"", "", "");
        AtomicInteger count = new AtomicInteger();
        server.createContext("/model", exchange -> {
            if (count.incrementAndGet() == 1) {
                respond(exchange, 206, "bytes 4-7/8", "\"v1\"", null, "BBB");
            } else {
                respond(exchange, 200, null, "\"v1\"", null, "AAAABBBB");
            }
        });

        download("/model", "");

        assertEquals(2, count.get());
        assertEquals("AAAABBBB", read(destination));
    }

    @Test public void unknownRangeTotalIsNotPublished() throws Exception {
        seed("/model", "AAAA", 8, "\"v1\"", "", "");
        server.createContext("/model", exchange ->
                respond(exchange, 206, "bytes 4-7/*", "\"v1\"", null, "BBBB"));

        assertThrows(IOException.class, () -> download("/model", ""));

        assertFalse(destination.exists());
        assertEquals("AAAABBBB", read(partial()));
        assertTrue(metadata().isFile());
    }

    @Test public void repeatedMalformedRangesFallBackAfterTwoRequests() throws Exception {
        AtomicInteger primary = new AtomicInteger();
        AtomicInteger fallback = new AtomicInteger();
        server.createContext("/bad", exchange -> {
            primary.incrementAndGet();
            respond(exchange, 206, null, null, null, "garbage");
        });
        server.createContext("/good", exchange -> {
            fallback.incrementAndGet();
            respond(exchange, 200, null, "\"good\"", null, "complete");
        });

        ModelDownloader.download(destination, origin + "/bad", origin + "/good", "", null);

        assertEquals(2, primary.get());
        assertEquals(1, fallback.get());
        assertEquals("complete", read(destination));
    }

    @Test public void firstMalformedRangeCanRecoverWithOneFreshRequest() throws Exception {
        AtomicInteger count = new AtomicInteger();
        server.createContext("/model", exchange -> {
            if (count.incrementAndGet() == 1) {
                respond(exchange, 206, "bytes 4-7/8", null, null, "BBBB");
            } else {
                respond(exchange, 206, "bytes 0-7/8", "\"v1\"", null, "AAAABBBB");
            }
        });

        download("/model", "");

        assertEquals(2, count.get());
        assertEquals("AAAABBBB", read(destination));
    }

    @Test public void unsatisfiedRangeGetsOneFreshRequest() throws Exception {
        seed("/model", "AAAA", 8, "\"v1\"", "", "");
        AtomicInteger count = new AtomicInteger();
        server.createContext("/model", exchange -> {
            if (count.incrementAndGet() == 1) {
                exchange.sendResponseHeaders(416, -1);
                exchange.close();
            } else {
                respond(exchange, 200, null, "\"v2\"", null, "BBBBBBBB");
            }
        });

        download("/model", "");

        assertEquals(2, count.get());
        assertEquals("BBBBBBBB", read(destination));
    }

    @Test public void fallbackNeverReusesTheOtherSourcesPrefix() throws Exception {
        seed("/bad", "AAAA", 8, "\"v1\"", "", "");
        AtomicReference<String> range = new AtomicReference<>();
        server.createContext("/bad", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.createContext("/good", exchange -> {
            range.set(exchange.getRequestHeaders().getFirst("Range"));
            respond(exchange, 200, null, "\"v1\"", null, "BBBBBBBB");
        });

        ModelDownloader.download(destination, origin + "/bad", origin + "/good", "", null);

        assertNull(range.get());
        assertEquals("BBBBBBBB", read(destination));
    }

    @Test public void digestMismatchRemovesInvalidPrefixAndUsesFallback() throws Exception {
        server.createContext("/bad", exchange ->
                respond(exchange, 200, null, "\"v1\"", null, "bad-data"));
        server.createContext("/good", exchange ->
                respond(exchange, 200, null, "\"v2\"", null, "complete"));

        ModelDownloader.download(destination, origin + "/bad", origin + "/good",
                hash("complete"), null);

        assertEquals("complete", read(destination));
        assertFalse(partial().exists());
        assertFalse(metadata().exists());
    }

    private void download(String path, String hash) throws Exception {
        ModelDownloader.download(destination, origin + path, "", hash, null);
    }

    private void seed(String path, String prefix, long total, String etag,
                      String hash, String modified) throws Exception {
        Files.write(partial().toPath(), prefix.getBytes(StandardCharsets.UTF_8));
        Properties properties = new Properties();
        properties.setProperty("source", origin + path);
        properties.setProperty("total", Long.toString(total));
        properties.setProperty("etag", etag);
        properties.setProperty("sha256", hash);
        properties.setProperty("lastModified", modified);
        try (FileOutputStream output = new FileOutputStream(metadata())) {
            properties.store(output, "test");
        }
    }

    private File partial() {
        return new File(destination.getAbsolutePath() + ".part");
    }

    private File metadata() {
        return new File(partial().getAbsolutePath() + ".meta");
    }

    private static void respond(ModelHttpServer.Exchange exchange, int status, String range, String etag,
                                String modified, String content) throws IOException {
        if (range != null) exchange.getResponseHeaders().set("Content-Range", range);
        if (etag != null) exchange.getResponseHeaders().set("ETag", etag);
        if (modified != null) exchange.getResponseHeaders().set("Last-Modified", modified);
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try {
            exchange.getResponseBody().write(bytes);
        } finally {
            exchange.close();
        }
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static String hash(String content) throws Exception {
        StringBuilder hash = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256")
                .digest(content.getBytes(StandardCharsets.UTF_8))) {
            hash.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return hash.toString();
    }
}
