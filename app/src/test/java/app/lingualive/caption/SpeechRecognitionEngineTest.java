package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SpeechRecognitionEngineTest {
    @Test
    public void supportsOnlyKnownEngineAndFormatPairs() {
        assertTrue(SpeechRecognitionEngine.supports("onnxruntime", "onnx"));
        assertTrue(SpeechRecognitionEngine.supports("sherpa-onnx", "transducer"));
        assertTrue(SpeechRecognitionEngine.supports("sherpa-onnx", "online-transducer"));
        assertTrue(SpeechRecognitionEngine.supports("sherpa-onnx", "nemo-ctc"));
        assertFalse(SpeechRecognitionEngine.supports("onnxruntime", "nemo-ctc"));
        assertFalse(SpeechRecognitionEngine.supports("sherpa-onnx", "unknown"));
    }
}
