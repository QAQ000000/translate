package app.lingualive.caption;

import java.io.File;

/** Common contract for local ASR engines selected through a model manifest. */
public interface SpeechRecognitionEngine extends AutoCloseable {
    String transcribe(short[] pcm, int sampleCount) throws Exception;

    void cancel();

    Probe probe() throws Exception;

    @Override
    void close();

    static boolean supports(String engine, String format) {
        return ("onnxruntime".equalsIgnoreCase(engine) && "onnx".equalsIgnoreCase(format))
                || ("sherpa-onnx".equalsIgnoreCase(engine)
                && ("transducer".equalsIgnoreCase(format)
                || "online-transducer".equalsIgnoreCase(format)
                || "nemo-ctc".equalsIgnoreCase(format)));
    }

    static SpeechRecognitionEngine open(String engine, String format, File modelDirectory,
                                        File modelFile, String inputLanguage,
                                        long cpuMask) throws Exception {
        if ("onnxruntime".equalsIgnoreCase(engine) && "onnx".equalsIgnoreCase(format)) {
            return new SenseVoiceEngine(modelDirectory, modelFile, inputLanguage, cpuMask);
        }
        if ("sherpa-onnx".equalsIgnoreCase(engine)
                && "transducer".equalsIgnoreCase(format)) {
            return new ReazonSpeechEngine(modelDirectory, modelFile, cpuMask);
        }
        if ("sherpa-onnx".equalsIgnoreCase(engine)
                && "online-transducer".equalsIgnoreCase(format)) {
            return new OnlineZipformerEngine(modelDirectory, modelFile, cpuMask);
        }
        if ("sherpa-onnx".equalsIgnoreCase(engine)
                && "nemo-ctc".equalsIgnoreCase(format)) {
            return new NemoCtcSpeechEngine(modelDirectory, modelFile, cpuMask);
        }
        throw new IllegalArgumentException("不支持的识别模型引擎：" + engine + "/" + format);
    }

    final class Probe {
        public final String modelName;
        public final String runtimeLabel;
        public final String details;

        public Probe(String modelName, String runtimeLabel, String details) {
            this.modelName = modelName;
            this.runtimeLabel = runtimeLabel;
            this.details = details;
        }
    }
}
