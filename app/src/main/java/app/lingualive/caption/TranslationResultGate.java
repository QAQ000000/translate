package app.lingualive.caption;

/** Keeps asynchronous translation results tied to the full, untruncated recognition text. */
final class TranslationResultGate {
    private TranslationResultGate() {
    }

    static boolean matches(String expectedSource, String returnedSource) {
        if (expectedSource == null || returnedSource == null) {
            return false;
        }
        return expectedSource.trim().equals(returnedSource.trim());
    }

    static boolean matches(long expectedGeneration, long currentGeneration,
                           String expectedSource, String returnedSource) {
        return isCurrentGeneration(expectedGeneration, currentGeneration)
                && matches(expectedSource, returnedSource);
    }

    static boolean isCurrentGeneration(long expectedGeneration, long currentGeneration) {
        return expectedGeneration == currentGeneration;
    }

    static boolean acceptsPartial(long requestId, long activeRequestId,
                                  long supersededDraftRequestId) {
        return requestId > 0L && requestId == activeRequestId
                && requestId != supersededDraftRequestId;
    }
}
