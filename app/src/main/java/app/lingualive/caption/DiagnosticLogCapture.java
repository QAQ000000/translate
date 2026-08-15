package app.lingualive.caption;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Captures both application processes from logcat while the caption service is alive. */
final class DiagnosticLogCapture {
    static final String STATUS_DISABLED = "disabled";
    static final String STATUS_WAITING = "waiting";
    static final String STATUS_STARTING = "starting";
    static final String STATUS_RECORDING = "recording";
    static final String STATUS_STOPPED = "stopped";
    static final String STATUS_ERROR = "error";

    private static final String TAG = "LinguaLive.Diagnostic";
    private static final String RELATIVE_DIRECTORY =
            Environment.DIRECTORY_DOWNLOADS + "/LinguaLive/logs";
    private static final long MAX_PART_BYTES = 25L * 1024L * 1024L;
    private static final long FLUSH_INTERVAL_MS = 1_000L;
    private static final Pattern UID_THREADTIME_LINE = Pattern.compile(
            "^(?:\\d{4}-)?\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}\\.\\d+"
                    + "(?:\\s+[+-]\\d{4})?\\s+(\\d+)\\s+\\d+\\s+\\d+\\s+[VDIWEF]\\s+.*$");

    private final Context context;
    private final Object lock = new Object();
    private Thread worker;
    private java.lang.Process logcatProcess;
    private boolean stopRequested;

    DiagnosticLogCapture(Context context) {
        this.context = context.getApplicationContext();
    }

    void sync(boolean enabled) {
        if (enabled) {
            start();
        } else {
            stop();
        }
    }

    void start() {
        synchronized (lock) {
            if (worker != null && worker.isAlive()) {
                return;
            }
            stopRequested = false;
            publishStatus(STATUS_STARTING, "正在创建诊断日志", null, null, null);
            worker = new Thread(this::captureLoop, "diagnostic-log-capture");
            worker.setDaemon(true);
            worker.start();
        }
    }

