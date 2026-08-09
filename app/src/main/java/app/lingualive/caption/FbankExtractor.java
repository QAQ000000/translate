package app.lingualive.caption;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;

/**
 * Minimal Kaldi-compatible fbank frontend for the bundled SenseVoice ONNX export.
 * The model config fixes this frontend to 16 kHz / 80 mel bins / LFR(7, 6).
 */
public final class FbankExtractor {
    public static final int SAMPLE_RATE = 16000;
    public static final int MEL_BINS = 80;
    public static final int FRAME_SAMPLES = 400;
    public static final int FRAME_SHIFT = 160;
    public static final int FFT_SIZE = 512;
    public static final int LFR_M = 7;
    public static final int LFR_N = 6;
    public static final int FEATURE_DIMENSION = MEL_BINS * LFR_M;

    private static final double PREEMPHASIS = 0.97;
    private static final double MEL_LOW_FREQUENCY = 20.0;
    private static final double MEL_HIGH_FREQUENCY = SAMPLE_RATE / 2.0;
    // Kaldi's mel-bank loop excludes the Nyquist bin (index 256 for a 512-point FFT).
    private static final int SPECTRUM_BINS = FFT_SIZE / 2;

    private final float[] cmvnAdd;
    private final float[] cmvnScale;
    private final double[] window;
    private final float[][] melFilters;

    public FbankExtractor(File cmvnFile) throws Exception {
        float[][] cmvn = loadCmvn(cmvnFile);
        cmvnAdd = cmvn[0];
        cmvnScale = cmvn[1];
        window = buildHammingWindow();
        melFilters = buildMelFilters();
    }

    public Features extract(short[] pcm, int sampleCount) {
        int usableSamples = Math.min(pcm.length, Math.max(0, sampleCount));
        if (usableSamples < FRAME_SAMPLES) {
            return new Features(new float[0], 0);
        }
        int fbankFrames = 1 + (usableSamples - FRAME_SAMPLES) / FRAME_SHIFT;
        float[][] fbank = new float[fbankFrames][MEL_BINS];
        double[] real = new double[FFT_SIZE];
        double[] imaginary = new double[FFT_SIZE];
        double[] frame = new double[FRAME_SAMPLES];
        for (int frameIndex = 0; frameIndex < fbankFrames; frameIndex++) {
            int offset = frameIndex * FRAME_SHIFT;
            prepareFrame(pcm, offset, frame, real, imaginary);
            fft(real, imaginary);
            for (int melIndex = 0; melIndex < MEL_BINS; melIndex++) {
                double energy = 0.0;
                float[] filter = melFilters[melIndex];
                for (int spectrumIndex = 0; spectrumIndex < SPECTRUM_BINS; spectrumIndex++) {
                    float weight = filter[spectrumIndex];
                    if (weight != 0.0f) {
                        double power = real[spectrumIndex] * real[spectrumIndex]
                                + imaginary[spectrumIndex] * imaginary[spectrumIndex];
                        energy += weight * power;
                    }
                }
                fbank[frameIndex][melIndex] = (float) Math.log(Math.max(energy, 1.1920929e-7));
            }
        }
        return applyLfrAndCmvn(fbank);
    }

    private void prepareFrame(short[] pcm, int offset, double[] frame, double[] real, double[] imaginary) {
        double mean = 0.0;
        for (int index = 0; index < FRAME_SAMPLES; index++) {
            double sample = pcm[offset + index];
            frame[index] = sample;
            mean += sample;
        }
        mean /= FRAME_SAMPLES;
        for (int index = 0; index < FRAME_SAMPLES; index++) {
            frame[index] -= mean;
        }
        for (int index = FRAME_SAMPLES - 1; index > 0; index--) {
            real[index] = (frame[index] - PREEMPHASIS * frame[index - 1]) * window[index];
        }
        real[0] = frame[0] * (1.0 - PREEMPHASIS) * window[0];
        for (int index = FRAME_SAMPLES; index < FFT_SIZE; index++) {
            real[index] = 0.0;
        }
        for (int index = 0; index < FFT_SIZE; index++) {
            imaginary[index] = 0.0;
        }
    }

    private Features applyLfrAndCmvn(float[][] fbank) {
        int outputFrames = (fbank.length + LFR_N - 1) / LFR_N;
        float[] output = new float[outputFrames * FEATURE_DIMENSION];
        for (int outputFrame = 0; outputFrame < outputFrames; outputFrame++) {
            int featureOffset = outputFrame * FEATURE_DIMENSION;
            int firstFrame = outputFrame * LFR_N - (LFR_M - 1) / 2;
            for (int context = 0; context < LFR_M; context++) {
                int sourceFrame = clamp(firstFrame + context, 0, fbank.length - 1);
                System.arraycopy(fbank[sourceFrame], 0, output,
                        featureOffset + context * MEL_BINS, MEL_BINS);
            }
        }
        for (int index = 0; index < output.length; index++) {
            output[index] = (output[index] + cmvnAdd[index % FEATURE_DIMENSION])
                    * cmvnScale[index % FEATURE_DIMENSION];
        }
        return new Features(output, outputFrames);
    }

