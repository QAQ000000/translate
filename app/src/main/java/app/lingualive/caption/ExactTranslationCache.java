package app.lingualive.caption;

import java.util.LinkedHashMap;
import java.util.Map;

/** Small session-only cache for byte-for-byte equivalent translation prompts. */
final class ExactTranslationCache {
    private final int capacity;
    private final LinkedHashMap<String, String> entries;
    private long hits;
    private long misses;

    ExactTranslationCache(int capacity) {
        this.capacity = Math.max(1, capacity);
        entries = new LinkedHashMap<String, String>(this.capacity, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > ExactTranslationCache.this.capacity;
            }
        };
    }

    synchronized String get(String prompt) {
        String result = entries.get(key(prompt));
        if (result == null) {
            misses++;
        } else {
            hits++;
        }
        return result;
    }

    synchronized void put(String prompt, String translation) {
        String normalizedPrompt = key(prompt);
        String normalizedTranslation = translation == null ? "" : translation.trim();
        if (!normalizedPrompt.isEmpty()
                && UnicodeText.hasWordContent(normalizedTranslation)) {
            entries.put(normalizedPrompt, normalizedTranslation);
        }
    }

    synchronized int size() {
        return entries.size();
    }

    synchronized long hitCount() {
        return hits;
    }

    synchronized long missCount() {
        return misses;
    }

    synchronized void clear() {
        entries.clear();
        hits = 0L;
        misses = 0L;
    }

    private static String key(String value) {
        return value == null ? "" : value.trim();
    }
}
