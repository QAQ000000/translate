package app.lingualive.caption;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class ModelOperationCoordinatorTest {
    @Before
    public void setUp() {
        ModelOperationCoordinator.resetForTests();
    }

    @After
    public void tearDown() {
        ModelOperationCoordinator.resetForTests();
    }

    @Test
    public void keepsOperationsMutuallyExclusiveAndRejectsStaleHandle() {
        ModelOperationCoordinator.Handle first = ModelOperationCoordinator.tryBegin(
                ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                "starting first", 11, true);
        assertNotNull(first);
        assertNull(ModelOperationCoordinator.tryBegin(
                ModelOperationCoordinator.Operation.IMPORT_TRANSLATION));
        assertTrue(ModelOperationCoordinator.isBusy());

        assertTrue(ModelOperationCoordinator.complete(
                first, true, "first complete", 12));
        ModelOperationCoordinator.Handle second = ModelOperationCoordinator.tryBegin(
                ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                "starting second", 21, true);
        assertNotNull(second);

        assertFalse(ModelOperationCoordinator.publishProgress(
                first, "stale progress", 99, 75, 100));
        assertFalse(ModelOperationCoordinator.complete(
                first, false, "stale result", 99));
        ModelOperationCoordinator.Snapshot current = ModelOperationCoordinator.snapshot();
        assertEquals(ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                current.activeOperation);
        assertEquals("starting second", current.asrStatusText);
        assertEquals(21, current.asrStatusColor);
    }

    @Test
    public void snapshotTracksStatusProgressAndCompletedResult() {
        ModelOperationCoordinator.Snapshot empty = ModelOperationCoordinator.snapshot();
        assertEquals(0L, empty.revision);
        assertEquals(ModelOperationCoordinator.Operation.NONE, empty.activeOperation);
        assertEquals("", empty.asrStatusText);
        assertEquals("", empty.translationStatusText);
        assertTrue(empty.progressIndeterminate);
        assertEquals(0, empty.progressPercent);
        assertEquals(ModelOperationCoordinator.Operation.NONE, empty.completedOperation);
        assertFalse(empty.completedSuccessfully);
        assertEquals(0L, empty.completionId);

        ModelOperationCoordinator.Handle download = ModelOperationCoordinator.tryBegin(
                ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                "preparing", 10, true);
        assertNotNull(download);
        assertTrue(ModelOperationCoordinator.publishProgress(
                download, "downloading", 20, 25, 100));
        assertTrue(ModelOperationCoordinator.publishStatus(
                download, "verifying", 30));

        ModelOperationCoordinator.Snapshot active = ModelOperationCoordinator.snapshot();
        assertEquals(3L, active.revision);
        assertEquals(ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                active.activeOperation);
        assertEquals("verifying", active.asrStatusText);
        assertEquals(30, active.asrStatusColor);
        assertFalse(active.progressIndeterminate);
        assertEquals(25, active.progressPercent);

        assertTrue(ModelOperationCoordinator.complete(
                download, true, "downloaded", 40));
        ModelOperationCoordinator.Snapshot completed = ModelOperationCoordinator.snapshot();
        assertEquals(4L, completed.revision);
        assertEquals(ModelOperationCoordinator.Operation.NONE, completed.activeOperation);
        assertEquals(ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                completed.completedOperation);
        assertTrue(completed.completedSuccessfully);
        assertEquals("downloaded", completed.asrStatusText);
        assertEquals(40, completed.asrStatusColor);
        assertFalse(completed.progressIndeterminate);
        assertEquals(100, completed.progressPercent);
        assertEquals(1L, completed.completionId);

        ModelOperationCoordinator.Handle translation = ModelOperationCoordinator.tryBegin(
                ModelOperationCoordinator.Operation.PROBE_TRANSLATION,
                "loading translator", 50, true);
        assertNotNull(translation);
        ModelOperationCoordinator.Snapshot next = ModelOperationCoordinator.snapshot();
        assertEquals("downloaded", next.asrStatusText);
        assertEquals("loading translator", next.translationStatusText);
        assertEquals(ModelOperationCoordinator.Operation.DOWNLOAD_ASR,
                next.completedOperation);
        assertEquals(1L, next.completionId);

        assertTrue(ModelOperationCoordinator.publishProgress(
                translation, "unknown total", 51, 123, 0));
        ModelOperationCoordinator.Snapshot indeterminate = ModelOperationCoordinator.snapshot();
        assertTrue(indeterminate.progressIndeterminate);
        assertEquals(0, indeterminate.progressPercent);
        assertTrue(ModelOperationCoordinator.complete(
                translation, false, "translator failed", 52));
        ModelOperationCoordinator.Snapshot failed = ModelOperationCoordinator.snapshot();
        assertEquals(ModelOperationCoordinator.Operation.PROBE_TRANSLATION,
                failed.completedOperation);
        assertFalse(failed.completedSuccessfully);
        assertEquals("translator failed", failed.translationStatusText);
        assertEquals(52, failed.translationStatusColor);
        assertEquals(2L, failed.completionId);
    }

    @Test
    public void replacementListenerRestoresSnapshotAndReceivesProgressAndCompletion() {
        List<ModelOperationCoordinator.Snapshot> oldEvents = new ArrayList<>();
        ModelOperationCoordinator.Listener oldClient = oldEvents::add;
        ModelOperationCoordinator.registerListener(oldClient);

        ModelOperationCoordinator.Handle handle = ModelOperationCoordinator.tryBegin(
                ModelOperationCoordinator.Operation.IMPORT_ASR,
                "copying", 61, true);
        assertNotNull(handle);
        assertEquals(1, oldEvents.size());
        ModelOperationCoordinator.unregisterListener(oldClient);

        ModelOperationCoordinator.Snapshot restored = ModelOperationCoordinator.snapshot();
        assertEquals(ModelOperationCoordinator.Operation.IMPORT_ASR,
                restored.activeOperation);
        assertEquals("copying", restored.asrStatusText);
        assertEquals(61, restored.asrStatusColor);
        assertTrue(restored.progressIndeterminate);

        List<ModelOperationCoordinator.Snapshot> replacementEvents = new ArrayList<>();
        ModelOperationCoordinator.Listener replacementClient = replacementEvents::add;
        ModelOperationCoordinator.registerListener(replacementClient);
        assertTrue(ModelOperationCoordinator.publishProgress(
                handle, "half copied", 62, 1, 2));
        assertTrue(ModelOperationCoordinator.complete(
                handle, false, "copy failed", 63));

        assertEquals(1, oldEvents.size());
        assertEquals(2, replacementEvents.size());
        ModelOperationCoordinator.Snapshot progress = replacementEvents.get(0);
        assertEquals(50, progress.progressPercent);
        assertFalse(progress.progressIndeterminate);
        assertEquals("half copied", progress.asrStatusText);
        ModelOperationCoordinator.Snapshot result = replacementEvents.get(1);
        assertEquals(ModelOperationCoordinator.Operation.NONE, result.activeOperation);
        assertEquals(ModelOperationCoordinator.Operation.IMPORT_ASR,
                result.completedOperation);
        assertFalse(result.completedSuccessfully);
        assertEquals("copy failed", result.asrStatusText);
        assertTrue(result.revision > restored.revision);
    }

    @Test
    public void duplicateRegistrationAndUnregistrationDoNotLeakCallbacks() {
        AtomicInteger callbacks = new AtomicInteger();
        ModelOperationCoordinator.Listener listener = snapshot -> callbacks.incrementAndGet();
        ModelOperationCoordinator.registerListener(listener);
        ModelOperationCoordinator.registerListener(listener);
        ModelOperationCoordinator.Handle handle = ModelOperationCoordinator.tryBegin(
                ModelOperationCoordinator.Operation.PROBE_ASR);
        assertNotNull(handle);
        assertEquals(1, callbacks.get());

        ModelOperationCoordinator.unregisterListener(listener);
        assertTrue(ModelOperationCoordinator.finish(handle));
        assertEquals(1, callbacks.get());
    }
}
