package app.lingualive.caption;

/** Combines confirmed translations with a replaceable live draft on one visible page. */
final class StreamingTranslationHistory {
    interface Capacity {
        boolean fits(String value);
    }

    private StreamingTranslationHistory() {
    }

    static String appendCommitted(String page, String translation, Capacity capacity) {
        String previous = normalize(page);
        String current = normalize(translation);
        if (current.isEmpty()) {
            return previous;
        }
        if (previous.isEmpty()) {
            return latestPage(current, capacity);
        }
        // Each call represents a distinct accepted stable event, including repeated text.
        String combined = previous + separator(previous, current) + current;
        return fits(capacity, combined) ? combined : latestPage(current, capacity);
    }

    static String reflowCommitted(String page, String latestTranslation, Capacity capacity) {
        String previous = normalize(page);
        if (fits(capacity, previous)) {
            return previous;
        }
        String latest = normalize(latestTranslation);
        return latestPage(latest.isEmpty() ? previous : latest, capacity);
    }

    static String compose(String page, String draft, Capacity capacity) {
        String previous = normalize(page);
        String current = normalize(draft);
        if (previous.isEmpty()) {
            return latestPage(current, capacity);
        }
        if (current.isEmpty() || previous.endsWith(current)) {
            return previous;
        }
        String combined = previous + separator(previous, current) + current;
        return fits(capacity, combined) ? combined : latestPage(current, capacity);
    }

    static String latestPage(String value, Capacity capacity) {
        if (value.isEmpty() || fits(capacity, value)) {
            return value;
        }
        int low = 1;
        int high = value.codePointCount(0, value.length()) - 1;
        String best = "";
        while (low <= high) {
            int dropped = (low + high) >>> 1;
            int start = value.offsetByCodePoints(0, dropped);
            String candidate = "…" + value.substring(start).trim();
            if (fits(capacity, candidate)) {
                best = candidate;
                high = dropped - 1;
            } else {
                low = dropped + 1;
            }
        }
        if (!best.isEmpty()) {
            return best;
        }
        String last = value.substring(value.offsetByCodePoints(value.length(), -1));
        return fits(capacity, last) ? last : "";
    }

    private static boolean fits(Capacity capacity, String value) {
        return capacity == null || capacity.fits(value);
    }

    private static String separator(String previous, String current) {
        char left = previous.charAt(previous.length() - 1);
        char right = current.charAt(0);
        return left < 128 && right < 128 ? " " : "";
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }
}
