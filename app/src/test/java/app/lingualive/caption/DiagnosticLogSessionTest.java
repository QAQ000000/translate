package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class DiagnosticLogSessionTest {
    @Test
    public void snapshotIncludesEveryKindAndEveryClosedRotationPart() throws Exception {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        Map<String, byte[]> sources = new LinkedHashMap<>();
        add(session, sources, "all", "all before rotation");
        add(session, sources, "asr", "asr before rotation");
        add(session, sources, "translation", "translation before rotation");
        add(session, sources, "all-part2", "all after rotation");
        add(session, sources, "asr-part2", "asr after rotation");
        add(session, sources, "translation-part2", "translation after rotation");
        add(session, sources, "all-part3", "latest all");

        Map<String, String> files = unzip(snapshot(session, sources));

        assertEquals(7, files.size());
        assertEquals("all before rotation", files.get(fileName("all")));
        assertEquals("translation before rotation", files.get(fileName("translation")));
        assertEquals("asr after rotation", files.get(fileName("asr-part2")));
        assertEquals("translation after rotation", files.get(fileName("translation-part2")));
        assertEquals("latest all", files.get(fileName("all-part3")));
    }

    @Test
    public void flushesActiveWriterBeforeOpeningAnySource() throws Exception {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        session.add("all", fileName("all"));
        ByteArrayOutputStream source = new ByteArrayOutputStream();
        BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(source, StandardCharsets.UTF_8));
        writer.write("buffered tail");
        AtomicBoolean flushed = new AtomicBoolean();
        ByteArrayOutputStream archive = new ByteArrayOutputStream();

        session.writeSnapshot(archive, () -> {
            writer.flush();
            flushed.set(true);
        }, uri -> {
            assertTrue(flushed.get());
            return new ByteArrayInputStream(source.toByteArray());
        });

        assertEquals("buffered tail", unzip(archive.toByteArray()).get(fileName("all")));
    }

    @Test
    public void sharedArchiveNeverGainsLaterTextOrRotationParts() throws Exception {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        Map<String, byte[]> sources = new LinkedHashMap<>();
        add(session, sources, "all", "before sharing");

        byte[] firstShare = snapshot(session, sources);
        sources.put("all", bytes("before sharing\nprivate text after sharing"));
        add(session, sources, "all-part2", "later private rotation");

        Map<String, String> firstFiles = unzip(firstShare);
        assertEquals(1, firstFiles.size());
        assertEquals("before sharing", firstFiles.get(fileName("all")));
        assertFalse(firstFiles.containsKey(fileName("all-part2")));
        Map<String, String> nextFiles = unzip(snapshot(session, sources));
        assertEquals(2, nextFiles.size());
        assertEquals("before sharing\nprivate text after sharing",
                nextFiles.get(fileName("all")));
        assertEquals("later private rotation", nextFiles.get(fileName("all-part2")));
    }

    @Test
    public void stoppedSessionRestoresCompleteIndexWithoutLiveWriters() throws Exception {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        Map<String, byte[]> sources = new LinkedHashMap<>();
        add(session, sources, "all", "first");
        add(session, sources, "all-part2", "second");
        add(session, sources, "asr", "recognition");
        add(session, sources, "translation", "translation");

        DiagnosticLogSession restored = DiagnosticLogSession.decode(session.encode());

        assertEquals("session", restored.name);
        assertEquals(unzip(snapshot(session, sources)), unzip(snapshot(restored, sources)));
        assertEquals(4, unzip(snapshot(restored, sources)).size());
    }

    @Test
    public void restoredIndexReconcilesUriAliasesWithoutDuplicatingZipEntries() throws Exception {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        String originalUri = "content://media/external_primary/downloads/101";
        String recoveredUri = "content://media/external/downloads/101";
        session.add(originalUri, fileName("all"));
        DiagnosticLogSession restored = DiagnosticLogSession.decode(session.encode());
        restored.add(recoveredUri, fileName("all"));
        restored.add("content://media/external/downloads/102", fileName("all-part2"));
        Map<String, byte[]> sources = new LinkedHashMap<>();
        sources.put(originalUri, bytes("first closed volume"));
        sources.put(recoveredUri, bytes("first closed volume"));
        sources.put("content://media/external/downloads/102", bytes("recovered tail volume"));

        Map<String, String> files = unzip(snapshot(restored, sources));

        assertEquals(2, files.size());
        assertEquals("first closed volume", files.get(fileName("all")));
        assertEquals("recovered tail volume", files.get(fileName("all-part2")));
    }

    @Test
    public void copiesLargeUtf8VolumeAcrossShortReadsWithoutTruncatingIt() throws Exception {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        session.add("all", fileName("all"));
        String text = "识别字幕🙂 / translated text\n".repeat(2_000);
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        byte[] source = bytes(text);
        assertTrue(source.length > 16 * 1024);

        session.writeSnapshot(archive, () -> { }, uri -> new ByteArrayInputStream(source) {
            @Override
            public synchronized int read(byte[] target, int offset, int length) {
                return super.read(target, offset, Math.min(length, 7));
            }
        });

        assertEquals(text, unzip(archive.toByteArray()).get(fileName("all")));
    }

    @Test
    public void missingPartFailsInsteadOfReturningOnlyRemainingVolumes() {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        Map<String, byte[]> sources = new LinkedHashMap<>();
        add(session, sources, "all", "first");
        session.add("missing", fileName("all-part2"));

        assertThrows(IOException.class, () -> snapshot(session, sources));
    }

    @Test
    public void readFailureClosesSourceAndRejectsTruncatedSnapshot() {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        session.add("all", fileName("all"));
        AtomicBoolean sourceClosed = new AtomicBoolean();
        InputStream source = new InputStream() {
            private boolean firstRead = true;

            @Override
            public int read() throws IOException {
                if (firstRead) {
                    firstRead = false;
                    return 'a';
                }
                throw new IOException("source read failed");
            }

            @Override
            public void close() {
                sourceClosed.set(true);
            }
        };

        assertThrows(IOException.class, () -> session.writeSnapshot(
                new ByteArrayOutputStream(), () -> { }, uri -> source));
        assertTrue(sourceClosed.get());
    }

    @Test
    public void archiveCloseFailureIsPropagatedBeforePublication() {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        session.add("all", fileName("all"));
        AtomicBoolean destinationClosed = new AtomicBoolean();
        OutputStream destination = new ByteArrayOutputStream() {
            @Override
            public void close() throws IOException {
                destinationClosed.set(true);
                throw new IOException("destination close failed");
            }
        };

        assertThrows(IOException.class, () -> session.writeSnapshot(
                destination, () -> { },
                uri -> new ByteArrayInputStream(bytes("complete source"))));
        assertTrue(destinationClosed.get());
    }

    @Test
    public void flushFailureNeverOpensSourceFiles() {
        DiagnosticLogSession session = new DiagnosticLogSession("session");
        session.add("all", fileName("all"));
        AtomicBoolean opened = new AtomicBoolean();

        assertThrows(IOException.class, () -> session.writeSnapshot(
                new ByteArrayOutputStream(), () -> {
                    throw new IOException("write failed");
                }, uri -> {
                    opened.set(true);
                    return new ByteArrayInputStream(bytes("unflushed"));
                }));
        assertFalse(opened.get());
    }

    @Test
    public void legacyNamesGroupAllKindsAndVolumesButExcludeSnapshots() {
        String name = "20260815-002444-p1234";
        assertEquals(name, DiagnosticLogSession.sessionName("LinguaLive-" + name + "-all.log.txt"));
        assertEquals(name, DiagnosticLogSession.sessionName(
                "LinguaLive-" + name + "-asr-part12.log.txt"));
        assertEquals(name, DiagnosticLogSession.sessionName(
                "LinguaLive-" + name + "-translation-part2.log.txt"));
        assertNull(DiagnosticLogSession.sessionName("LinguaLive-" + name + "-snapshot.zip"));
        assertNull(DiagnosticLogSession.sessionName(null));
    }

    private static void add(DiagnosticLogSession session, Map<String, byte[]> sources,
                            String part, String text) {
        session.add(part, fileName(part));
        sources.put(part, bytes(text));
    }

    private static String fileName(String part) {
        return "LinguaLive-session-" + part + ".log.txt";
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] snapshot(DiagnosticLogSession session, Map<String, byte[]> sources)
            throws IOException {
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        session.writeSnapshot(archive, () -> { }, uri -> {
            byte[] source = sources.get(uri);
            return source == null ? null : new ByteArrayInputStream(source);
        });
        return archive.toByteArray();
    }

    private static Map<String, String> unzip(byte[] archive) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                ByteArrayOutputStream contents = new ByteArrayOutputStream();
                zip.transferTo(contents);
                files.put(entry.getName(), contents.toString(StandardCharsets.UTF_8.name()));
            }
        }
        return files;
    }
}