    private static float[][] loadCmvn(File cmvnFile) throws Exception {
        if (cmvnFile == null || !cmvnFile.isFile()) {
            throw new IllegalStateException("缺少 am.mvn");
        }
        String text;
        try (FileInputStream input = new FileInputStream(cmvnFile);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            text = output.toString("UTF-8");
        }
        float[] add = parseCmvnVector(text, "<AddShift>");
        float[] scale = parseCmvnVector(text, "<Rescale>");
        if (add.length != FEATURE_DIMENSION || scale.length != FEATURE_DIMENSION) {
            throw new IllegalStateException("am.mvn 维度不匹配：需要 " + FEATURE_DIMENSION);
        }
        return new float[][]{add, scale};
    }

    private static float[] parseCmvnVector(String text, String marker) {
        int markerIndex = text.indexOf(marker);
        if (markerIndex < 0) {
            throw new IllegalStateException("am.mvn 缺少 " + marker);
        }
        int start = text.indexOf('[', markerIndex);
        int end = text.indexOf(']', start + 1);
        if (start < 0 || end < 0) {
            throw new IllegalStateException("am.mvn 格式无效");
        }
        String[] parts = text.substring(start + 1, end).trim().split("\\s+");
        float[] values = new float[parts.length];
        for (int index = 0; index < parts.length; index++) {
            values[index] = Float.parseFloat(parts[index]);
        }
        return values;
    }

    private static double[] buildHammingWindow() {
        double[] result = new double[FRAME_SAMPLES];
        for (int index = 0; index < FRAME_SAMPLES; index++) {
            result[index] = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * index / (FRAME_SAMPLES - 1));
        }
        return result;
    }

    private static float[][] buildMelFilters() {
        float[][] filters = new float[MEL_BINS][SPECTRUM_BINS];
        double lowMel = hertzToMel(MEL_LOW_FREQUENCY);
        double highMel = hertzToMel(MEL_HIGH_FREQUENCY);
        double interval = (highMel - lowMel) / (MEL_BINS + 1);
        double binWidth = (double) SAMPLE_RATE / FFT_SIZE;
        for (int filterIndex = 0; filterIndex < MEL_BINS; filterIndex++) {
            double left = lowMel + filterIndex * interval;
            double center = lowMel + (filterIndex + 1) * interval;
            double right = lowMel + (filterIndex + 2) * interval;
            for (int spectrumIndex = 0; spectrumIndex < SPECTRUM_BINS; spectrumIndex++) {
                double mel = hertzToMel(spectrumIndex * binWidth);
                double weight;
                if (mel <= left || mel >= right) {
                    weight = 0.0;
                } else if (mel <= center) {
                    weight = (mel - left) / (center - left);
                } else {
                    weight = (right - mel) / (right - center);
                }
                filters[filterIndex][spectrumIndex] = (float) weight;
            }
        }
        return filters;
    }

    private static double hertzToMel(double frequency) {
        return 1127.0 * Math.log(1.0 + frequency / 700.0);
    }

    private static void fft(double[] real, double[] imaginary) {
        int length = real.length;
        for (int index = 1, reversed = 0; index < length; index++) {
            int bit = length >> 1;
            while ((reversed & bit) != 0) {
                reversed ^= bit;
                bit >>= 1;
            }
            reversed ^= bit;
            if (index < reversed) {
                double realValue = real[index];
                real[index] = real[reversed];
                real[reversed] = realValue;
                double imaginaryValue = imaginary[index];
                imaginary[index] = imaginary[reversed];
                imaginary[reversed] = imaginaryValue;
            }
        }
        for (int blockLength = 2; blockLength <= length; blockLength <<= 1) {
            double angle = -2.0 * Math.PI / blockLength;
            double stepReal = Math.cos(angle);
            double stepImaginary = Math.sin(angle);
            int half = blockLength >> 1;
            for (int start = 0; start < length; start += blockLength) {
                double factorReal = 1.0;
                double factorImaginary = 0.0;
                for (int index = 0; index < half; index++) {
                    int even = start + index;
                    int odd = even + half;
                    double transformedReal = real[odd] * factorReal - imaginary[odd] * factorImaginary;
                    double transformedImaginary = real[odd] * factorImaginary + imaginary[odd] * factorReal;
                    real[odd] = real[even] - transformedReal;
                    imaginary[odd] = imaginary[even] - transformedImaginary;
                    real[even] += transformedReal;
                    imaginary[even] += transformedImaginary;
                    double nextReal = factorReal * stepReal - factorImaginary * stepImaginary;
                    factorImaginary = factorReal * stepImaginary + factorImaginary * stepReal;
                    factorReal = nextReal;
                }
            }
        }
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    public static final class Features {
        public final float[] values;
        public final int frameCount;

        private Features(float[] values, int frameCount) {
            this.values = values;
            this.frameCount = frameCount;
        }
    }
}
