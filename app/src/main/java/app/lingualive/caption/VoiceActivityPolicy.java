package app.lingualive.caption;

/** Hysteresis and safety limits around the streaming VAD probability. */
final class VoiceActivityPolicy {
    static final float START_THRESHOLD = 0.58f;
    static final float CONTINUE_THRESHOLD = 0.42f;
    static final int MAXIMUM_SEGMENT_SAMPLES = 16000 * 12;

    private VoiceActivityPolicy() {
    }

    static boolean hasVoice(float probability, boolean speechActive) {
        return probability >= (speechActive ? CONTINUE_THRESHOLD : START_THRESHOLD);
    }

    static boolean shouldForceEndpoint(int segmentSamples) {
        return segmentSamples >= MAXIMUM_SEGMENT_SAMPLES;
    }
}
