package app.lingualive.caption;

/** Keeps a mutable caption hypothesis and commits it only at a speech endpoint. */
final class StreamingTranscriptAssembler {
    private static final int REVISION_SEARCH_CHARACTERS = 96;
    private static final int REVISION_PREFIX_SEARCH_CHARACTERS = 8;
    private static final int MINIMUM_CJK_REVISION_CHARACTERS = 4;
    private static final int MINIMUM_LATIN_REVISION_CHARACTERS = 8;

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
    private boolean hasFinalCorrection;

    Update accept(String recognizedWindow, boolean endpoint) {
        return accept(recognizedWindow, false, endpoint);
    }

    Update accept(String recognizedWindow, boolean finalCorrection, boolean endpoint) {
        String current = normalize(recognizedWindow);
        boolean changed = false;
        if (!current.isEmpty() && !current.equals(lastWindowText)) {
            lastWindowText = current;
            if (finalCorrection) {
                rollingText = hasFinalCorrection
                        ? reviseFinal(rollingText, current) : current;
                hasFinalCorrection = true;
            } else {
                merge(current);
            }
            changed = true;
        }
        String stable = takeStablePrefix(endpoint);
        return new Update(rollingText, stable, changed);
    }

    void reset() {
        lastWindowText = "";
        rollingText = "";
        hasFinalCorrection = false;
    }

    private void merge(String current) {
        if (current.isEmpty()) {
            return;
        }
        if (rollingText.isEmpty()) {
            rollingText = current;
            return;
        }
        if (current.contains(rollingText)) {
            rollingText = current;
            return;
        }
        if (rollingText.contains(current)) {
            return;
        }
        int overlap = longestOverlap(rollingText, current);
        if (overlap > 0) {
            rollingText += current.substring(overlap);
        } else if (endsClause(rollingText)) {
            rollingText = current;
        } else {
            rollingText += needsSpace(rollingText, current) ? " " + current : current;
        }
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

    private String takeStablePrefix(boolean endpoint) {
        if (rollingText.isEmpty() || !endpoint) {
            return "";
        }
        String candidate = rollingText.trim();
        rollingText = "";
        return candidate;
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
