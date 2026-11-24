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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/** Captures PCM, prioritizes speech, and keeps one local ASR inference active at a time. */
public final class RealtimeRecognitionController implements AutoCloseable {
    private static final String TAG = "LinguaLive.Recognize";
    private static final int SAMPLE_RATE = FbankExtractor.SAMPLE_RATE;
    private static final int READ_SAMPLES = 1600;
    // Final corrections are only interim context updates; the endpoint still
    // submits the complete segment. A 4 s window trims repeated ASR work while
    // retaining enough surrounding speech for phrase-level corrections.
    private static final int FINAL_WINDOW_SAMPLES = SAMPLE_RATE * 4;
    private static final int PRE_ROLL_SAMPLES = SAMPLE_RATE / 2;
    // Retain the complete technical segment plus its 500 ms speech-start pre-roll.
    private static final int MAXIMUM_SEGMENT_SAMPLES =
            VoiceActivityPolicy.MAXIMUM_SEGMENT_SAMPLES + PRE_ROLL_SAMPLES;
    private static final int PARTIAL_WINDOW_SAMPLES = SAMPLE_RATE;
    private static final int PARTIAL_INTERVAL_SAMPLES = SAMPLE_RATE * 3 / 5;
    private static final int FINAL_INTERVAL_SAMPLES = SAMPLE_RATE * 3;
    private static final int MINIMUM_ENDPOINT_SAMPLES = SAMPLE_RATE * 4 / 5;
    private static final int SPEECH_START_READS = 2;
    // Confirm a natural pause after 500 ms. Keeping this above the 300 ms
    // pause-candidate window avoids splitting ordinary word gaps while
    // trimming one capture block from the user-visible endpoint delay.
    private static final int SILENCE_ENDPOINT_READS = 5;
    private static final int MAXIMUM_PENDING_WINDOWS = 3;
    private static final long MAXIMUM_ENDPOINT_BACKLOG_MS = 3_000L;
    private static final int MAXIMUM_PENDING_ONLINE_CHUNKS = 64;
    private static final long AUDIO_READ_IDLE_SLEEP_MS = 5L;
    private static final long ONLINE_BACKPRESSURE_TIMEOUT_MS = 1200L;
    private static final long ENGINE_LEASE_TIMEOUT_MS = 35_000L;
    private static final long GRACEFUL_INFERENCE_DRAIN_MS = 3_000L;
    private static final long ABORT_INFERENCE_WAIT_MS = 2_000L;
    private static final Semaphore ENGINE_LEASE = new Semaphore(1, true);
    private static final AtomicLong NEXT_SESSION_ID = new AtomicLong();

    public interface Listener {
        void onStatus(String status);

        void onPartialText(String text);

        void onStableText(String text, boolean endpoint);

        void onError(String message);

        default void onTranscriptEvent(RecognitionEvent event) {
            if (event.stable) {
                onStableText(event.text, event.endpoint);
            } else {
                onPartialText(event.text);
            }
        }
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
    private final AtomicBoolean acceptingAudio = new AtomicBoolean(false);
    private final AtomicBoolean gracefulStopRequested = new AtomicBoolean(false);
    private final AtomicBoolean captureFinished = new AtomicBoolean(false);
    private final AtomicBoolean abortStarted = new AtomicBoolean(false);
    private final AtomicBoolean errorReported = new AtomicBoolean(false);
    private final AtomicBoolean stopNotified = new AtomicBoolean(false);
    private final AtomicReference<Runnable> gracefulStopCallback = new AtomicReference<>();
    private final AtomicBoolean inferenceInFlight = new AtomicBoolean(false);
    private volatile int offlineInferenceSegmentId = -1;
    private final AtomicBoolean inferenceWorkerStarted = new AtomicBoolean(false);
    private final ExecutorService inferenceExecutor = Executors.newSingleThreadExecutor();
    private final PendingRecognitionWindows inferenceQueue =
            new PendingRecognitionWindows(MAXIMUM_PENDING_WINDOWS);
    private final ArrayBlockingQueue<OnlineAudioChunk> onlineInferenceQueue =
            new ArrayBlockingQueue<>(MAXIMUM_PENDING_ONLINE_CHUNKS);

    private final AtomicReference<AudioRecord> recorder = new AtomicReference<>();
    private volatile SpeechRecognitionEngine engine;
    private volatile VoiceActivityPolicy.Sensitivity vadSensitivity =
            VoiceActivityPolicy.Sensitivity.STANDARD;
    private boolean ownsEngineLease;
    private long sessionId;
    private long eventSequence;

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
        acceptingAudio.set(true);
        sessionId = NEXT_SESSION_ID.incrementAndGet();
        eventSequence = 0L;
        new Thread(this::captureLoop, "asr-capture").start();
    }

    public boolean isRunning() {
        return running.get();
    }

