package app.lingualive.caption;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class ModelManagementControllerTest {
    @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private ModelManager manager;
    private ModelManagementController controller;

    @Before public void setUp() throws Exception {
        ModelOperationCoordinator.resetForTests();
        manager = new ModelManager(temporaryFolder.newFolder(), () -> null);
        controller = controller(manager, (name, task) -> tasks.add(task));
    }

    @After public void resetCoordinator() {
        ModelOperationCoordinator.resetForTests();
    }

    @Test public void replacementControllerReceivesCompletionOfExistingJobAndIgnoresStaleEvents()
            throws Exception {
        assertNull(controller.download(ModelManagerTest.entry("1", "weights", ""), "auto"));
        ModelOperationCoordinator.Snapshot active = ModelOperationCoordinator.snapshot();
        ModelManagementController replacement = controller(manager, (name, task) -> tasks.add(task));
        replacement.inventoryRefreshed(active);
        assertFalse(replacement.consume(active).refreshModels);
        assertEquals(ModelManagementController.BUSY_MESSAGE,
                replacement.importDirectory(null, false));
        assertEquals(1, tasks.size());

        tasks.remove().run();
        ModelOperationCoordinator.Snapshot completed = ModelOperationCoordinator.snapshot();

        assertTrue(completed.completedSuccessfully);
        assertEquals(3, completed.translationStatusColor);
        assertEquals(100, completed.progressPercent);
        assertTrue(replacement.consume(completed).refreshModels);
        assertNull(replacement.consume(completed));
        assertNull(replacement.consume(active));
        assertEquals(1, manager.discover().translation.size());
    }

    @Test public void failureSettlesOperationAndAllowsRetryWithoutPublishingAnIncompleteModel()
            throws Exception {
        assertNull(controller.importDirectory(new ModelManager.ImportSource() {
            @Override public String displayName() {
                return "broken";
            }

            @Override public void copyTo(File staging) throws Exception {
                throw new IOException("copy failed");
            }
        }, true));

        tasks.remove().run();

        ModelOperationCoordinator.Snapshot failed = ModelOperationCoordinator.snapshot();
        assertFalse(failed.isBusy());
        assertFalse(failed.completedSuccessfully);
        assertEquals("导入目录失败：copy failed", failed.translationStatusText);
        assertEquals(4, failed.translationStatusColor);
        assertTrue(controller.consume(failed).refreshModels);
        assertEquals(0, manager.translationDirectory().list().length);
        assertNull(controller.download(ModelManagerTest.entry("1", "weights", ""), "auto"));
        tasks.remove().run();
        assertTrue(ModelOperationCoordinator.snapshot().completedSuccessfully);
    }

    @Test public void taskLaunchFailureReleasesCoordinator() throws Exception {
        ModelManagementController rejected = controller(manager, (name, task) -> {
            throw new RejectedExecutionException("worker unavailable");
        });

        String error = rejected.download(ModelManagerTest.entry("1", "weights", ""), "auto");

        assertTrue(error.contains("worker unavailable"));
        assertFalse(ModelOperationCoordinator.isBusy());
        assertFalse(ModelOperationCoordinator.snapshot().completedSuccessfully);
        assertNull(controller.download(ModelManagerTest.entry("1", "weights", ""), "auto"));
        tasks.remove().run();
        assertTrue(ModelOperationCoordinator.snapshot().completedSuccessfully);
    }

    @Test public void missingModelAndInvalidRemoteConfigurationFinishWithoutScheduling() {
        assertNotNull(controller.probeRecognition(null, "en", "英语", 0L));
        assertFalse(ModelOperationCoordinator.isBusy());
        assertFalse(controller.consume(ModelOperationCoordinator.snapshot()).refreshModels);

        assertNotNull(controller.probeRemoteTranslation(new ModelManager.RemoteProbe(
                "", "model", "", RemoteApiFormat.ANTHROPIC_MESSAGES, true, "en", "zh-CN")));
        assertFalse(ModelOperationCoordinator.isBusy());
        assertEquals("请输入远程 API 地址",
                ModelOperationCoordinator.snapshot().translationStatusText);
        assertTrue(tasks.isEmpty());
    }

    @Test public void localProbeUsesCapturedSelectionAndCompletesWithoutRefreshingInventory()
            throws Exception {
        manager.download(ModelManagerTest.entry("1", "weights", ""), "auto", null);
        ModelRepository.ModelInfo model = manager.discover().translation.get(0);
        ModelManager probeManager = new ModelManager(temporaryFolder.newFolder(), () -> null) {
            @Override String probeTranslation(ModelRepository.ModelInfo actual, String input,
                                              String target, long cpuMask) {
                assertEquals(model.directory, actual.directory);
                assertEquals("en", input);
                assertEquals("ja", target);
                assertEquals(12L, cpuMask);
                return "probe result";
            }
        };
        ModelManagementController probing = controller(probeManager,
                (name, task) -> tasks.add(task));
        assertNull(probing.probeTranslation(model, "en", "ja", 12L));
        assertTrue(ModelOperationCoordinator.snapshot().translationStatusText
                .contains("正在加载"));

        tasks.remove().run();

        ModelOperationCoordinator.Snapshot completed = ModelOperationCoordinator.snapshot();
        assertTrue(completed.completedSuccessfully);
        assertEquals("probe result", completed.translationStatusText);
        assertFalse(probing.consume(completed).refreshModels);
    }

    @Test public void resumeAfterInventoryRefreshDoesNotRefreshAgainForTheSameCompletion()
            throws Exception {
        assertNull(controller.download(ModelManagerTest.entry("1", "weights", ""), "auto"));
        tasks.remove().run();
        ModelOperationCoordinator.Snapshot completed = ModelOperationCoordinator.snapshot();
        ModelManagementController resumed = controller(manager, (name, task) -> tasks.add(task));

        resumed.inventoryRefreshed(completed);

        assertFalse(resumed.consume(completed).refreshModels);
        assertNull(resumed.consume(completed));
    }

    private static ModelManagementController controller(ModelManager manager,
                                                        ModelManagementController.TaskRunner runner) {
        return new ModelManagementController(manager, 1, 2, 3, 4, runner);
    }
}
