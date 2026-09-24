package app.lingualive.caption;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class ExactTranslationCacheTest {
    @Test
    public void tracksHitsAndMissesAcrossEntries() {
        ExactTranslationCache cache = new ExactTranslationCache(2);

        assertNull(cache.get("missing"));
        cache.put("source", "译文");
        assertEquals("译文", cache.get("source"));

        assertEquals(1L, cache.hitCount());
        assertEquals(1L, cache.missCount());
        cache.clear();
        assertEquals(0L, cache.hitCount());
        assertEquals(0L, cache.missCount());
    }

    @Test
    public void reusesOnlyTheExactTrimmedPrompt() {
        ExactTranslationCache cache = new ExactTranslationCache(2);
        cache.put("  Previous context: A\nCurrent subtitle: B  ", "  译文  ");

        assertEquals("译文",
                cache.get("Previous context: A\nCurrent subtitle: B"));
        assertNull(cache.get("Previous context: A\nCurrent subtitle: C"));
        assertNull(cache.get("Previous context: A Current subtitle: B"));
    }

    @Test
    public void evictsTheLeastRecentlyUsedPrompt() {
        ExactTranslationCache cache = new ExactTranslationCache(2);
        cache.put("one", "一");
        cache.put("two", "二");
        assertEquals("一", cache.get("one"));

        cache.put("three", "三");

        assertNull(cache.get("two"));
        assertEquals("一", cache.get("one"));
        assertEquals("三", cache.get("three"));
    }

    @Test
    public void ignoresEmptyEntriesAndClearsSessionData() {
        ExactTranslationCache cache = new ExactTranslationCache(2);
        cache.put("", "ignored");
        cache.put("prompt", "  ");
        cache.put("prompt", "...！");
        assertEquals(0, cache.size());

        cache.put("prompt", "translation");
        cache.clear();

        assertEquals(0, cache.size());
        assertNull(cache.get("prompt"));
    }
}