    void setVadSensitivity(VoiceActivityPolicy.Sensitivity sensitivity) {
        if (vadSensitivity != sensitivity) {
            vadSensitivity = sensitivity;
            Log.d(TAG, "vad_sensitivity=" + sensitivity.preferenceValue);
        }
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
            Log.d(TAG, "timing partial_window_ms="
                    + PARTIAL_WINDOW_SAMPLES * 1000L / SAMPLE_RATE
                    + " partial_interval_ms="
                    + PARTIAL_INTERVAL_SAMPLES * 1000L / SAMPLE_RATE
                    + " final_window_ms="
                    + FINAL_WINDOW_SAMPLES * 1000L / SAMPLE_RATE
                    + " silence_endpoint_ms="
                    + SILENCE_ENDPOINT_READS * READ_SAMPLES * 1000L / SAMPLE_RATE
                    + " vad_sensitivity=" + vadSensitivity.preferenceValue);
            SpeechRecognitionEngine openedEngine = SpeechRecognitionEngine.open(
                    engineName, format, modelDirectory, modelFile, inputLanguage, cpuMask);
            if (!running.get() || !acceptingAudio.get()) {
                openedEngine.close();
                return;
            }
            engine = openedEngine;
            boolean onlineRecognition = openedEngine instanceof StreamingSpeechRecognitionEngine;
            if (!onlineRecognition) {
                try {
                    vad = new SileroVadEngine(context);
                    Log.d(TAG, "vad=silero status=ready");
                } catch (Exception vadError) {
                    Log.w(TAG, "vad=adaptive-energy status=fallback reason="
                            + conciseError(vadError));
                }
            }
            AdaptiveEnergyVad fallbackVad = new AdaptiveEnergyVad();
            Runnable inferenceWorker = () -> {
                try {
                    if (onlineRecognition) {
                        onlineInferenceLoop();
                    } else {
                        inferenceLoop();
                    }
                } finally {
                    // The inference worker owns native cleanup. A slow sherpa decode must not
                    // race release() from the capture or service thread.
                    try {
                        closeEngineSafely();
                    } finally {
                        releaseEngineLease();
                    }
                }
            };
            inferenceWorkerStarted.set(true);
            try {
                inferenceExecutor.execute(inferenceWorker);
            } catch (RuntimeException error) {
                inferenceWorkerStarted.set(false);
                throw error;
            }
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
            if (!running.get() || !acceptingAudio.get()) {
                openedRecorder.release();
                return;
            }
            recorder.set(openedRecorder);
            if (!running.get() || !acceptingAudio.get()) {
                releaseRecorder();
                return;
            }
            openedRecorder.startRecording();
            listener.onStatus("正在监听" + sourceLabel() + "…");
            if (onlineRecognition) {
                Log.d(TAG, "online chunk_ms=" + READ_SAMPLES * 1000L / SAMPLE_RATE
                        + " queue_capacity_ms="
                        + MAXIMUM_PENDING_ONLINE_CHUNKS * READ_SAMPLES * 1000L / SAMPLE_RATE);
                captureOnlineAudio(openedRecorder);
                return;
            }
            PcmFrameReader frames = pcmFrames(openedRecorder);
            short[] readBuffer = frames.samples;
            PcmRingBuffer idlePreRoll = new PcmRingBuffer(PRE_ROLL_SAMPLES);
            OfflineAudioSegment segment = new OfflineAudioSegment();
            int pendingSpeechReads = 0;
            int silenceReads = 0;
            int nextSegmentId = 1;
            int activeSegmentId = 0;
            long segmentStartedAt = 0L;
            int nextPartialAt = PARTIAL_WINDOW_SAMPLES;
            int nextFinalAt = FINAL_WINDOW_SAMPLES;
            int maximumSilenceReads = 0;
            int pausesAt300Ms = 0;
            int pausesAt400Ms = 0;
            int pausesAt500Ms = 0;
            int pausesAt600Ms = 0;
            while (running.get()) {
                int read = frames.readFrame();
                if (read == 0 || (!acceptingAudio.get() && !gracefulStopRequested.get())) {
                    break;
                }
                if (read < READ_SAMPLES) {
                    // A graceful stop can leave a short frame. Preserve its real audio in
                    // the STOP endpoint without counting it as a full VAD/silence interval.
                    if (segment.speechActive) {
                        segment.append(readBuffer, read);
                    }
                    break;
                }
                VoiceActivityPolicy.Sensitivity sensitivity = vadSensitivity;
                boolean hasVoice;
                if (vad != null) {
                    try {
                        float probability = vad.observe(readBuffer, read);
                        hasVoice = VoiceActivityPolicy.hasVoice(
                                probability, segment.speechActive, sensitivity);
                    } catch (Exception vadError) {
                        Log.w(TAG, "vad=adaptive-energy status=runtime-fallback reason="
                                + conciseError(vadError));
                        vad.close();
                        vad = null;
                        hasVoice = fallbackVad.hasVoice(
                                readBuffer, read, segment.speechActive, sensitivity);
                    }
                } else {
                    hasVoice = fallbackVad.hasVoice(
                            readBuffer, read, segment.speechActive, sensitivity);
                }
                if (!segment.speechActive) {
                    idlePreRoll.append(readBuffer, read);
                    pendingSpeechReads = hasVoice ? pendingSpeechReads + 1 : 0;
                    if (pendingSpeechReads < SPEECH_START_READS) {
                        if (inferenceQueue.isEmpty()) {
                            listener.onStatus("正在监听" + sourceLabel() + "…");
                        }
                        continue;
                    }
                    activeSegmentId = nextSegmentId++;
                    short[] preRoll = idlePreRoll.snapshotAll();
                    segment.start(preRoll);
                    segmentStartedAt = SystemClock.elapsedRealtime()
                            - segment.sampleCount * 1000L / SAMPLE_RATE;
                    nextPartialAt = PARTIAL_WINDOW_SAMPLES;
                    nextFinalAt = FINAL_WINDOW_SAMPLES;
                    silenceReads = 0;
                    maximumSilenceReads = 0;
                    pausesAt300Ms = 0;
                    pausesAt400Ms = 0;
                    pausesAt500Ms = 0;
                    pausesAt600Ms = 0;
                    listener.onStatus("正在稳定识别连续语音…");
                    continue;
                }

                segment.append(readBuffer, read);
                int recoveredSilenceReads = hasVoice ? silenceReads : 0;
                silenceReads = hasVoice ? 0 : silenceReads + 1;
                maximumSilenceReads = Math.max(maximumSilenceReads, silenceReads);
                if (silenceReads >= 3 && silenceReads <= SILENCE_ENDPOINT_READS) {
                    if (silenceReads == 3) {
                        pausesAt300Ms++;
                    } else if (silenceReads == 4) {
                        pausesAt400Ms++;
                    } else if (silenceReads == 5) {
                        pausesAt500Ms++;
                    } else {
                        pausesAt600Ms++;
                    }
                    Log.d(TAG, "segment=" + activeSegmentId
                            + " pause_candidate_ms=" + silenceReads * READ_SAMPLES * 1000L
                            / SAMPLE_RATE
                            + " segment_audio_ms=" + segment.sampleCount * 1000L / SAMPLE_RATE);
                }
                if (recoveredSilenceReads >= 3) {
                    Log.d(TAG, "segment=" + activeSegmentId
                            + " pause_recovered_ms=" + recoveredSilenceReads * READ_SAMPLES
                            * 1000L / SAMPLE_RATE
                            + " segment_audio_ms=" + segment.sampleCount * 1000L / SAMPLE_RATE);
                }
                while (segment.sampleCount >= nextPartialAt && nextPartialAt < nextFinalAt) {
                    submitWindow(segment.snapshotLast(PARTIAL_WINDOW_SAMPLES), activeSegmentId,
                            segmentStartedAt, false, false);
                    nextPartialAt += PARTIAL_INTERVAL_SAMPLES;
                }
                while (segment.sampleCount >= nextFinalAt) {
                    submitWindow(segment.snapshotLast(FINAL_WINDOW_SAMPLES), activeSegmentId,
                            segmentStartedAt, true, false);
                    nextFinalAt += FINAL_INTERVAL_SAMPLES;
                    nextPartialAt = Math.max(nextPartialAt,
                            segment.sampleCount + PARTIAL_INTERVAL_SAMPLES);
                }
                EndpointReason endpointReason = segment.endpointReason(silenceReads);
                boolean forcedEndpoint = endpointReason == EndpointReason.MAX_DURATION;
                if (endpointReason != EndpointReason.NONE) {
                    Log.d(TAG, "segment=" + activeSegmentId
                            + " pause_summary max_silence_ms=" + maximumSilenceReads
                            * READ_SAMPLES * 1000L / SAMPLE_RATE
                            + " candidates_300=" + pausesAt300Ms
                            + " candidates_400=" + pausesAt400Ms
                            + " candidates_500=" + pausesAt500Ms
                            + " candidates_600=" + pausesAt600Ms
                            + " endpoint_reason=" + endpointReason);
                    if (segment.shouldSubmitEndpoint()) {
                        submitWindow(segment.snapshotAll(), activeSegmentId,
                                segmentStartedAt, true, true, endpointReason);
                    }
                    if (forcedEndpoint) {
                        Log.d(TAG, "segment=" + activeSegmentId
                                + " forced_endpoint_ms=" + segment.sampleCount * 1000L / SAMPLE_RATE);
                    }
                    segment.finish(endpointReason);
                    pendingSpeechReads = 0;
                    idlePreRoll.clear();
                    if (segment.speechActive) {
                        // A duration cap is a technical rollover, not a new speech start.
                        activeSegmentId = nextSegmentId++;
                        segmentStartedAt = SystemClock.elapsedRealtime();
                        nextPartialAt = PARTIAL_WINDOW_SAMPLES;
                        nextFinalAt = FINAL_WINDOW_SAMPLES;
                        maximumSilenceReads = silenceReads;
                        pausesAt300Ms = 0;
                        pausesAt400Ms = 0;
                        pausesAt500Ms = 0;
                        pausesAt600Ms = 0;
                    } else {
                        silenceReads = 0;
                    }
                }
            }
            if (shouldSubmitStopEndpoint(gracefulStopRequested.get(), running.get(),
                    segment.speechActive, segment.hasAudio(), segment.sampleCount)) {
                Log.d(TAG, "segment=" + activeSegmentId
                        + " endpoint_reason=" + EndpointReason.STOP
                        + " segment_audio_ms=" + segment.sampleCount * 1000L / SAMPLE_RATE);
                submitWindow(segment.snapshotAll(), activeSegmentId,
                        segmentStartedAt, true, true, EndpointReason.STOP);
            }
        } catch (Exception error) {
            failPipeline(error);
        } catch (LinkageError error) {
            failPipeline(error);
        } finally {
            acceptingAudio.set(false);
            releaseRecorder();
            captureFinished.set(true);
            inferenceQueue.signal();
            inferenceExecutor.shutdown();
            awaitInferenceShutdown();
            if (!inferenceWorkerStarted.get()) {
                try {
                    closeEngineSafely();
                } finally {
                    releaseEngineLease();
                }
            }
            running.set(false);
            if (vad != null) {
                vad.close();
            }
            notifyGracefulStopComplete();
        }
    }

    private void publishTranscriptEvent(RecognitionEvent event) {
        DiagnosticTrace.asrEvent(event);
        listener.onTranscriptEvent(event);
    }

    private void captureOnlineAudio(AudioRecord openedRecorder) throws Exception {
        PcmFrameReader frames = pcmFrames(openedRecorder);
        while (running.get()) {
            int read = frames.readFrame();
            if (read == 0 || (!acceptingAudio.get() && !gracefulStopRequested.get())) {
                return;
            }
            short[] samples = new short[read];
            System.arraycopy(frames.samples, 0, samples, 0, read);
            submitOnlineChunk(new OnlineAudioChunk(samples));
        }
    }

    private PcmFrameReader pcmFrames(AudioRecord openedRecorder) {
        return new PcmFrameReader(
                (samples, offset, length) -> openedRecorder.read(
                        samples, offset, length, AudioRecord.READ_NON_BLOCKING),
                acceptingAudio::get, () -> SystemClock.sleep(AUDIO_READ_IDLE_SLEEP_MS));
    }

    /** Joins non-blocking short reads into the 100ms intervals used by VAD and queue sizing. */
    static final class PcmFrameReader {
        interface Reader {
            int read(short[] samples, int offset, int length);
        }

        final short[] samples = new short[READ_SAMPLES];
        private final Reader reader;
        private final BooleanSupplier accepting;
        private final Runnable idleWait;

        PcmFrameReader(Reader reader, BooleanSupplier accepting, Runnable idleWait) {
            this.reader = reader;
            this.accepting = accepting;
            this.idleWait = idleWait;
        }

        int readFrame() {
            int filled = 0;
            while (filled < samples.length && accepting.getAsBoolean()) {
                int read = reader.read(samples, filled, samples.length - filled);
                if (read < 0) {
                    if (!accepting.getAsBoolean()) {
                        break;
                    }
                    throw new IllegalStateException("音频采集已中断（错误码 " + read + "）");
                }
                if (read == 0) {
                    idleWait.run();
                } else {
                    filled += read;
                }
            }
            return filled;
        }
    }

    private void submitOnlineChunk(OnlineAudioChunk chunk) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + ONLINE_BACKPRESSURE_TIMEOUT_MS;
        boolean reportedBackpressure = false;
        while (running.get() && (acceptingAudio.get() || gracefulStopRequested.get())) {
            if (onlineInferenceQueue.offer(chunk, 100, TimeUnit.MILLISECONDS)) {
                return;
            }
            if (!reportedBackpressure) {
                reportedBackpressure = true;
                listener.onStatus("在线识别低于实时速度，正在等待解码…");
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw new IllegalStateException("在线模型低于实时速度，音频队列已积压超过 6 秒");
            }
        }
    }

    private void submitWindow(short[] samples, int segmentId, long segmentStartedAt,
                              boolean finalCorrection, boolean endpoint) {
        submitWindow(samples, segmentId, segmentStartedAt, finalCorrection, endpoint,
                endpoint ? EndpointReason.SILENCE : EndpointReason.NONE);
    }

    private void submitWindow(short[] samples, int segmentId, long segmentStartedAt,
                              boolean finalCorrection, boolean endpoint,
                              EndpointReason endpointReason) {
        RecognitionWindow window = new RecognitionWindow(samples, segmentId, segmentStartedAt,
                finalCorrection, endpoint, endpointReason);
        if (shouldDropBusyPartial(finalCorrection, inferenceInFlight.get(), segmentId,
                offlineInferenceSegmentId)) {
            listener.onStatus("正在追赶实时音频…");
            return;
        }
        PendingRecognitionWindows.OfferResult result;
        try {
            long oldestWaitMs = inferenceQueue.oldestEndpointWaitMs(SystemClock.elapsedRealtime());
            result = inferenceQueue.offerWithWait(window,
                    endpointBacklogWaitBudgetMs(oldestWaitMs), running::get);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failPipeline(interrupted);
            return;
        }
        if (result == PendingRecognitionWindows.OfferResult.CANCELLED) {
            return;
        }
        if (result == PendingRecognitionWindows.OfferResult.OVERLOADED) {
            Log.w(TAG, "recognition queue overloaded queued=" + inferenceQueue.size()
                    + " oldest_endpoint_wait_ms="
                    + inferenceQueue.oldestEndpointWaitMs(SystemClock.elapsedRealtime())
                    + " backlog_limit_ms=" + MAXIMUM_ENDPOINT_BACKLOG_MS
                    + " -> dropping oldest backlog to catch up with live audio");
            try {
                inferenceQueue.poll(0L);
                inferenceQueue.offer(window);
            } catch (InterruptedException ignored) {
            }
            listener.onStatus("正在追赶实时音频…");
            return;
        }
        if (result == PendingRecognitionWindows.OfferResult.REPLACED
                || result == PendingRecognitionWindows.OfferResult.DROPPED_PARTIAL
                || result == PendingRecognitionWindows.OfferResult.DROPPED_CORRECTION) {
            listener.onStatus("正在追赶实时音频…");
        } else if (result == PendingRecognitionWindows.OfferResult.DEFERRED) {
            listener.onStatus("识别队列短暂积压，正在保留完整句…");
        } else {
            listener.onStatus(finalCorrection ? "正在修正字幕上下文…" : "正在识别连续语音…");
        }
    }

    private void inferenceLoop() {
        // Offline sliding-window hypotheses stay replaceable until the complete endpoint result.
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler(false);
        int activeSegmentId = -1;
        while (running.get()) {
            try {
                RecognitionWindow window = inferenceQueue.poll(200L);
                if (window == null) {
                    if (shouldCompleteGracefulDrain(inferenceQueue.isEmpty())) {
                        running.set(false);
                        return;
                    }
                    continue;
                }
                long queueWaitMs = SystemClock.elapsedRealtime() - window.submittedAt;
                if (queueWaitMs > 15_000L && !inferenceQueue.isEmpty()) {
                    Log.w(TAG, "skipping backlogged segment=" + window.segmentId
                            + " queue_wait_ms=" + queueWaitMs + " to catch up");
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
                    offlineInferenceSegmentId = window.segmentId;
                    inferenceInFlight.set(true);
                    try {
                        text = activeEngine.transcribe(window.samples, window.samples.length);
                    } finally {
                        inferenceInFlight.set(false);
                        offlineInferenceSegmentId = -1;
                    }
                    if (!running.get()) {
                        continue;
                    }
                    long inferenceFinishedAt = SystemClock.elapsedRealtime();
                    Log.d(TAG, "segment=" + window.segmentId
                            + " kind=" + (window.finalCorrection ? "final" : "partial")
                            + " endpoint=" + window.endpoint
                            + " endpoint_reason=" + window.endpointReason
                            + " audio_ms=" + window.samples.length * 1000L / SAMPLE_RATE
                            + " queue_ms=" + (inferenceStartedAt - window.submittedAt)
                            + " inference_ms=" + (inferenceFinishedAt - inferenceStartedAt)
                            + " first_result_ms=" + (inferenceFinishedAt - window.segmentStartedAt));
                    StreamingTranscriptAssembler.Update update = window.finalCorrection
                            ? assembler.accept(text, true, window.endpoint)
                            : assembler.acceptRollingWindow(text);
                    Log.d(TAG, "segment=" + window.segmentId
                            + " hypothesis_changed=" + update.changed
                            + " display_chars=" + update.displayText.length()
                            + " stable_chars=" + update.stableText.length());
                    if (running.get() && update.changed && !update.displayText.isEmpty()) {
                        publishTranscriptEvent(new RecognitionEvent(sessionId,
                                window.segmentId, ++eventSequence, update.displayText,
                                false, false, EndpointReason.NONE,
                                window.finalCorrection && !window.endpoint));
                    }
                    if (running.get() && (!update.stableText.isEmpty() || window.endpoint)) {
                        Log.d(TAG, "segment=" + window.segmentId
                                + " commit=" + (window.endpoint ? "endpoint" : "prefix")
                                + " chars=" + update.stableText.length()
                                + " commit_latency_ms="
                                + (inferenceFinishedAt - window.segmentStartedAt));
                        publishTranscriptEvent(new RecognitionEvent(sessionId,
                                window.segmentId, ++eventSequence, update.stableText,
                                true, window.endpoint, window.endpointReason));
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
            } catch (CancellationException cancelled) {
                if (running.get()) {
                    failPipeline(cancelled);
                }
                return;
            } catch (Exception error) {
                failPipeline(error);
                return;
            } catch (LinkageError error) {
                failPipeline(error);
                return;
            }
        }
    }

    private void onlineInferenceLoop() {
        StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();
        int segmentId = 1;
        long streamStartedAt = 0L;
        long streamAudioMs = 0L;
        long streamDecodeMs = 0L;
        long streamDecodeSteps = 0L;
        boolean hasSegmentText = false;
        boolean firstPartialLogged = false;
        String lastStatus = "";
        long lastStatusAt = 0L;
        while (running.get()) {
            try {
                OnlineAudioChunk chunk = onlineInferenceQueue.poll(200, TimeUnit.MILLISECONDS);
                if (chunk == null) {
                    if (shouldCompleteGracefulDrain(onlineInferenceQueue.isEmpty())) {
                        finishOnlineInput(assembler, segmentId, hasSegmentText);
                        running.set(false);
                        return;
                    }
                    continue;
                }
                SpeechRecognitionEngine activeEngine = engine;
                if (!(activeEngine instanceof StreamingSpeechRecognitionEngine)) {
                    throw new IllegalStateException("在线识别引擎状态无效");
                }
                StreamingSpeechRecognitionEngine streamingEngine =
                        (StreamingSpeechRecognitionEngine) activeEngine;
                if (streamStartedAt == 0L) {
                    streamStartedAt = chunk.capturedAt
                            - chunk.samples.length * 1000L / SAMPLE_RATE;
                }
                long inferenceStartedAt = SystemClock.elapsedRealtime();
                StreamingSpeechRecognitionEngine.Update recognitionUpdate;
                inferenceInFlight.set(true);
                try {
                    recognitionUpdate = streamingEngine.acceptAudio(
                            chunk.samples, chunk.samples.length);
                } finally {
                    inferenceInFlight.set(false);
                }
                if (!running.get()) {
                    continue;
                }
                long inferenceFinishedAt = SystemClock.elapsedRealtime();
                streamAudioMs += chunk.samples.length * 1000L / SAMPLE_RATE;
                streamDecodeMs += recognitionUpdate.decodeMs;
                streamDecodeSteps += recognitionUpdate.decodeSteps;

                if (!recognitionUpdate.text.isEmpty()) {
                    hasSegmentText = true;
                    if (!firstPartialLogged) {
                        firstPartialLogged = true;
                        Log.d(TAG, "online segment=" + segmentId
                                + " first_partial_audio_ms=" + streamAudioMs
                                + " first_partial_wall_ms="
                                + (inferenceFinishedAt - streamStartedAt));
                    }
                }
                StreamingTranscriptAssembler.Update transcriptUpdate = assembler.accept(
                        recognitionUpdate.text, recognitionUpdate.endpoint,
                        recognitionUpdate.endpoint);
                if (running.get() && transcriptUpdate.changed
                        && !transcriptUpdate.displayText.isEmpty()) {
                    boolean draftReady = !recognitionUpdate.endpoint && streamAudioMs >= 2000L;
                    publishTranscriptEvent(new RecognitionEvent(sessionId, segmentId,
                            ++eventSequence, transcriptUpdate.displayText, false, false,
                            EndpointReason.NONE, draftReady));
                }
                if (running.get() && (!transcriptUpdate.stableText.isEmpty()
                        || (recognitionUpdate.endpoint && hasSegmentText))) {
                    publishTranscriptEvent(new RecognitionEvent(sessionId, segmentId,
                            ++eventSequence, transcriptUpdate.stableText, true,
                            recognitionUpdate.endpoint, recognitionUpdate.endpointReason));
                }

                long wallMs = Math.max(1L, inferenceFinishedAt - streamStartedAt);
                long stepsPerSecond = streamDecodeMs <= 0L ? 0L
                        : streamDecodeSteps * 1000L / streamDecodeMs;
                if (recognitionUpdate.decodeSteps > 0 || recognitionUpdate.endpoint
                        || !onlineInferenceQueue.isEmpty()) {
                    Log.d(TAG, "online segment=" + segmentId
                            + " endpoint=" + recognitionUpdate.endpoint
                            + " endpoint_reason=" + recognitionUpdate.endpointReason
                            + " chars=" + recognitionUpdate.text.length()
                            + " audio_ms=" + streamAudioMs
                            + " wall_ms=" + wallMs
                            + " queue_ms=" + (inferenceStartedAt - chunk.capturedAt)
                            + " backlog_ms="
                            + onlineInferenceQueue.size() * READ_SAMPLES * 1000L / SAMPLE_RATE
                            + " decode_ms=" + recognitionUpdate.decodeMs
                            + " decode_steps=" + recognitionUpdate.decodeSteps
                            + " decode_steps_per_s=" + stepsPerSecond);
                }

                if (recognitionUpdate.endpoint) {
                    Log.d(TAG, "online segment=" + segmentId
                            + " endpoint_latency_ms=" + wallMs
                            + " realtime_factor=" + String.format(java.util.Locale.ROOT,
                            "%.3f", streamAudioMs <= 0L
                                    ? 0.0 : (double) streamDecodeMs / streamAudioMs));
                    streamingEngine.resetStream();
                    assembler.reset();
                    segmentId++;
                    streamStartedAt = 0L;
                    streamAudioMs = 0L;
                    streamDecodeMs = 0L;
                    streamDecodeSteps = 0L;
                    hasSegmentText = false;
                    firstPartialLogged = false;
                }
                if (running.get()) {
                    String status = onlineInferenceQueue.isEmpty()
                            ? "正在监听" + sourceLabel() + "…" : "正在流式识别…";
                    long now = SystemClock.elapsedRealtime();
                    if (!status.equals(lastStatus)
                            && (lastStatusAt == 0L || now - lastStatusAt >= 500L)) {
                        lastStatus = status;
                        lastStatusAt = now;
                        listener.onStatus(status);
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception error) {
                failPipeline(error);
                return;
            } catch (LinkageError error) {
                failPipeline(error);
                return;
            }
        }
    }

    private void finishOnlineInput(StreamingTranscriptAssembler assembler, int segmentId,
                                   boolean hasSegmentText) {
        SpeechRecognitionEngine activeEngine = engine;
        if (!(activeEngine instanceof StreamingSpeechRecognitionEngine)) {
            return;
        }
        try {
            StreamingSpeechRecognitionEngine.Update recognitionUpdate =
                    ((StreamingSpeechRecognitionEngine) activeEngine).finishInput();
            StreamingTranscriptAssembler.Update transcriptUpdate = assembler.accept(
                    recognitionUpdate.text, true, true);
            if (!transcriptUpdate.stableText.isEmpty() || hasSegmentText
                    || !recognitionUpdate.text.isEmpty()) {
                publishTranscriptEvent(new RecognitionEvent(sessionId, segmentId,
                        ++eventSequence, transcriptUpdate.stableText, true, true,
                        EndpointReason.STOP));
            }
        } catch (Exception | LinkageError error) {
            Log.w(TAG, "Unable to finalize online ASR during graceful stop", error);
        }
    }

    private boolean shouldCompleteGracefulDrain(boolean queueEmpty) {
        return gracefulStopRequested.get() && captureFinished.get() && queueEmpty;
    }

    static final class RecognitionWindow {
        final short[] samples;
        final int segmentId;
        final long segmentStartedAt;
        final long submittedAt;
        final boolean finalCorrection;
        final boolean endpoint;
        final EndpointReason endpointReason;

        RecognitionWindow(short[] samples, int segmentId, long segmentStartedAt,
                          boolean finalCorrection, boolean endpoint,
                          EndpointReason endpointReason) {
            this(samples, segmentId, segmentStartedAt, finalCorrection, endpoint,
                    endpointReason, SystemClock.elapsedRealtime());
        }

        RecognitionWindow(short[] samples, int segmentId, long segmentStartedAt,
                          boolean finalCorrection, boolean endpoint,
                          EndpointReason endpointReason, long submittedAt) {
            this.samples = samples;
            this.segmentId = segmentId;
            this.segmentStartedAt = segmentStartedAt;
            this.submittedAt = submittedAt;
            this.finalCorrection = finalCorrection;
            this.endpoint = endpoint;
            this.endpointReason = endpointReason == null ? EndpointReason.NONE : endpointReason;
        }
    }

    static boolean shouldDropBusyPartial(boolean finalCorrection, boolean inferenceBusy,
                                         int segmentId, int inferenceSegmentId) {
        return !finalCorrection && inferenceBusy && segmentId == inferenceSegmentId;
    }

    static boolean shouldSubmitStopEndpoint(boolean graceful, boolean pipelineRunning,
                                            boolean speechActive, boolean hasAudio,
                                            int sampleCount) {
        return graceful && pipelineRunning && speechActive && hasAudio && sampleCount > 0;
    }

    static long endpointBacklogWaitBudgetMs(long oldestWaitMs) {
        return Math.max(0L, MAXIMUM_ENDPOINT_BACKLOG_MS - Math.max(0L, oldestWaitMs));
    }

    static final class PendingRecognitionWindows {
        enum OfferResult {
            ACCEPTED, REPLACED, DROPPED_PARTIAL, DROPPED_CORRECTION,
            DEFERRED, OVERLOADED, CANCELLED
        }
        private static final int MAXIMUM_CRITICAL_OVERFLOW_WINDOWS = 4;
        private final int capacity;
        private final java.util.ArrayDeque<RecognitionWindow> queue =
                new java.util.ArrayDeque<>();
        private final Object lock = new Object();

        PendingRecognitionWindows(int capacity) {
            this.capacity = capacity;
        }

        OfferResult offer(RecognitionWindow window) {
            synchronized (lock) {
                if (window.endpoint) {
                    boolean replaced = removeSegment(window.segmentId);
                    if (queue.size() >= capacity && !removeOldestPartial()
                            && !removeOldestCorrection()) {
                        if (queue.size() >= capacity + MAXIMUM_CRITICAL_OVERFLOW_WINDOWS) {
                            return OfferResult.OVERLOADED;
                        }
                        offerEndpoint(window);
                        lock.notifyAll();
                        return OfferResult.DEFERRED;
                    }
                    offerEndpoint(window);
                    lock.notifyAll();
                    return replaced ? OfferResult.REPLACED : OfferResult.ACCEPTED;
                }
                // Offline corrections are replaceable snapshots, not committed text.
                // A later snapshot of the same segment supersedes earlier queued ones.
                if (window.finalCorrection && removeSegmentCorrections(window.segmentId)) {
                    queue.offerLast(window);
                    lock.notifyAll();
                    return OfferResult.REPLACED;
                }
                if (!window.finalCorrection) {
                    java.util.Iterator<RecognitionWindow> iterator = queue.iterator();
                    while (iterator.hasNext()) {
                        if (!iterator.next().finalCorrection) {
                            iterator.remove();
                            queue.offerLast(window);
                            lock.notifyAll();
                            return OfferResult.REPLACED;
                        }
                    }
                }
                if (queue.size() < capacity) {
                    queue.offerLast(window);
                    lock.notifyAll();
                    return OfferResult.ACCEPTED;
                }
                if (!window.finalCorrection) {
                    return OfferResult.DROPPED_PARTIAL;
                }
                java.util.Iterator<RecognitionWindow> iterator = queue.iterator();
                while (iterator.hasNext()) {
                    if (!iterator.next().finalCorrection) {
                        iterator.remove();
                        queue.offerLast(window);
                        lock.notifyAll();
                        return OfferResult.DROPPED_PARTIAL;
                    }
                }
                if (removeOldestCorrection()) {
                    queue.offerLast(window);
                    lock.notifyAll();
                    return OfferResult.REPLACED;
                }
                // Only endpoints may use the overflow budget or wait for space.
                return OfferResult.DROPPED_CORRECTION;
            }
        }

        OfferResult offerWithWait(RecognitionWindow window, long timeoutMs)
                throws InterruptedException {
            return offerWithWait(window, timeoutMs, () -> true);
        }

        OfferResult offerWithWait(RecognitionWindow window, long timeoutMs,
                                  BooleanSupplier pipelineRunning) throws InterruptedException {
            long deadline = System.nanoTime()
                    + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));
            synchronized (lock) {
                if (!pipelineRunning.getAsBoolean()) {
                    return OfferResult.CANCELLED;
                }
                OfferResult result = offer(window);
                while (result == OfferResult.OVERLOADED) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        return result;
                    }
                    TimeUnit.NANOSECONDS.timedWait(lock, remaining);
                    if (!pipelineRunning.getAsBoolean()) {
                        return OfferResult.CANCELLED;
                    }
                    result = offer(window);
                }
                return result;
            }
        }

        int size() {
            synchronized (lock) {
                return queue.size();
            }
        }

        long oldestEndpointWaitMs(long nowMs) {
            synchronized (lock) {
                for (RecognitionWindow window : queue) {
                    if (window.endpoint) {
                        return Math.max(0L, nowMs - window.submittedAt);
                    }
                }
                return 0L;
            }
        }

        private boolean removeSegment(int segmentId) {
            boolean removed = false;
            java.util.Iterator<RecognitionWindow> iterator = queue.iterator();
            while (iterator.hasNext()) {
                if (iterator.next().segmentId == segmentId) {
                    iterator.remove();
                    removed = true;
                }
            }
            return removed;
        }

        private boolean removeOldestPartial() {
            java.util.Iterator<RecognitionWindow> iterator = queue.iterator();
            while (iterator.hasNext()) {
                if (!iterator.next().finalCorrection) {
                    iterator.remove();
                    return true;
                }
            }
            return false;
        }

        private boolean removeSegmentCorrections(int segmentId) {
            return queue.removeIf(window -> window.segmentId == segmentId && !window.endpoint);
        }

        private boolean removeOldestCorrection() {
            java.util.Iterator<RecognitionWindow> iterator = queue.iterator();
            while (iterator.hasNext()) {
                RecognitionWindow window = iterator.next();
                if (window.finalCorrection && !window.endpoint) {
                    iterator.remove();
                    return true;
                }
            }
            return false;
        }

        private void offerEndpoint(RecognitionWindow window) {
            java.util.ArrayDeque<RecognitionWindow> reordered =
                    new java.util.ArrayDeque<>(capacity);
            while (!queue.isEmpty() && queue.peekFirst().endpoint) {
                reordered.offerLast(queue.pollFirst());
            }
            reordered.offerLast(window);
            reordered.addAll(queue);
            queue.clear();
            queue.addAll(reordered);
        }

        RecognitionWindow poll(long timeoutMs) throws InterruptedException {
            synchronized (lock) {
                long deadline = System.nanoTime()
                        + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));
                while (queue.isEmpty()) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        return null;
                    }
                    TimeUnit.NANOSECONDS.timedWait(lock, remaining);
                }
                RecognitionWindow result = queue.pollFirst();
                lock.notifyAll();
                return result;
            }
        }

        boolean isEmpty() {
            synchronized (lock) {
                return queue.isEmpty();
            }
        }

        void clear() {
            synchronized (lock) {
                queue.clear();
                lock.notifyAll();
            }
        }

        void signal() {
            synchronized (lock) {
                lock.notifyAll();
            }
        }
    }

    private static final class OnlineAudioChunk {
        final short[] samples;
        final long capturedAt;

        OnlineAudioChunk(short[] samples) {
            this.samples = samples;
            this.capturedAt = SystemClock.elapsedRealtime();
        }
    }

    /** Audio and VAD activity survive a technical boundary without replaying old PCM. */
    static final class OfflineAudioSegment {
        boolean speechActive;
        int sampleCount;
        private boolean continuation;
        private PcmRingBuffer audio;

        void start(short[] preRoll) {
            speechActive = true;
            sampleCount = 0;
            continuation = false;
            audio = new PcmRingBuffer(MAXIMUM_SEGMENT_SAMPLES);
            append(preRoll, preRoll.length);
        }

        void append(short[] samples, int count) {
            audio.append(samples, count);
            sampleCount += count;
        }

        EndpointReason endpointReason(int silenceReads) {
            // A real pause wins if it coincides with the duration cap.
            if (silenceReads >= SILENCE_ENDPOINT_READS) {
                return EndpointReason.SILENCE;
            }
            return VoiceActivityPolicy.shouldForceEndpoint(sampleCount)
                    ? EndpointReason.MAX_DURATION : EndpointReason.NONE;
        }

        void finish(EndpointReason reason) {
            speechActive = reason == EndpointReason.MAX_DURATION;
            continuation = speechActive;
            sampleCount = 0;
            audio = speechActive ? new PcmRingBuffer(MAXIMUM_SEGMENT_SAMPLES) : null;
        }

        boolean hasAudio() {
            return audio != null;
        }

        boolean shouldSubmitEndpoint() {
            // A short suffix of an already confirmed utterance must survive rollover.
            return sampleCount >= MINIMUM_ENDPOINT_SAMPLES || (continuation && sampleCount > 0);
        }

        short[] snapshotAll() {
            return audio.snapshotAll();
        }

        short[] snapshotLast(int count) {
            return audio.snapshotLast(count);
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

        short[] snapshotAll() {
            return snapshotLast(size);
        }

        void clear() {
            writeIndex = 0;
            size = 0;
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
        gracefulStopCallback.set(null);
        abortPipeline();
    }

    public synchronized void stopGracefully(Runnable completion) {
        if (completion != null) {
            gracefulStopCallback.set(completion);
        }
        if (!running.get()) {
            notifyGracefulStopComplete();
            return;
        }
        if (abortStarted.get()) {
            return;
        }
        gracefulStopRequested.set(true);
        acceptingAudio.set(false);
    }

    private void abortPipeline() {
        if (!abortStarted.compareAndSet(false, true)) {
            return;
        }
        acceptingAudio.set(false);
        running.set(false);
        inferenceQueue.clear();
        onlineInferenceQueue.clear();
        SpeechRecognitionEngine activeEngine = engine;
        if (activeEngine != null) {
            try {
                activeEngine.cancel();
            } catch (RuntimeException | LinkageError error) {
                Log.w(TAG, "ASR native cancel unavailable; waiting for worker completion", error);
            }
        }
    }

    private void failPipeline(Throwable error) {
        if (!gracefulStopRequested.get() && errorReported.compareAndSet(false, true)) {
            Log.e(TAG, "recognition pipeline stopped", error);
            listener.onError(conciseError(error));
        }
        abortPipeline();
    }

    private void notifyGracefulStopComplete() {
        Runnable callback = gracefulStopCallback.getAndSet(null);
        if (callback == null || !stopNotified.compareAndSet(false, true)) {
            return;
        }
        try {
            callback.run();
        } catch (RuntimeException error) {
            Log.w(TAG, "Graceful ASR stop callback failed", error);
        }
    }

    private void awaitInferenceShutdown() {
        try {
            long waitMs = gracefulStopRequested.get()
                    ? GRACEFUL_INFERENCE_DRAIN_MS : TimeUnit.SECONDS.toMillis(30L);
            if (inferenceExecutor.awaitTermination(waitMs, TimeUnit.MILLISECONDS)) {
                return;
            }
            if (gracefulStopRequested.get()) {
                Log.w(TAG, "ASR graceful drain exceeded 3s; switching to abort");
                abortPipeline();
                if (inferenceExecutor.awaitTermination(
                        ABORT_INFERENCE_WAIT_MS, TimeUnit.MILLISECONDS)) {
                    return;
                }
            }
            Log.w(TAG, "ASR inference worker did not stop; native release deferred");
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            Log.w(TAG, "Interrupted while waiting for ASR inference worker; native release deferred");
        }
    }

    private boolean acquireEngineLease() throws InterruptedException {
        boolean acquired = tryAcquireEngineLease(ENGINE_LEASE,
                () -> running.get() && acceptingAudio.get(), ENGINE_LEASE_TIMEOUT_MS);
        if (!acquired) {
            return false;
        }
        if (!running.get() || !acceptingAudio.get()) {
            ENGINE_LEASE.release();
            return false;
        }
        ownsEngineLease = true;
        return true;
    }

    static boolean tryAcquireEngineLease(Semaphore lease, BooleanSupplier keepWaiting,
                                         long timeoutMs) throws InterruptedException {
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(1L, timeoutMs));
        long deadline = System.nanoTime() + timeoutNanos;
        while (keepWaiting.getAsBoolean()) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) {
                throw new IllegalStateException(
                        "识别引擎仍被上一个会话占用，请重启字幕服务后再试");
            }
            long waitNanos = Math.min(TimeUnit.MILLISECONDS.toNanos(100L), remaining);
            if (lease.tryAcquire(waitNanos, TimeUnit.NANOSECONDS)) {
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
        try {
            activeRecorder.release();
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to release audio recorder cleanly", error);
        }
    }

    private void closeEngine() {
        SpeechRecognitionEngine activeEngine = engine;
        engine = null;
        if (activeEngine != null) {
            activeEngine.close();
        }
    }

    private void closeEngineSafely() {
        try {
            closeEngine();
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Unable to close ASR engine cleanly", error);
        }
    }

    private static String conciseError(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message.trim();
    }
}
