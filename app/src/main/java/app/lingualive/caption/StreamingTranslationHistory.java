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
        if (previous.endsWith(current)) {
            return previous;
        }
        String combined = previous + separator(previous, current) + current;
        return fits(capacity, combined) ? combined : latestPage(current, capacity);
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

    private static String latestPage(String value, Capacity capacity) {
        if (fits(capacity, value)) {
            return value;
        }
        int low = 1;
        int high = value.length() - 1;
        String best = value.substring(value.length() - 1);
        while (low <= high) {
            int start = (low + high) >>> 1;
            if (start < value.length() && Character.isLowSurrogate(value.charAt(start))) {
                start++;
            }
            if (start >= value.length()) {
                high = ((low + high) >>> 1) - 1;
                continue;
            }
            String candidate = "…" + value.substring(start).trim();
            if (fits(capacity, candidate)) {
                best = candidate;
                high = start - 1;
            } else {
                low = start + 1;
            }
        }
        if (fits(capacity, best)) {
            return best;
        }
        String last = value.substring(value.length() - 1);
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
