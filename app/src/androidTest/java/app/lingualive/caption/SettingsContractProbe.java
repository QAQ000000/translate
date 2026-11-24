package app.lingualive.caption;

import android.content.Context;
import android.os.Bundle;

/** Exercises the actual provider contract without starting audio capture. */
final class SettingsContractProbe {
    static void run(Context context, Bundle results) {
        CaptureState saved = SettingsBridge.getCaptureState(context);
        require(!saved.desired && !ServiceLifecycleProbe.serviceRunning(context),
                "Stop capture before testing the session settings contract");
        try {
            long requested = SettingsBridge.updateCaptureState(
                    context, true, CaptureState.RUNTIME_STARTING, "settings-contract-probe");
            CaptureState starting = SettingsBridge.getCaptureState(context);
            require(starting.acceptsStart(requested)
                            && CaptureState.RUNTIME_STARTING.equals(starting.runtimeState)
                            && "settings-contract-probe".equals(starting.runtimeMessage),
                    "Snapshot did not contain the requested session");
            PendingCaptureStart pending = new PendingCaptureStart();
            pending.begin(requested);
            require(pending.isCurrent(starting), "Current permission request was rejected");
            long stopped = SettingsBridge.updateCaptureState(
                    context, false, CaptureState.RUNTIME_STOPPED, "");
            require(!SettingsBridge.publishCaptureRuntime(context, requested, true,
                            CaptureState.RUNTIME_RUNNING, "obsolete"),
                    "An obsolete runtime update was accepted");
            CaptureState current = SettingsBridge.getCaptureState(context);
            require(current.generation == stopped && !current.desired
                            && CaptureState.RUNTIME_STOPPED.equals(current.runtimeState)
                            && current.runtimeMessage.isEmpty() && !pending.isCurrent(current),
                    "Stopped snapshot or permission invalidation was inconsistent");
            results.putInt("settings_contract_checks", 4);
        } finally {
            // Generation remains monotonic; restore the original stopped status and message.
            SettingsBridge.updateCaptureState(
                    context, false, saved.runtimeState, saved.runtimeMessage);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
