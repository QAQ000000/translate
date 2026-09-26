package app.lingualive.caption;

/** Keeps a mutable caption hypothesis and commits it only at a speech endpoint. */
final class StreamingTranscriptAssembler {
    private static final int REVISION_SEARCH_CHARACTERS = 96;
    private static final int REVISION_PREFIX_SEARCH_CHARACTERS = 8;
    private static final int MINIMUM_CJK_REVISION_CHARACTERS = 4;
    private static final int MINIMUM_LATIN_REVISION_CHARACTERS = 8;
    private static final int CJK_MUTABLE_TAIL_CHARACTERS = 4;
    private static final int LATIN_MUTABLE_TAIL_CHARACTERS = 12;
    private static final int MINIMUM_STABLE_ADVANCE_CHARACTERS = 4;

    private final boolean promoteBeforeEndpoint;

    static final class Update {
        final String displayText;
        final String stableText;
        final boolean changed;

        Update(String displayText, String stableText, boolean changed) {
            this.displayText = displayText;
            this.stableText = stableText;
            this.changed = changed;
        }
    }

    private String lastWindowText = "";
    private String rollingText = "";
    private String previousHypothesis = "";
    private String stablePrefix = "";
    private String offlineCorrectionText = "";
    private boolean hasFinalCorrection;

    StreamingTranscriptAssembler() {
        this(true);
    }

    StreamingTranscriptAssembler(boolean promoteBeforeEndpoint) {
        this.promoteBeforeEndpoint = promoteBeforeEndpoint;
    }

    Update accept(String recognizedWindow, boolean endpoint) {
        return accept(recognizedWindow, false, endpoint);
    }

    Update accept(String recognizedWindow, boolean finalCorrection, boolean endpoint) {
        String current = normalize(recognizedWindow);
        boolean changed = false;
        boolean alignedObservation = false;
        String previousDisplay = rollingText;
        if (!current.isEmpty() && (!current.equals(lastWindowText)
                || (finalCorrection && !promoteBeforeEndpoint))) {
            lastWindowText = current;
            if (finalCorrection) {
                if (!promoteBeforeEndpoint) {
                    rollingText = endpoint ? current
                            : (hasFinalCorrection
                            ? reviseFinal(offlineCorrectionText, current) : current);
                    offlineCorrectionText = rollingText;
                } else {
                    rollingText = hasFinalCorrection
                            ? reviseFinal(rollingText, current) : current;
                }
                hasFinalCorrection = true;
            } else {
                alignedObservation = merge(current);
            }
            rollingText = preserveStablePrefix(rollingText);
            changed = promoteBeforeEndpoint || !rollingText.equals(previousDisplay);
        } else if (!current.isEmpty()) {
            alignedObservation = true;
        }
        String display = rollingText;
        String stable = endpoint ? commitRemainingText()
                : (promoteBeforeEndpoint ? promoteStablePrefix(alignedObservation) : "");
        if (!display.isEmpty()) {
            previousHypothesis = display;
        }
        if (endpoint) {
            clearSegmentState();
        }
        return new Update(display, stable, changed);
    }

    /**
     * Applies a rolling window from an offline recognizer as a replaceable hypothesis.
     * Independent windows do not share a reliable token boundary, so appending them can
     * duplicate or corrupt the visible transcript before the next correction arrives.
     */
    Update acceptRollingWindow(String recognizedWindow) {
        String current = normalize(recognizedWindow);
        if (current.isEmpty() || current.equals(lastWindowText)) {
            return new Update(rollingText, "", false);
        }
        lastWindowText = current;
        String display = hasFinalCorrection
                ? extendOfflineCorrection(offlineCorrectionText, current) : current;
        if (display.equals(rollingText)) {
            return new Update(rollingText, "", false);
        }
        rollingText = display;
        previousHypothesis = display;
        return new Update(display, "", true);
    }

    void reset() {
        clearSegmentState();
    }

    private void clearSegmentState() {
        lastWindowText = "";
        rollingText = "";
        previousHypothesis = "";
        stablePrefix = "";
        offlineCorrectionText = "";
        hasFinalCorrection = false;
    }