    void stop() {
        DiagnosticTrace.setEnabled(false);
        Thread thread;
        java.lang.Process process;
        synchronized (lock) {
            stopRequested = true;
            thread = worker;
            process = logcatProcess;
        }
        if (process != null) {
            process.destroy();
        }
        if (thread != null) {
            thread.interrupt();
            if (thread != Thread.currentThread()) {
                try {
                    thread.join(1_500L);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void captureLoop() {
        LogSink all = null;
        LogSink asr = null;
        LogSink translation = null;
        BufferedReader reader = null;
        String failure = null;
        int uid = Process.myUid();
        boolean filterInProcess = Build.VERSION.SDK_INT < Build.VERSION_CODES.S;
        boolean previousLineWasOurs = false;
        LogCategory previousCategory = LogCategory.GENERAL;
        String sessionName = ZonedDateTime.now().format(
                DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT))
                + "-p" + Process.myPid();
        try {
            all = createLogSink(sessionName, LogKind.ALL, filterInProcess);
            asr = createLogSink(sessionName, LogKind.ASR, filterInProcess);
            translation = createLogSink(sessionName, LogKind.TRANSLATION, filterInProcess);
            flush(all, asr, translation);
            publishStatus(STATUS_RECORDING, "正在记录", all, asr, translation);

            java.lang.Process process = new ProcessBuilder(logcatCommand(
                    Build.VERSION.SDK_INT, uid))
                    .redirectErrorStream(true)
                    .start();
            synchronized (lock) {
                logcatProcess = process;
                if (stopRequested) {
                    process.destroy();
                }
            }
            reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8));
            DiagnosticTrace.setEnabled(true);
            long lastFlush = SystemClock.elapsedRealtime();
            String line;
            while (!isStopRequested() && (line = reader.readLine()) != null) {
                boolean include = true;
                if (filterInProcess) {
                    LineOwnership ownership = lineOwnership(line, uid);
                    if (ownership == LineOwnership.OWN) {
                        previousLineWasOurs = true;
                    } else if (ownership == LineOwnership.OTHER) {
                        previousLineWasOurs = false;
                        include = false;
                    } else if (line.startsWith("---------")) {
                        include = true;
                    } else {
                        include = previousLineWasOurs;
                    }
                }
                if (!include) {
                    continue;
                }
                LogCategory category;
                if (line.startsWith("---------")) {
                    previousCategory = LogCategory.GENERAL;
                    category = LogCategory.GENERAL;
                } else if (isStructuredLogLine(line)) {
                    category = lineCategory(line);
                    previousCategory = category;
                } else {
                    category = previousCategory;
                }
                byte[] encoded = (line + "\n").getBytes(StandardCharsets.UTF_8);
                boolean rotated = writeLine(all, line, encoded.length,
                        sessionName, filterInProcess);
                if (category == LogCategory.ASR || category == LogCategory.BOTH) {
                    rotated |= writeLine(asr, line, encoded.length,
                            sessionName, filterInProcess);
                }
                if (category == LogCategory.TRANSLATION || category == LogCategory.BOTH) {
                    rotated |= writeLine(translation, line, encoded.length,
                            sessionName, filterInProcess);
                }
                if (rotated) {
                    publishStatus(STATUS_RECORDING, "正在记录，日志已分卷",
                            all, asr, translation);
                }
                long now = SystemClock.elapsedRealtime();
                if (now - lastFlush >= FLUSH_INTERVAL_MS) {
                    flush(all, asr, translation);
                    lastFlush = now;
                }
            }
            if (!isStopRequested()) {
                int exitCode = process.waitFor();
                failure = "日志进程意外结束（退出码 " + exitCode + "）";
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (!isStopRequested()) {
                failure = "诊断日志线程被中断";
            }
        } catch (Exception exception) {
            if (!isStopRequested()) {
                String message = exception.getMessage();
                failure = message == null || message.trim().isEmpty()
                        ? exception.getClass().getSimpleName() : message.trim();
                Log.e(TAG, "Diagnostic capture failed", exception);
            }
        } finally {
            DiagnosticTrace.setEnabled(false);
            closeQuietly(reader);
            java.lang.Process process;
            synchronized (lock) {
                process = logcatProcess;
                logcatProcess = null;
            }
            if (process != null) {
                process.destroy();
            }
            closeQuietly(all);
            closeQuietly(asr);
            closeQuietly(translation);
            synchronized (lock) {
                worker = null;
            }
            if (failure == null) {
                publishStatus(STATUS_STOPPED, "最近日志已完成", all, asr, translation);
            } else {
                publishStatus(STATUS_ERROR, failure, all, asr, translation);
            }
        }
    }

    private LogSink createLogSink(String sessionName, LogKind kind,
                                  boolean filteredInProcess) throws Exception {
        LogSink sink = new LogSink(kind);
        sink.file = createLogFile(sessionName, kind, sink.part);
        writeHeader(sink.file.writer, sink.part, filteredInProcess, kind);
        return sink;
    }

    private boolean writeLine(LogSink sink, String line, int encodedLength,
                              String sessionName, boolean filteredInProcess) throws Exception {
        boolean rotated = false;
        if (sink.file.bytesWritten + encodedLength > MAX_PART_BYTES) {
            sink.file.writer.write("\n--- continued in next file ---\n");
            sink.file.close();
            sink.part++;
            sink.file = createLogFile(sessionName, sink.kind, sink.part);
            writeHeader(sink.file.writer, sink.part, filteredInProcess, sink.kind);
            rotated = true;
        }
        sink.file.writer.write(line);
        sink.file.writer.newLine();
        sink.file.bytesWritten += encodedLength;
        return rotated;
    }

    private LogFile createLogFile(String sessionName, LogKind kind, int part)
            throws IOException {
        String suffix = part <= 1 ? "" : "-part" + part;
        String name = "LinguaLive-" + sessionName + "-" + kind.fileName
                + suffix + ".log.txt";
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIRECTORY);
        ContentResolver resolver = context.getContentResolver();
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new IOException("无法在下载目录创建日志文件");
        }
        OutputStream output = resolver.openOutputStream(uri, "w");
        if (output == null) {
            resolver.delete(uri, null, null);
            throw new IOException("无法打开诊断日志文件");
        }
        String storedName = queryDisplayName(resolver, uri, name);
        return new LogFile(uri, displayPath(storedName), new BufferedWriter(
                new OutputStreamWriter(output, StandardCharsets.UTF_8)));
    }

