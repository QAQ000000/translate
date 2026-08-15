package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public final class DiagnosticLogCaptureTest {
    @Test
    public void android13CommandFiltersBothProcessesByUid() {
        List<String> command = DiagnosticLogCapture.logcatCommand(33, 10330);

        assertTrue(command.contains("--uid=10330"));
        assertEquals("1", command.get(command.size() - 1));
    }

    @Test
    public void android11CommandFallsBackToApplicationSideFiltering() {
        List<String> command = DiagnosticLogCapture.logcatCommand(30, 10625);

        assertFalse(command.contains("--uid=10625"));
        assertTrue(command.contains("uid,threadtime,year,zone"));
    }

    @Test
    public void recognizesOwnUidWithYearAndTimezone() {
        String line = "2026-08-15 00:24:44.901 +0800 10330 20127 20159 "
                + "D LinguaLive.Recognize: endpoint=true";

        assertEquals(DiagnosticLogCapture.LineOwnership.OWN,
                DiagnosticLogCapture.lineOwnership(line, 10330));
        assertEquals(DiagnosticLogCapture.LineOwnership.OTHER,
                DiagnosticLogCapture.lineOwnership(line, 10625));
    }

    @Test
    public void recognizesLegacyThreadtimeWithoutYearOrTimezone() {
        String line = "08-15 00:18:58.883 10625 15190 15346 I LinguaLive.Translate: ready";

        assertEquals(DiagnosticLogCapture.LineOwnership.OWN,
                DiagnosticLogCapture.lineOwnership(line, 10625));
    }

    @Test
    public void leavesStackTraceAndDividerAsContinuations() {
        assertEquals(DiagnosticLogCapture.LineOwnership.CONTINUATION,
                DiagnosticLogCapture.lineOwnership("    at example.Class.method(Class.java:1)", 1));
        assertEquals(DiagnosticLogCapture.LineOwnership.CONTINUATION,
                DiagnosticLogCapture.lineOwnership("--------- beginning of main", 1));
    }

    @Test
    public void exposesPublicDownloadPath() {
        assertEquals("Download/LinguaLive/logs/example.log.txt",
                DiagnosticLogCapture.displayPath("example.log.txt"));
    }

    @Test
    public void categorizesRecognitionModelAndAudioLines() {
        assertEquals(DiagnosticLogCapture.LogCategory.ASR,
                DiagnosticLogCapture.lineCategory(logLine("LinguaLive.Recognize",
                        "segment=1 text")));
        assertEquals(DiagnosticLogCapture.LogCategory.ASR,
                DiagnosticLogCapture.lineCategory(logLine("LinguaLive.ASR.Text",
                        "state=final text=hello")));
        assertEquals(DiagnosticLogCapture.LogCategory.ASR,
                DiagnosticLogCapture.lineCategory(logLine("AudioRecord", "start")));
    }

    @Test
    public void categorizesTranslationProcessAndTextLines() {
        assertEquals(DiagnosticLogCapture.LogCategory.TRANSLATION,
                DiagnosticLogCapture.lineCategory(logLine("LinguaLive.Translate",
                        "first_token_ms=90")));
        assertEquals(DiagnosticLogCapture.LogCategory.TRANSLATION,
                DiagnosticLogCapture.lineCategory(logLine("LinguaLive.Translation.Text",
                        "event=result translation=test")));
        assertEquals(DiagnosticLogCapture.LogCategory.TRANSLATION,
                DiagnosticLogCapture.lineCategory(logLine("LinguaLive.Llama", "load model")));
        assertEquals(DiagnosticLogCapture.LogCategory.TRANSLATION,
                DiagnosticLogCapture.lineCategory(logLine("LinguaLive.Schedule", "dispatch")));
    }

    @Test
    public void sharesAmbiguousRuntimeLinesWithBothModelLogs() {
        assertEquals(DiagnosticLogCapture.LogCategory.BOTH,
                DiagnosticLogCapture.lineCategory(logLine("LinguaLive.Cpu", "affinity")));
        assertEquals(DiagnosticLogCapture.LogCategory.BOTH,
                DiagnosticLogCapture.lineCategory(logLine("onnxruntime", "session")));
        assertEquals(DiagnosticLogCapture.LogCategory.GENERAL,
                DiagnosticLogCapture.lineCategory(logLine("Activity", "resumed")));
    }

    @Test
    public void identifiesStructuredLinesSeparatelyFromStackTraceContinuations() {
        assertTrue(DiagnosticLogCapture.isStructuredLogLine(
                logLine("LinguaLive.Translate", "total_ms=100")));
        assertFalse(DiagnosticLogCapture.isStructuredLogLine(
                "    at example.Class.method(Class.java:1)"));
    }

    private static String logLine(String tag, String message) {
        return "2026-08-15 00:24:44.901 +0800 10330 20127 20159 D "
                + tag + ": " + message;
    }
}