    private String extendOfflineCorrection(String correction, String current) {
        if (correction.contains(current)) {
            return rollingText;
        }
        int overlap = longestOverlap(correction, current);
        if (overlap == 0) {
            return rollingText;
        }
        String shared = current.substring(0, overlap);
        if (countCjk(shared) < MINIMUM_CJK_REVISION_CHARACTERS
                && (overlap < MINIMUM_LATIN_REVISION_CHARACTERS
                || !isTextBoundary(current, overlap))) {
            return rollingText;
        }
        return correction + current.substring(overlap);
    }

    private boolean merge(String current) {
        if (current.isEmpty()) {
            return false;
        }
        if (rollingText.isEmpty()) {
            rollingText = current;
            return false;
        }
        if (current.contains(rollingText)) {
            rollingText = current;
            return true;
        }
        if (rollingText.contains(current)) {
            return true;
        }
        int overlap = longestOverlap(rollingText, current);
        if (overlap > 0) {
            rollingText += current.substring(overlap);
            return true;
        } else if (endsClause(rollingText)) {
            rollingText = current;
        } else {
            rollingText += needsSpace(rollingText, current) ? " " + current : current;
        }
        return false;
    }

    private static String reviseFinal(String previous, String current) {
        if (previous.isEmpty()) {
            return current;
        }
        RevisionAlignment alignment = findRevisionAlignment(previous, current);
        if (alignment == null) {
            int overlap = longestOverlap(previous, current);
            return overlap > 0 ? previous + current.substring(overlap)
                    : previous + (needsSpace(previous, current) ? " " : "") + current;
        }
        int replacementStart = Math.max(0,
                alignment.previousStart - alignment.currentStart);
        return previous.substring(0, replacementStart) + current;
    }

    private static RevisionAlignment findRevisionAlignment(String previous, String current) {
        int previousSearchStart = Math.max(0, previous.length() - REVISION_SEARCH_CHARACTERS);
        int maximumCurrentStart = Math.min(REVISION_PREFIX_SEARCH_CHARACTERS,
                Math.max(0, current.length() - MINIMUM_CJK_REVISION_CHARACTERS));
        RevisionAlignment best = null;
        for (int currentStart = 0; currentStart <= maximumCurrentStart; currentStart++) {
            for (int previousStart = previousSearchStart;
                 previousStart < previous.length(); previousStart++) {
                int length = commonPrefixLength(previous.substring(previousStart),
                        current.substring(currentStart));
                if (!isRevisionOverlap(current, currentStart, length)) {
                    continue;
                }
                if (best == null || length > best.length
                        || (length == best.length && currentStart < best.currentStart)
                        || (length == best.length && currentStart == best.currentStart
                        && previousStart > best.previousStart)) {
                    best = new RevisionAlignment(previousStart, currentStart, length);
                }
            }
        }
        return best;
    }

    private static boolean isRevisionOverlap(String current, int start, int length) {
        if (length <= 0) {
            return false;
        }
        String match = current.substring(start, start + length);
        return countCjk(match) >= MINIMUM_CJK_REVISION_CHARACTERS
                || (length >= MINIMUM_LATIN_REVISION_CHARACTERS
                && isTextBoundary(current, start)
                && isTextBoundary(current, start + length));
    }

    private String promoteStablePrefix(boolean alignedObservation) {
        if (!alignedObservation || rollingText.isEmpty() || previousHypothesis.isEmpty()) {
            return "";
        }
        int commonEnd = commonPrefixLength(previousHypothesis, rollingText);
        int stableEnd = safeStableEnd(rollingText, commonEnd, stablePrefix.length());
        if (stableEnd <= stablePrefix.length()) {
            return "";
        }
        String promoted = rollingText.substring(0, stableEnd).trim();
        if (promoted.length() <= stablePrefix.length()) {
            return "";
        }
        String delta = promoted.substring(stablePrefix.length()).trim();
        stablePrefix = promoted;
        return delta;
    }

