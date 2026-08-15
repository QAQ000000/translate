package app.lingualive.caption;

/** Stateful ASR contract for models that consume PCM incrementally. */
interface StreamingSpeechRecognitionEngine extends SpeechRecognitionEngine {
    Update acceptAudio(short[] pcm, int sampleCount) throws Exception;

    Update finishInput() throws Exception;

    void resetStream();

    final class Update {
        final String text;
        final boolean endpoint;
        final int decodeSteps;
        final long decodeMs;

        Update(String text, boolean endpoint, int decodeSteps, long decodeMs) {
            this.text = text == null ? "" : text.trim();
            this.endpoint = endpoint;
            this.decodeSteps = decodeSteps;
            this.decodeMs = decodeMs;
        }
    }
}
