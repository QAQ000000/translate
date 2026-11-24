package app.lingualive.caption;

import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Persists per-model CPU masks and applies them to dedicated inference threads. */
final class CpuCoreSelection {
    static final String ROLE_ASR = "asr";
    static final String ROLE_TRANSLATION = "translation";

    private static final String TAG = "LinguaLive.Cpu";
    private static final String PREF_PREFIX = "cpu_mask.";
    private static final int MAX_CORES = Long.SIZE;
    private static final int CORE_COUNT = Math.max(1, Math.min(MAX_CORES,
            Runtime.getRuntime().availableProcessors()));
    private static volatile Boolean nativeAvailable;
    private static volatile int[] performanceOrder;

    private CpuCoreSelection() {
    }

    static int coreCount() {
        return CORE_COUNT;
    }

    static long load(SharedPreferences preferences, String role,
                     ModelRepository.ModelInfo model) {
        String modelId = model == null ? "" : model.id;
        String engine = model == null ? "" : model.engine;
        long fallback = defaultMask(role, engine);
        if (preferences == null || modelId.isEmpty()) {
            return fallback;
        }
        long saved = preferences.getLong(preferenceKey(role, modelId), fallback);
        if (hasOnlyEfficiencyCores(saved)) {
            return fallback;
        }
        return sanitize(saved, fallback);
    }

    static void save(SharedPreferences preferences, String role, String modelId, long mask) {
        if (preferences == null || modelId == null || modelId.trim().isEmpty()) {
            return;
        }
        long fallback = defaultMask(role, "");
        preferences.edit().putLong(preferenceKey(role, modelId), sanitize(mask, fallback)).apply();
    }

    static long defaultMask(String role, String engine) {
        int desiredThreads;
        if (ROLE_ASR.equals(role)) {
            desiredThreads = 3;
        } else if ("llama.cpp".equalsIgnoreCase(engine)) {
            desiredThreads = 3;
        } else if ("onnxruntime-marian".equalsIgnoreCase(engine)
                || "bergamot".equalsIgnoreCase(engine)) {
            desiredThreads = 2;
        } else {
            desiredThreads = 3;
        }
        int[] ordered = performanceOrder();
        long mask = 0L;
        int perfCount = performanceCoreCount();
        if (ROLE_ASR.equals(role) && ordered.length > desiredThreads) {
            // Keep the streaming recognizer away from the three fastest cores used by
            // llama.cpp whenever the device has enough performance cores for two disjoint pools.
            int translationCores = Math.min(3, ordered.length);
            int start;
            if (perfCount - translationCores >= desiredThreads) {
                start = translationCores;
            } else if (perfCount >= 4) {
                // On big.LITTLE devices with e.g. 4 performance cores (1 Prime + 3 Big),
                // use the homogeneous Big cores (indices 1..3), leaving the Prime core for UI/translation.
                start = 1;
            } else {
                start = 0;
            }
            int availableInTier = Math.min(perfCount, ordered.length);
            int count = Math.max(1, Math.min(desiredThreads,
                    availableInTier > start ? availableInTier - start : desiredThreads));
            for (int index = start; index < Math.min(start + count, ordered.length); index++) {
                mask |= 1L << ordered[index];
            }
        } else {
            int availableInTier = Math.min(perfCount, ordered.length);
            int count = Math.max(1, Math.min(desiredThreads, availableInTier));
            for (int index = 0; index < Math.min(count, ordered.length); index++) {
                mask |= 1L << ordered[index];
            }
        }
        return mask == 0L ? 1L : mask;
    }

    static long sanitize(long mask, long fallback) {
        int count = coreCount();
        long available = count == Long.SIZE ? -1L : (1L << count) - 1L;
        long sanitized = mask & available;
        if (sanitized != 0L) {
            return sanitized;
        }
        long sanitizedFallback = fallback & available;
        return sanitizedFallback == 0L ? 1L : sanitizedFallback;
    }

    static int threadCount(long mask) {
        return Math.max(1, Long.bitCount(sanitize(mask, 1L)));
    }

    static long effectiveMaskForCurrentThread(long mask, long fallback) {
        long selected = sanitize(mask, fallback);
        long allowed = readCurrentThreadAllowedMask();
        return effectiveMask(selected, fallback, allowed);
    }

    static long effectiveMask(long mask, long fallback, long allowedMask) {
        long selected = sanitize(mask, fallback);
        long allowed = sanitize(allowedMask, selected);
        long effective = selected & allowed;
        if (effective != 0L) {
            return effective;
        }
        long fallbackEffective = sanitize(fallback, 1L) & allowed;
        return fallbackEffective != 0L ? fallbackEffective : Long.lowestOneBit(allowed);
    }

