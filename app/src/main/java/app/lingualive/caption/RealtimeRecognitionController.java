package app.lingualive.caption;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.util.Iterator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Captures PCM, prioritizes speech, and keeps one local ASR inference active at a time. */
public final class RealtimeRecognitionController implements AutoCloseable {
    private static final String TAG = "LinguaLive.Recognize";
    private static final int SAMPLE_RATE = FbankExtractor.SAMPLE_RATE;
    private static final int READ_SAMPLES = 1600;
    private static final int FINAL_WINDOW_SAMPLES = SAMPLE_RATE * 5;
    private static final int PARTIAL_WINDOW_SAMPLES = SAMPLE_RATE * 6 / 5;
    private static final int PARTIAL_INTERVAL_SAMPLES = SAMPLE_RATE * 4 / 5;
    private static final int FINAL_INTERVAL_SAMPLES = SAMPLE_RATE * 3;
    private static final int MINIMUM_ENDPOINT_SAMPLES = SAMPLE_RATE * 4 / 5;
    private static final int SPEECH_START_READS = 2;
    private static final int SILENCE_ENDPOINT_READS = 6;
    private static final int MAXIMUM_PENDING_WINDOWS = 3;
    private static final Semaphore ENGINE_LEASE = new Semaphore(1, true);

    public interface Listener {
        void onStatus(String status);

        void onPartialText(String text);

        void onStableText(String text, boolean endpoint);

        void onError(String message);
    }

    private final Context context;
    private final File modelDirectory;
    private final File modelFile;
    private final String engineName;
    private final String format;
    private final String audioSource;
    private final String inputLanguage;
    private final long cpuMask;
    private final MediaProjection mediaProjection;
    private final Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean inferenceInFlight = new AtomicBoolean(false);
    private final ExecutorService inferenceExecutor = Executors.newSingleThreadExecutor();
    private final ArrayBlockingQueue<RecognitionWindow> inferenceQueue =
            new ArrayBlockingQueue<>(MAXIMUM_PENDING_WINDOWS);

    private final AtomicReference<AudioRecord> recorder = new AtomicReference<>();
    private volatile SpeechRecognitionEngine engine;
    private volatile Thread captureThread;
    private boolean ownsEngineLease;

