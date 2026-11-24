package app.lingualive.caption;

/** Hysteresis and safety limits around the streaming VAD probability. */
final class VoiceActivityPolicy {
    static final String PREF_SENSITIVITY = "vad_sensitivity";
    static final float START_THRESHOLD = 0.58f;
    static final float CONTINUE_THRESHOLD = 0.42f;
    static final int MAXIMUM_SEGMENT_SAMPLES = 16000 * 8;

    enum Sensitivity {
        LOW("low", 0.70f, 0.54f, 160.0, 2.80, 1.95),
        STANDARD("standard", START_THRESHOLD, CONTINUE_THRESHOLD, 120.0, 2.20, 1.55),
        HIGH("high", 0.46f, 0.32f, 90.0, 1.75, 1.25);

        final String preferenceValue;
        final float startThreshold;
        final float continueThreshold;
        final double minimumEnergy;
        final double startEnergyRatio;
        final double continueEnergyRatio;

        Sensitivity(String preferenceValue, float startThreshold, float continueThreshold,
                    double minimumEnergy, double startEnergyRatio, double continueEnergyRatio) {
            this.preferenceValue = preferenceValue;
            this.startThreshold = startThreshold;
            this.continueThreshold = continueThreshold;
            this.minimumEnergy = minimumEnergy;
            this.startEnergyRatio = startEnergyRatio;
            this.continueEnergyRatio = continueEnergyRatio;
        }
    }

    private VoiceActivityPolicy() {
    }

    static boolean hasVoice(float probability, boolean speechActive) {
        return hasVoice(probability, speechActive, Sensitivity.STANDARD);
    }

    static boolean hasVoice(float probability, boolean speechActive, Sensitivity sensitivity) {
        return probability >= (speechActive
                ? sensitivity.continueThreshold : sensitivity.startThreshold);
    }

    static Sensitivity sensitivity(String value) {
        for (Sensitivity sensitivity : Sensitivity.values()) {
            if (sensitivity.preferenceValue.equals(value)) {
                return sensitivity;
            }
        }
        return Sensitivity.STANDARD;
    }

    static boolean shouldForceEndpoint(int segmentSamples) {
        return segmentSamples >= MAXIMUM_SEGMENT_SAMPLES;
    }
}