    static boolean applyToCurrentThread(long mask) {
        long sanitized = sanitize(mask, 1L);
        if (!ensureNativeAvailable()) {
            return false;
        }
        boolean applied = nativeApplyToCurrentThread(sanitized);
        if (!applied) {
            Log.w(TAG, "Unable to apply CPU mask 0x" + Long.toHexString(sanitized));
        }
        return applied;
    }

    private static long readCurrentThreadAllowedMask() {
        File status = new File("/proc/self/task/" + android.os.Process.myTid() + "/status");
        try (BufferedReader reader = new BufferedReader(new FileReader(status))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("Cpus_allowed_list:")) {
                    return parseCpuList(line.substring(line.indexOf(':') + 1).trim());
                }
            }
        } catch (Exception ignored) {
        }
        return 0L;
    }

    static long parseCpuList(String value) {
        long mask = 0L;
        if (value == null || value.trim().isEmpty()) {
            return mask;
        }
        for (String part : value.trim().split(",")) {
            String[] range = part.trim().split("-", 2);
            int start = Integer.parseInt(range[0]);
            int end = range.length == 1 ? start : Integer.parseInt(range[1]);
            if (start < 0 || end < start) {
                throw new IllegalArgumentException("Invalid CPU list: " + value);
            }
            for (int core = start; core <= end && core < coreCount(); core++) {
                mask |= 1L << core;
            }
        }
        return mask;
    }

    private static boolean ensureNativeAvailable() {
        Boolean available = nativeAvailable;
        if (available != null) {
            return available;
        }
        synchronized (CpuCoreSelection.class) {
            available = nativeAvailable;
            if (available != null) {
                return available;
            }
            try {
                System.loadLibrary("lingualive_llm");
                nativeAvailable = true;
            } catch (Throwable error) {
                Log.w(TAG, "CPU affinity runtime unavailable", error);
                nativeAvailable = false;
            }
            return nativeAvailable;
        }
    }

    static String coreList(long mask) {
        long sanitized = sanitize(mask, 1L);
        StringBuilder cores = new StringBuilder();
        for (int core = 0; core < coreCount(); core++) {
            if ((sanitized & (1L << core)) == 0L) {
                continue;
            }
            if (cores.length() > 0) {
                cores.append(',');
            }
            cores.append(core);
        }
        return cores.toString();
    }

    private static String preferenceKey(String role, String modelId) {
        return PREF_PREFIX + role + "." + modelId;
    }

    static int performanceCoreCount() {
        int[] ordered = performanceOrder();
        if (ordered.length <= 1) {
            return ordered.length;
        }
        long maxFreq = maximumFrequency(ordered[0]);
        if (maxFreq <= 0L) {
            return ordered.length;
        }
        long threshold = (long) (maxFreq * 0.70);
        int count = 0;
        for (int core : ordered) {
            if (maximumFrequency(core) >= threshold) {
                count++;
            }
        }
        return Math.max(1, count);
    }

    static boolean hasOnlyEfficiencyCores(long mask) {
        int[] ordered = performanceOrder();
        long maxFreq = maximumFrequency(ordered[0]);
        if (maxFreq <= 0L) {
            return false;
        }
        long threshold = (long) (maxFreq * 0.70);
        long performanceMask = 0L;
        for (int core : ordered) {
            if (maximumFrequency(core) >= threshold) {
                performanceMask |= (1L << core);
            }
        }
        return performanceMask != 0L && (mask & performanceMask) == 0L;
    }

    private static int[] performanceOrder() {
        int[] cached = performanceOrder;
        int count = coreCount();
        if (cached != null && cached.length == count) {
            return cached;
        }
        List<Core> cores = new ArrayList<>(count);
        for (int core = 0; core < count; core++) {
            cores.add(new Core(core, maximumFrequency(core)));
        }
        cores.sort(Comparator.comparingLong((Core core) -> core.frequency)
                .reversed().thenComparingInt(core -> -core.index));
        int[] ordered = new int[count];
        for (int index = 0; index < count; index++) {
            ordered[index] = cores.get(index).index;
        }
        performanceOrder = ordered;
        return ordered;
    }

    private static long maximumFrequency(int core) {
        File frequency = new File("/sys/devices/system/cpu/cpu" + core
                + "/cpufreq/cpuinfo_max_freq");
        try (BufferedReader reader = new BufferedReader(new FileReader(frequency))) {
            String value = reader.readLine();
            return value == null ? 0L : Long.parseLong(value.trim());
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static native boolean nativeApplyToCurrentThread(long mask);

    private static final class Core {
        final int index;
        final long frequency;

        Core(int index, long frequency) {
            this.index = index;
            this.frequency = frequency;
        }
    }
}