    public RealtimeRecognitionController(Context context, File modelDirectory, File modelFile,
                                         String audioSource, String inputLanguage,
                                         MediaProjection mediaProjection,
                                         Listener listener) {
        this(context, modelDirectory, modelFile, audioSource, inputLanguage,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, "onnxruntime"),
                mediaProjection, listener);
    }

    public RealtimeRecognitionController(Context context, File modelDirectory, File modelFile,
                                         String audioSource, String inputLanguage, long cpuMask,
                                         MediaProjection mediaProjection,
                                         Listener listener) {
        this(context, modelDirectory, modelFile, "onnxruntime", "onnx", audioSource,
                inputLanguage, cpuMask, mediaProjection, listener);
    }

    public RealtimeRecognitionController(Context context, File modelDirectory, File modelFile,
                                         String engineName, String format, String audioSource,
                                         String inputLanguage, long cpuMask,
                                         MediaProjection mediaProjection,
                                         Listener listener) {
        this.context = context.getApplicationContext();
        this.modelDirectory = modelDirectory;
        this.modelFile = modelFile;
        this.engineName = engineName == null ? "" : engineName;
        this.format = format == null ? "" : format;
        this.audioSource = audioSource;
        this.inputLanguage = inputLanguage;
        this.cpuMask = CpuCoreSelection.sanitize(cpuMask,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, this.engineName));
        this.mediaProjection = mediaProjection;
        this.listener = listener;
    }

    public synchronized void start() {
        if (running.get()) {
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            listener.onError("未授予麦克风权限");
            return;
        }
        running.set(true);
        captureThread = new Thread(this::captureLoop, "asr-capture");
        captureThread.start();
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean uses(File directory, File file, String source, String language,
                        long requestedCpuMask) {
        return uses(directory, file, "onnxruntime", "onnx", source, language,
                requestedCpuMask);
    }

    public boolean uses(File directory, File file, String requestedEngine, String requestedFormat,
                        String source, String language, long requestedCpuMask) {
        return modelDirectory.equals(directory) && modelFile.equals(file)
                && engineName.equalsIgnoreCase(requestedEngine)
                && format.equalsIgnoreCase(requestedFormat)
                && audioSource.equals(source) && inputLanguage.equals(language)
                && cpuMask == CpuCoreSelection.sanitize(requestedCpuMask,
                CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, engineName));
    }

    private void captureLoop() {
        SileroVadEngine vad = null;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            if (!acquireEngineLease()) {
                return;
            }
            listener.onStatus("正在加载本地识别模型…");
            long effectiveMask = CpuCoreSelection.effectiveMaskForCurrentThread(cpuMask,
                    CpuCoreSelection.defaultMask(CpuCoreSelection.ROLE_ASR, engineName));
            Log.d(TAG, "engine=" + engineName + " format=" + format
                    + " cpu_cores=" + CpuCoreSelection.coreList(effectiveMask)
                    + " threads=" + CpuCoreSelection.threadCount(effectiveMask));
            SpeechRecognitionEngine openedEngine = SpeechRecognitionEngine.open(
                    engineName, format, modelDirectory, modelFile, inputLanguage, cpuMask);
            if (!running.get()) {
                openedEngine.close();
                return;
            }
            engine = openedEngine;
            try {
                vad = new SileroVadEngine(context);
                Log.d(TAG, "vad=silero status=ready");
            } catch (Exception vadError) {
                Log.w(TAG, "vad=adaptive-energy status=fallback reason="
                        + conciseError(vadError));
            }
            AdaptiveEnergyVad fallbackVad = new AdaptiveEnergyVad();
            inferenceExecutor.execute(this::inferenceLoop);
            int minimumBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minimumBuffer <= 0) {
                throw new IllegalStateException("设备不支持 16 kHz 单声道录音");
            }
            AudioRecord openedRecorder = createRecorder(Math.max(minimumBuffer * 2,
                    READ_SAMPLES * Short.BYTES * 2));
            if (openedRecorder.getState() != AudioRecord.STATE_INITIALIZED) {
                openedRecorder.release();
                throw new IllegalStateException("无法初始化" + sourceLabel() + "采集");
            }
            if (!running.get()) {
                openedRecorder.release();
                return;
            }
            recorder.set(openedRecorder);
            if (!running.get()) {
                releaseRecorder();
                return;
            }
            openedRecorder.startRecording();
            listener.onStatus("正在监听" + sourceLabel() + "…");
            short[] readBuffer = new short[READ_SAMPLES];
            PcmRingBuffer rollingAudio = new PcmRingBuffer(FINAL_WINDOW_SAMPLES);
            boolean speechActive = false;
            int pendingSpeechReads = 0;
            int silenceReads = 0;
            int nextSegmentId = 1;
            int activeSegmentId = 0;
            long segmentStartedAt = 0L;
            int segmentSamples = 0;
            int nextPartialAt = PARTIAL_WINDOW_SAMPLES;
            int nextFinalAt = FINAL_WINDOW_SAMPLES;
            while (running.get()) {
                int read = openedRecorder.read(readBuffer, 0, readBuffer.length);
                if (read < 0) {
                    if (!running.get()) {
                        break;
                    }
                    throw new IllegalStateException("音频采集已中断（错误码 " + read + "）");
                }
                if (read == 0) {
                    continue;
                }
                rollingAudio.append(readBuffer, read);
                boolean hasVoice;
                if (vad != null) {
                    try {
                        float probability = vad.observe(readBuffer, read);
                        hasVoice = VoiceActivityPolicy.hasVoice(probability, speechActive);
                    } catch (Exception vadError) {
                        Log.w(TAG, "vad=adaptive-energy status=runtime-fallback reason="
                                + conciseError(vadError));
                        vad.close();
                        vad = null;
                        hasVoice = fallbackVad.hasVoice(readBuffer, read, speechActive);
                    }
                } else {
                    hasVoice = fallbackVad.hasVoice(readBuffer, read, speechActive);
                }
                if (!speechActive) {
                    pendingSpeechReads = hasVoice ? pendingSpeechReads + 1 : 0;
                    if (pendingSpeechReads < SPEECH_START_READS) {
                        if (inferenceQueue.isEmpty()) {
                            listener.onStatus("正在监听" + sourceLabel() + "…");
                        }
                        continue;
                    }
                    speechActive = true;
                    activeSegmentId = nextSegmentId++;
                    segmentSamples = Math.min(rollingAudio.size(), pendingSpeechReads * READ_SAMPLES);
                    segmentStartedAt = SystemClock.elapsedRealtime()
                            - segmentSamples * 1000L / SAMPLE_RATE;
                    nextPartialAt = PARTIAL_WINDOW_SAMPLES;
                    nextFinalAt = FINAL_WINDOW_SAMPLES;
                    silenceReads = 0;
                    listener.onStatus("正在稳定识别连续语音…");
                    continue;
                }

                segmentSamples += read;
                silenceReads = hasVoice ? 0 : silenceReads + 1;
                while (segmentSamples >= nextPartialAt && nextPartialAt < nextFinalAt) {
                    submitWindow(rollingAudio.snapshotLast(PARTIAL_WINDOW_SAMPLES), activeSegmentId,
                            segmentStartedAt, false, false);
                    nextPartialAt += PARTIAL_INTERVAL_SAMPLES;
                }
                while (segmentSamples >= nextFinalAt) {
                    submitWindow(rollingAudio.snapshotLast(FINAL_WINDOW_SAMPLES), activeSegmentId,
                            segmentStartedAt, true, false);
                    nextFinalAt += FINAL_INTERVAL_SAMPLES;
                    nextPartialAt = Math.max(nextPartialAt,
                            segmentSamples + PARTIAL_INTERVAL_SAMPLES);
                }
                boolean forcedEndpoint = VoiceActivityPolicy.shouldForceEndpoint(segmentSamples);
                if (silenceReads >= SILENCE_ENDPOINT_READS || forcedEndpoint) {
                    if (segmentSamples >= MINIMUM_ENDPOINT_SAMPLES) {
                        submitWindow(rollingAudio.snapshotLast(FINAL_WINDOW_SAMPLES), activeSegmentId,
                                segmentStartedAt, true, true);
                    }
                    if (forcedEndpoint) {
                        Log.d(TAG, "segment=" + activeSegmentId
                                + " forced_endpoint_ms=" + segmentSamples * 1000L / SAMPLE_RATE);
                    }
                    speechActive = false;
                    pendingSpeechReads = 0;
                    silenceReads = 0;
                    segmentSamples = 0;
                }
            }
        } catch (Exception error) {
            if (running.get()) {
                Log.e(TAG, "recognition pipeline stopped", error);
                listener.onError(conciseError(error));
            }
        } finally {
            running.set(false);
            releaseRecorder();
            inferenceExecutor.shutdown();
            awaitInferenceShutdown();
            closeEngine();
            if (vad != null) {
                vad.close();
            }
            releaseEngineLease();
        }
    }

    private void submitWindow(short[] samples, int segmentId, long segmentStartedAt,
                              boolean finalCorrection, boolean endpoint) {
        RecognitionWindow window = new RecognitionWindow(samples, segmentId, segmentStartedAt,
                finalCorrection, endpoint);
        if (!finalCorrection && inferenceInFlight.get()) {
            listener.onStatus("正在追赶实时音频…");
            return;
        }
        if (!finalCorrection) {
            Iterator<RecognitionWindow> queued = inferenceQueue.iterator();
            while (queued.hasNext()) {
                if (!queued.next().finalCorrection) {
                    queued.remove();
                }
            }
        }
        if (!inferenceQueue.offer(window)) {
            if (!finalCorrection) {
                listener.onStatus("正在追赶实时音频…");
                return;
            }
            Iterator<RecognitionWindow> queued = inferenceQueue.iterator();
            while (queued.hasNext()) {
                if (!queued.next().finalCorrection) {
                    queued.remove();
                    break;
                }
            }
            if (!inferenceQueue.offer(window)) {
                inferenceQueue.poll();
                inferenceQueue.offer(window);
            }
            listener.onStatus("正在追赶实时音频…");
        } else {
            listener.onStatus(finalCorrection ? "正在修正字幕上下文…" : "正在识别连续语音…");
        }
    }

    private void inferenceLoop() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();
        int activeSegmentId = -1;
        while (running.get() || !inferenceQueue.isEmpty()) {
            try {
                RecognitionWindow window = inferenceQueue.poll(200, TimeUnit.MILLISECONDS);
                if (window == null) {
                    continue;
                }
                if (window.segmentId != activeSegmentId) {
                    assembler.reset();
                    activeSegmentId = window.segmentId;
                }
                SpeechRecognitionEngine activeEngine = engine;
                if (activeEngine != null) {
                    long inferenceStartedAt = SystemClock.elapsedRealtime();
                    String text;
                    inferenceInFlight.set(true);
                    try {
                        text = activeEngine.transcribe(window.samples, window.samples.length);
                    } finally {
                        inferenceInFlight.set(false);
                    }
                    long inferenceFinishedAt = SystemClock.elapsedRealtime();
                    Log.d(TAG, "segment=" + window.segmentId
                            + " kind=" + (window.finalCorrection ? "final" : "partial")
                            + " endpoint=" + window.endpoint
                            + " audio_ms=" + window.samples.length * 1000L / SAMPLE_RATE
                            + " queue_ms=" + (inferenceStartedAt - window.submittedAt)
                            + " inference_ms=" + (inferenceFinishedAt - inferenceStartedAt)
                            + " first_result_ms=" + (inferenceFinishedAt - window.segmentStartedAt));
                    StreamingTranscriptAssembler.Update update = assembler.accept(
                            text, window.finalCorrection, window.endpoint);
                    if (running.get() && update.changed && !update.displayText.isEmpty()) {
                        listener.onPartialText(update.displayText);
                    }
                    if (running.get() && (!update.stableText.isEmpty() || window.endpoint)) {
                        listener.onStableText(update.stableText, window.endpoint);
                    }
                    if (running.get()) {
                        listener.onStatus(inferenceQueue.isEmpty()
                                ? "正在监听" + sourceLabel() + "…" : "正在识别连续语音…");
                    }
                    if (window.endpoint) {
                        assembler.reset();
                        activeSegmentId = -1;
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception error) {
                if (running.get()) {
                    listener.onError(conciseError(error));
                }
            }
        }
    }

    private static final class RecognitionWindow {
        final short[] samples;
        final int segmentId;
        final long segmentStartedAt;
        final long submittedAt;
        final boolean finalCorrection;
        final boolean endpoint;

        RecognitionWindow(short[] samples, int segmentId, long segmentStartedAt,
                          boolean finalCorrection, boolean endpoint) {
            this.samples = samples;
            this.segmentId = segmentId;
            this.segmentStartedAt = segmentStartedAt;
            this.submittedAt = SystemClock.elapsedRealtime();
            this.finalCorrection = finalCorrection;
            this.endpoint = endpoint;
        }
    }

    private static final class PcmRingBuffer {
        private final short[] samples;
        private int writeIndex;
        private int size;

        PcmRingBuffer(int capacity) {
            samples = new short[capacity];
        }

        int size() {
            return size;
        }

        void append(short[] source, int count) {
            for (int index = 0; index < count; index++) {
                samples[writeIndex] = source[index];
                writeIndex = (writeIndex + 1) % samples.length;
                size = Math.min(samples.length, size + 1);
            }
        }

        short[] snapshotLast(int desiredSize) {
            int snapshotSize = Math.min(size, desiredSize);
            short[] snapshot = new short[snapshotSize];
            int start = (writeIndex - snapshotSize + samples.length) % samples.length;
            for (int index = 0; index < snapshotSize; index++) {
                snapshot[index] = samples[(start + index) % samples.length];
            }
            return snapshot;
        }
    }

    private AudioRecord createRecorder(int bufferSizeBytes) {
        // Runtime permission can be revoked after start(), so check again at the API boundary.
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("录音权限已被撤销");
        }
        if (!"internal".equals(audioSource)) {
            return new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes);
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw new IllegalStateException("内部音频需要 Android 10 或更高版本");
        }
        if (mediaProjection == null) {
            throw new IllegalStateException("缺少内部音频录屏授权");
        }
        AudioPlaybackCaptureConfiguration captureConfiguration =
                new AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build();
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        return new AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSizeBytes)
                .setAudioPlaybackCaptureConfig(captureConfiguration)
                .build();
    }

    private String sourceLabel() {
        return "internal".equals(audioSource) ? "内部音频" : "麦克风";
    }

    @Override
    public synchronized void close() {
        if (!running.getAndSet(false)) {
            return;
        }
        SpeechRecognitionEngine activeEngine = engine;
        if (activeEngine != null) {
            activeEngine.cancel();
        }
        releaseRecorder();
    }

    private void awaitInferenceShutdown() {
        try {
            if (!inferenceExecutor.awaitTermination(30, TimeUnit.SECONDS)) {
                inferenceExecutor.shutdownNow();
                inferenceExecutor.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException ignored) {
            inferenceExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private boolean acquireEngineLease() throws InterruptedException {
        while (running.get()) {
            if (ENGINE_LEASE.tryAcquire(100, TimeUnit.MILLISECONDS)) {
                if (!running.get()) {
                    ENGINE_LEASE.release();
                    return false;
                }
                ownsEngineLease = true;
                return true;
            }
        }
        return false;
    }

    private void releaseEngineLease() {
        if (ownsEngineLease) {
            ownsEngineLease = false;
            ENGINE_LEASE.release();
        }
    }

    private void releaseRecorder() {
        AudioRecord activeRecorder = recorder.getAndSet(null);
        if (activeRecorder == null) {
            return;
        }
        try {
            activeRecorder.stop();
        } catch (IllegalStateException ignored) {
        }
        activeRecorder.release();
    }

    private void closeEngine() {
        SpeechRecognitionEngine activeEngine = engine;
        engine = null;
        if (activeEngine != null) {
            activeEngine.close();
        }
    }

    private static String conciseError(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message.trim();
    }
}