    private static String queryDisplayName(ContentResolver resolver, Uri uri, String fallback) {
        try (Cursor cursor = resolver.query(uri,
                new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String value = cursor.getString(0);
                if (value != null && !value.trim().isEmpty()) {
                    return value;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return fallback;
    }

    private void writeHeader(BufferedWriter writer, int part, boolean filteredInProcess,
                             LogKind kind)
            throws Exception {
        PackageInfo packageInfo = context.getPackageManager().getPackageInfo(
                context.getPackageName(), 0);
        writer.write("LinguaLive " + kind.headerName + " log\n");
        writer.write("started_at=" + ZonedDateTime.now().format(
                DateTimeFormatter.ISO_OFFSET_DATE_TIME) + "\n");
        writer.write("package=" + context.getPackageName() + "\n");
        writer.write("version=" + packageInfo.versionName + " ("
                + packageInfo.getLongVersionCode() + ")\n");
        writer.write("device=" + Build.MANUFACTURER + " " + Build.MODEL + "\n");
        writer.write("android=" + Build.VERSION.RELEASE + " sdk=" + Build.VERSION.SDK_INT + "\n");
        writer.write("uid=" + Process.myUid() + " owner_pid=" + Process.myPid() + "\n");
        writer.write("part=" + part + " uid_filter="
                + (filteredInProcess ? "application" : "logcat") + "\n");
        writer.write("log_type=" + kind.fileName + "\n");
        writer.write("asr_model=" + SettingsBridge.getString(
                context, "asr_model_id", "") + "\n");
        writer.write("translation_model=" + SettingsBridge.getString(
                context, "translation_model_id", "") + "\n");
        writer.write("input_language=" + SettingsBridge.getString(
                context, "input_language", "auto") + "\n");
        writer.write("target_language=" + SettingsBridge.getString(
                context, "target_language", "zh-CN") + "\n");
        writer.write("audio_source=" + SettingsBridge.getString(
                context, "audio_source", "microphone") + "\n");
        writer.write("warning=log may contain recognized or translated text and local paths\n");
        writer.write("--- logcat ---\n");
    }

    private void publishStatus(String status, String message, LogSink all,
                               LogSink asr, LogSink translation) {
        SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_LOG_STATUS, status);
        SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_LOG_MESSAGE, message);
        if (all != null && all.file != null) {
            SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_LOG_PATH,
                    all.file.path);
            SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_LOG_URI,
                    all.file.uri.toString());
        }
        if (asr != null && asr.file != null) {
            SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_ASR_LOG_PATH,
                    asr.file.path);
            SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_ASR_LOG_URI,
                    asr.file.uri.toString());
        }
        if (translation != null && translation.file != null) {
            SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_TRANSLATION_LOG_PATH,
                    translation.file.path);
            SettingsBridge.putString(context, MainActivity.PREF_DIAGNOSTIC_TRANSLATION_LOG_URI,
                    translation.file.uri.toString());
        }
    }

    private boolean isStopRequested() {
        synchronized (lock) {
            return stopRequested;
        }
    }

    static List<String> logcatCommand(int sdk, int uid) {
        List<String> command = new ArrayList<>();
        command.add("logcat");
        if (sdk >= Build.VERSION_CODES.S) {
            command.add("--uid=" + uid);
        }
        command.add("-v");
        command.add("uid,threadtime,year,zone");
        command.add("-T");
        command.add("1");
        return command;
    }

    static LineOwnership lineOwnership(String line, int uid) {
        if (line == null) {
            return LineOwnership.CONTINUATION;
        }
        Matcher matcher = UID_THREADTIME_LINE.matcher(line);
        if (!matcher.matches()) {
            return LineOwnership.CONTINUATION;
        }
        try {
            return Integer.parseInt(matcher.group(1)) == uid
                    ? LineOwnership.OWN : LineOwnership.OTHER;
        } catch (NumberFormatException ignored) {
            return LineOwnership.OTHER;
        }
    }

    static boolean isStructuredLogLine(String line) {
        return line != null && UID_THREADTIME_LINE.matcher(line).matches();
    }

    static LogCategory lineCategory(String line) {
        if (line == null || line.isEmpty()) {
            return LogCategory.GENERAL;
        }
        if (line.contains(" LinguaLive.Cpu:") || line.contains(" onnxruntime:")) {
            return LogCategory.BOTH;
        }
        if (line.contains(" LinguaLive.Recognize:")
                || line.contains(" LinguaLive.Vad:")
                || line.contains(" LinguaLive.ASR.Text:")
                || line.contains(" AudioRecord:")
                || line.contains(" android.media.AudioRecord:")) {
            return LogCategory.ASR;
        }
        if (line.contains(" LinguaLive.Translate:")
                || line.contains(" LinguaLive.Schedule:")
                || line.contains(" LinguaLive.Llama:")
                || line.contains(" LinguaLive.Translation.Text:")
                || line.contains(" libprotobuf-native:")) {
            return LogCategory.TRANSLATION;
        }
        return LogCategory.GENERAL;
    }

    static String displayPath(String fileName) {
        return "Download/LinguaLive/logs/" + fileName;
    }

    enum LineOwnership {
        OWN,
        OTHER,
        CONTINUATION
    }

    enum LogCategory {
        GENERAL,
        ASR,
        TRANSLATION,
        BOTH
    }

    private enum LogKind {
        ALL("all", "diagnostic"),
        ASR("asr", "ASR model"),
        TRANSLATION("translation", "translation model");

        final String fileName;
        final String headerName;

        LogKind(String fileName, String headerName) {
            this.fileName = fileName;
            this.headerName = headerName;
        }
    }

    private static void flush(LogSink... sinks) throws IOException {
        for (LogSink sink : sinks) {
            if (sink != null && sink.file != null) {
                sink.file.writer.flush();
            }
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
        }
    }

    private static final class LogFile implements AutoCloseable {
        final Uri uri;
        final String path;
        final BufferedWriter writer;
        long bytesWritten;

        LogFile(Uri uri, String path, BufferedWriter writer) {
            this.uri = uri;
            this.path = path;
            this.writer = writer;
        }

        @Override
        public void close() throws IOException {
            writer.flush();
            writer.close();
        }
    }

    private static final class LogSink implements AutoCloseable {
        final LogKind kind;
        int part = 1;
        LogFile file;

        LogSink(LogKind kind) {
            this.kind = kind;
        }

        @Override
        public void close() throws Exception {
            if (file != null) {
                file.close();
            }
        }
    }
}
