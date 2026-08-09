package app.lingualive.caption;

/** Low-cost fallback used only when the bundled neural VAD cannot be loaded. */
final class AdaptiveEnergyVad {
    private static final double MINIMUM_THRESHOLD = 120.0;
    private double noiseFloor = 60.0;

    boolean hasVoice(short[] samples, int length, boolean speechActive) {
        double rms = rms(samples, length);
        double ratio = speechActive ? 1.55 : 2.20;
        double threshold = Math.max(MINIMUM_THRESHOLD, noiseFloor * ratio + 35.0);
        boolean voice = rms >= threshold;
        if (!voice) {
            double alpha = rms < noiseFloor ? 0.18 : 0.035;
            noiseFloor += (rms - noiseFloor) * alpha;
        }
        return voice;
    }

    private static double rms(short[] samples, int length) {
        double energy = 0.0;
        for (int index = 0; index < length; index++) {
            energy += (double) samples[index] * samples[index];
        }
        return Math.sqrt(energy / Math.max(1, length));
    }
}
