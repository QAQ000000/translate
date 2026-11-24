package app.lingualive.caption;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Log;

/** Restores the private subtitle foreground service only when the user enabled it. */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "LiveSubtitleBoot";

    @Override
    public void onReceive(Context context, Intent received) {
        String action = received == null ? "" : received.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        // Audio permission grants and capture sessions cannot survive reboot or package replacement.
        SettingsBridge.updateCaptureState(
                context, false, CaptureState.RUNTIME_STOPPED, "");
        SharedPreferences preferences = context.getSharedPreferences(AppSettings.PREFS, Context.MODE_PRIVATE);
        if (!preferences.getBoolean(AppSettings.PREF_AUTO_SHOW_OVERLAY, false) || !Settings.canDrawOverlays(context)) {
            return;
        }
        Intent service = new Intent(context, SubtitleOverlayService.class);
        service.setAction(SubtitleOverlayService.ACTION_SHOW);
        try {
            context.startForegroundService(service);
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to restore subtitle overlay", error);
        }
    }
}
