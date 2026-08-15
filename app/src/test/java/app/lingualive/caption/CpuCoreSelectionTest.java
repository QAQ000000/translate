package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class CpuCoreSelectionTest {
    @Test
    public void sanitizeLimitsMaskToDetectedCores() {
        int cores = CpuCoreSelection.coreCount();
        long available = cores == Long.SIZE ? -1L : (1L << cores) - 1L;

        assertEquals(available, CpuCoreSelection.sanitize(-1L, 1L));
    }

    @Test
    public void emptyMaskFallsBackToAtLeastOneCore() {
        long fallback = 1L << Math.min(1, CpuCoreSelection.coreCount() - 1);

        assertEquals(fallback, CpuCoreSelection.sanitize(0L, fallback));
        assertEquals(1, CpuCoreSelection.threadCount(0L));
    }

    @Test
    public void selectedCoreListMatchesThreadCount() {
        int lastCore = CpuCoreSelection.coreCount() - 1;
        long mask = 1L | (1L << lastCore);
        int expectedThreads = lastCore == 0 ? 1 : 2;

        assertEquals(expectedThreads, CpuCoreSelection.threadCount(mask));
        assertTrue(CpuCoreSelection.coreList(mask).startsWith("0"));
        assertTrue(CpuCoreSelection.coreList(mask).endsWith(String.valueOf(lastCore)));
    }

    @Test
    public void parseCpuListSupportsRangesAndGaps() {
        int cores = CpuCoreSelection.coreCount();
        long expected = 1L;
        if (cores > 2) {
            expected |= 1L << 2;
        }
        if (cores > 4) {
            expected |= 1L << 4;
        }

        assertEquals(expected, CpuCoreSelection.parseCpuList("0,2,4"));
    }

    @Test
    public void effectiveMaskIntersectsSystemAllowedCores() {
        if (CpuCoreSelection.coreCount() < 5) {
            return;
        }
        long selected = 0b1111L;
        long allowed = (1L << 0) | (1L << 1) | (1L << 2) | (1L << 4);

        assertEquals(0b111L, CpuCoreSelection.effectiveMask(selected, 1L << 4, allowed));
    }

    @Test
    public void effectiveMaskUsesAllowedFallbackWhenSelectionIsUnavailable() {
        if (CpuCoreSelection.coreCount() < 5) {
            return;
        }
        long allowed = (1L << 0) | (1L << 4);

        assertEquals(1L << 4,
                CpuCoreSelection.effectiveMask(1L << 3, 1L << 4, allowed));
    }

    @Test
    public void llamaCppDefaultsToThreeFastestAvailableCores() {
        long mask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp");

        assertEquals(Math.min(3, CpuCoreSelection.coreCount()),
                CpuCoreSelection.threadCount(mask));
    }

    @Test
    public void asrDefaultsToThreePerformanceCores() {
        long mask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_ASR, "onnxruntime");

        assertEquals(Math.min(3, CpuCoreSelection.coreCount()),
                CpuCoreSelection.threadCount(mask));
    }

    @Test
    public void defaultAsrAndLlamaPoolsAreDisjointWhenEnoughCoresExist() {
        if (CpuCoreSelection.coreCount() < 6) {
            return;
        }
        long asrMask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_ASR, "onnxruntime");
        long translationMask = CpuCoreSelection.defaultMask(
                CpuCoreSelection.ROLE_TRANSLATION, "llama.cpp");

        assertEquals(0L, asrMask & translationMask);
    }
}
