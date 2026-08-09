package app.lingualive.caption;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Keeps model work and its UI state alive across Activity recreation. */
final class ModelOperationCoordinator {
    enum Operation {
        NONE,
        DOWNLOAD_ASR,
        DOWNLOAD_TRANSLATION,
        IMPORT_ASR,
        IMPORT_TRANSLATION,
        PROBE_ASR,
        PROBE_TRANSLATION;

        boolean isDownload() {
            return this == DOWNLOAD_ASR || this == DOWNLOAD_TRANSLATION;
        }

        boolean isImport() {
            return this == IMPORT_ASR || this == IMPORT_TRANSLATION;
        }

        boolean isTranslation() {
            return this == DOWNLOAD_TRANSLATION
                    || this == IMPORT_TRANSLATION
                    || this == PROBE_TRANSLATION;
        }
    }

    static final class Snapshot {
        final long revision;
        final Operation activeOperation;
        final String asrStatusText;
        final int asrStatusColor;
        final String translationStatusText;
        final int translationStatusColor;
        final boolean progressIndeterminate;
        final int progressPercent;
        final Operation completedOperation;
        final boolean completedSuccessfully;
        final long completionId;

        private Snapshot(long revision,
                         Operation activeOperation,
                         String asrStatusText,
                         int asrStatusColor,
                         String translationStatusText,
                         int translationStatusColor,
                         boolean progressIndeterminate,
                         int progressPercent,
                         Operation completedOperation,
                         boolean completedSuccessfully,
                         long completionId) {
            this.revision = revision;
            this.activeOperation = activeOperation;
            this.asrStatusText = clean(asrStatusText);
            this.asrStatusColor = asrStatusColor;
            this.translationStatusText = clean(translationStatusText);
            this.translationStatusColor = translationStatusColor;
            this.progressIndeterminate = progressIndeterminate;
            this.progressPercent = clampPercent(progressPercent);
            this.completedOperation = completedOperation;
            this.completedSuccessfully = completedSuccessfully;
            this.completionId = completionId;
        }

        boolean isBusy() {
            return activeOperation != Operation.NONE;
        }

        private static String clean(String value) {
            return value == null ? "" : value;
        }
    }

    static final class Handle {
        final Operation operation;
        private final long id;

        private Handle(Operation operation, long id) {
            this.operation = operation;
            this.id = id;
        }
    }

    interface Listener {
        void onModelOperationChanged(Snapshot snapshot);
    }

    private static final Object LOCK = new Object();
    private static final List<WeakReference<Listener>> LISTENERS = new ArrayList<>();
    private static Snapshot snapshot = emptySnapshot();
    private static long nextOperationId;
    private static long activeOperationId;

    private ModelOperationCoordinator() {
    }

    static Snapshot snapshot() {
        synchronized (LOCK) {
            return snapshot;
        }
    }

    static Operation current() {
        return snapshot().activeOperation;
    }

    static boolean isBusy() {
        return snapshot().isBusy();
    }

    static Handle tryBegin(Operation operation) {
        return tryBegin(operation, "", 0, true);
    }

    static Handle tryBegin(Operation operation, String statusText, int statusColor,
                           boolean progressIndeterminate) {
        requireConcrete(operation);
        Snapshot updated;
        Handle handle;
        synchronized (LOCK) {
            if (snapshot.isBusy()) {
                return null;
            }
            handle = new Handle(operation, ++nextOperationId);
            activeOperationId = handle.id;
            updated = withOperationStatus(snapshot, operation, statusText, statusColor,
                    operation, progressIndeterminate, 0,
                    snapshot.completedOperation, snapshot.completedSuccessfully,
                    snapshot.completionId);
            snapshot = updated;
        }
        notifyListeners(updated);
        return handle;
    }

    static boolean publishStatus(Handle handle, String statusText, int statusColor) {
        requireHandle(handle);
        Snapshot updated;
        synchronized (LOCK) {
            if (!isCurrentLocked(handle)) {
                return false;
            }
            updated = withOperationStatus(snapshot, handle.operation, statusText, statusColor,
                    handle.operation, snapshot.progressIndeterminate, snapshot.progressPercent,
                    snapshot.completedOperation, snapshot.completedSuccessfully,
                    snapshot.completionId);
            snapshot = updated;
        }
        notifyListeners(updated);
        return true;
    }

    static boolean publishProgress(Handle handle, String statusText, int statusColor,
                                   long completed, long total) {
        requireHandle(handle);
        boolean indeterminate = total <= 0;
        int percent = indeterminate ? 0
                : clampPercent(Math.round(completed * 100f / total));
        Snapshot updated;
        synchronized (LOCK) {
            if (!isCurrentLocked(handle)) {
                return false;
            }
            updated = withOperationStatus(snapshot, handle.operation, statusText, statusColor,
                    handle.operation, indeterminate, percent,
                    snapshot.completedOperation, snapshot.completedSuccessfully,
                    snapshot.completionId);
            snapshot = updated;
        }
        notifyListeners(updated);
        return true;
    }