    private String commitRemainingText() {
        if (rollingText.isEmpty()) {
            return "";
        }
        rollingText = preserveStablePrefix(rollingText);
        int start = Math.min(stablePrefix.length(), rollingText.length());
        String remaining = rollingText.substring(start).trim();
        stablePrefix = rollingText.trim();
        return remaining;
    }

    private String preserveStablePrefix(String hypothesis) {
        if (stablePrefix.isEmpty() || hypothesis.startsWith(stablePrefix)) {
            return hypothesis;
        }
        if (stablePrefix.startsWith(hypothesis)) {
            return stablePrefix;
        }
        int overlap = longestOverlap(stablePrefix, hypothesis);
        if (overlap > 0) {
            return stablePrefix + hypothesis.substring(overlap);
        }
        return stablePrefix + (needsSpace(stablePrefix, hypothesis) ? " " : "") + hypothesis;
    }

    private static int safeStableEnd(String text, int commonEnd, int committedEnd) {
        if (commonEnd <= committedEnd) {
            return committedEnd;
        }
        int punctuationEnd = committedEnd;
        for (int index = committedEnd; index < commonEnd; index++) {
            if (isClauseBoundary(text.charAt(index))) {
                punctuationEnd = index + 1;
            }
        }
        if (punctuationEnd > committedEnd) {
            return punctuationEnd;
        }
        boolean cjk = countCjk(text.substring(committedEnd, commonEnd)) > 0;
        int candidate = commonEnd - (cjk
                ? CJK_MUTABLE_TAIL_CHARACTERS : LATIN_MUTABLE_TAIL_CHARACTERS);
        if (!cjk) {
            while (candidate > committedEnd && candidate < text.length()
                    && !isTextBoundary(text, candidate)) {
                candidate--;
            }
        }
        while (candidate > committedEnd
                && Character.isWhitespace(text.charAt(candidate - 1))) {
            candidate--;
        }
        if (candidate < text.length() && candidate > 0
                && Character.isLowSurrogate(text.charAt(candidate))) {
            candidate--;
        }
        return candidate - committedEnd >= MINIMUM_STABLE_ADVANCE_CHARACTERS
                ? candidate : committedEnd;
    }

    private static int commonPrefixLength(String first, String second) {
        int length = Math.min(first.length(), second.length());
        int index = 0;
        while (index < length && first.charAt(index) == second.charAt(index)) {
            index++;
        }
        return index;
    }

    private static boolean isTextBoundary(String value, int index) {
        return index <= 0 || index >= value.length()
                || !Character.isLetterOrDigit(value.charAt(index - 1))
                || !Character.isLetterOrDigit(value.charAt(index));
    }

    private static int longestOverlap(String previous, String current) {
        int maximum = Math.min(Math.min(previous.length(), current.length()), 80);
        for (int length = maximum; length >= 2; length--) {
            if (previous.regionMatches(previous.length() - length, current, 0, length)) {
                return length;
            }
        }
        return 0;
    }

    private static boolean endsClause(String value) {
        return !value.isEmpty() && isClauseBoundary(value.charAt(value.length() - 1));
    }

    private static boolean isClauseBoundary(char value) {
        return value == '。' || value == '！' || value == '？'
                || value == '.' || value == '!' || value == '?';
    }

    private static boolean needsSpace(String previous, String current) {
        char left = previous.charAt(previous.length() - 1);
        char right = current.charAt(0);
        return left < 128 && right < 128
                && Character.isLetterOrDigit(left) && Character.isLetterOrDigit(right);
    }

    private static int countCjk(String value) {
        int count = 0;
        for (int index = 0; index < value.length(); index++) {
            if (isCjk(value.charAt(index))) {
                count++;
            }
        }
        return count;
    }

    private static boolean isCjk(char value) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(value);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.HANGUL_SYLLABLES;
    }

    private static final class RevisionAlignment {
        final int previousStart;
        final int currentStart;
        final int length;

        RevisionAlignment(int previousStart, int currentStart, int length) {
            this.previousStart = previousStart;
            this.currentStart = currentStart;
            this.length = length;
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }
}