    static boolean complete(Handle handle, boolean successful,
                            String statusText, int statusColor) {
        requireHandle(handle);
        Snapshot updated;
        synchronized (LOCK) {
            if (!isCurrentLocked(handle)) {
                return false;
            }
            updated = withOperationStatus(snapshot, handle.operation, statusText, statusColor,
                    Operation.NONE, false, successful ? 100 : snapshot.progressPercent,
                    handle.operation, successful, snapshot.completionId + 1L);
            snapshot = updated;
            activeOperationId = 0L;
        }
        notifyListeners(updated);
        return true;
    }

    static boolean finish(Handle handle) {
        requireHandle(handle);
        Snapshot updated;
        synchronized (LOCK) {
            if (!isCurrentLocked(handle)) {
                return false;
            }
            String text = handle.operation.isTranslation()
                    ? snapshot.translationStatusText : snapshot.asrStatusText;
            int color = handle.operation.isTranslation()
                    ? snapshot.translationStatusColor : snapshot.asrStatusColor;
            updated = withOperationStatus(snapshot, handle.operation, text, color,
                    Operation.NONE, false, 100,
                    handle.operation, true, snapshot.completionId + 1L);
            snapshot = updated;
            activeOperationId = 0L;
        }
        notifyListeners(updated);
        return true;
    }

    static void registerListener(Listener listener) {
        if (listener == null) {
            return;
        }
        synchronized (LOCK) {
            Iterator<WeakReference<Listener>> iterator = LISTENERS.iterator();
            while (iterator.hasNext()) {
                Listener existing = iterator.next().get();
                if (existing == null || existing == listener) {
                    iterator.remove();
                }
            }
            LISTENERS.add(new WeakReference<>(listener));
        }
    }

    static void unregisterListener(Listener listener) {
        synchronized (LOCK) {
            Iterator<WeakReference<Listener>> iterator = LISTENERS.iterator();
            while (iterator.hasNext()) {
                Listener existing = iterator.next().get();
                if (existing == null || existing == listener) {
                    iterator.remove();
                }
            }
        }
    }

    private static Snapshot withOperationStatus(Snapshot base,
                                                Operation statusOperation,
                                                String statusText,
                                                int statusColor,
                                                Operation activeOperation,
                                                boolean progressIndeterminate,
                                                int progressPercent,
                                                Operation completedOperation,
                                                boolean completedSuccessfully,
                                                long completionId) {
        boolean translation = statusOperation.isTranslation();
        return new Snapshot(
                base.revision + 1L,
                activeOperation,
                translation ? base.asrStatusText : statusText,
                translation ? base.asrStatusColor : statusColor,
                translation ? statusText : base.translationStatusText,
                translation ? statusColor : base.translationStatusColor,
                progressIndeterminate,
                progressPercent,
                completedOperation,
                completedSuccessfully,
                completionId);
    }

    private static void notifyListeners(Snapshot current) {
        List<Listener> liveListeners = new ArrayList<>();
        synchronized (LOCK) {
            Iterator<WeakReference<Listener>> iterator = LISTENERS.iterator();
            while (iterator.hasNext()) {
                Listener listener = iterator.next().get();
                if (listener == null) {
                    iterator.remove();
                } else {
                    liveListeners.add(listener);
                }
            }
        }
        for (Listener listener : liveListeners) {
            try {
                listener.onModelOperationChanged(current);
            } catch (RuntimeException ignored) {
                // A stale client must not prevent the operation state from advancing.
            }
        }
    }

    private static void requireConcrete(Operation operation) {
        if (operation == null || operation == Operation.NONE) {
            throw new IllegalArgumentException("A concrete model operation is required");
        }
    }

    private static void requireHandle(Handle handle) {
        if (handle == null) {
            throw new IllegalArgumentException("A model operation handle is required");
        }
    }

    private static boolean isCurrentLocked(Handle handle) {
        return snapshot.activeOperation == handle.operation
                && activeOperationId == handle.id;
    }

    private static int clampPercent(int value) {
        return Math.max(0, Math.min(100, value));
    }

    private static Snapshot emptySnapshot() {
        return new Snapshot(0L, Operation.NONE, "", 0, "", 0,
                true, 0, Operation.NONE, false, 0L);
    }

    static void resetForTests() {
        synchronized (LOCK) {
            snapshot = emptySnapshot();
            nextOperationId = 0L;
            activeOperationId = 0L;
            LISTENERS.clear();
        }
    }
}
