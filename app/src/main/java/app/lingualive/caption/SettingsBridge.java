package app.lingualive.caption;

import android.content.Context;
import android.os.Bundle;

/** Cross-process settings access and atomic capture-state snapshots. */
public final class SettingsBridge {
    private SettingsBridge() {
    }

    public static void putBoolean(Context context, String key, boolean value) {
        Bundle extras = typed("boolean");
        extras.putBoolean(SettingsProvider.EXTRA_VALUE, value);
        write(context, key, extras);
    }

    public static void putInt(Context context, String key, int value) {
        Bundle extras = typed("int");
        extras.putInt(SettingsProvider.EXTRA_VALUE, value);
        write(context, key, extras);
    }

    public static void putString(Context context, String key, String value) {
        Bundle extras = typed("string");
        extras.putString(SettingsProvider.EXTRA_VALUE, value == null ? "" : value);
        write(context, key, extras);
    }

    public static long getLong(Context context, String key, long fallback) {
        Bundle extras = typed("long");
        extras.putLong(SettingsProvider.EXTRA_VALUE, fallback);
        Bundle result = context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_GET, key, extras);
        return result == null ? fallback : result.getLong(SettingsProvider.EXTRA_VALUE, fallback);
    }

    public static CaptureState getCaptureState(Context context) {
        Bundle result = context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_GET_CAPTURE_STATE,
                "capture", new Bundle());
        if (result == null) {
            return new CaptureState(0L, false, CaptureState.RUNTIME_STOPPED, "");
        }
        return new CaptureState(
                result.getLong(SettingsProvider.EXTRA_GENERATION, 0L),
                result.getBoolean(SettingsProvider.EXTRA_DESIRED, false),
                result.getString(SettingsProvider.EXTRA_RUNTIME_STATE, CaptureState.RUNTIME_STOPPED),
                result.getString(SettingsProvider.EXTRA_RUNTIME_MESSAGE, ""));
    }

    public static long updateCaptureState(Context context, boolean desired,
                                          String runtimeState, String runtimeMessage) {
        Bundle extras = new Bundle();
        extras.putBoolean(SettingsProvider.EXTRA_DESIRED, desired);
        extras.putString(SettingsProvider.EXTRA_RUNTIME_STATE, runtimeState);
        extras.putString(SettingsProvider.EXTRA_RUNTIME_MESSAGE, runtimeMessage);
        Bundle result = context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_UPDATE_CAPTURE_STATE,
                "capture", extras);
        return result == null ? getCaptureState(context).generation
                : result.getLong(SettingsProvider.EXTRA_GENERATION, 0L);
    }

    public static boolean publishCaptureRuntime(Context context, long generation,
                                                boolean desired, String runtimeState,
                                                String runtimeMessage) {
        Bundle extras = new Bundle();
        extras.putLong(SettingsProvider.EXTRA_GENERATION, generation);
        extras.putBoolean(SettingsProvider.EXTRA_DESIRED, desired);
        extras.putString(SettingsProvider.EXTRA_RUNTIME_STATE, runtimeState);
        extras.putString(SettingsProvider.EXTRA_RUNTIME_MESSAGE, runtimeMessage);
        Bundle result = context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_PUBLISH_CAPTURE_RUNTIME,
                "capture", extras);
        return result != null && result.getBoolean(SettingsProvider.EXTRA_VALUE, false);
    }

    public static int getInt(Context context, String key, int fallback) {
        Bundle extras = typed("int");
        extras.putInt(SettingsProvider.EXTRA_VALUE, fallback);
        Bundle result = context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_GET, key, extras);
        return result == null ? fallback : result.getInt(SettingsProvider.EXTRA_VALUE, fallback);
    }

    public static boolean getBoolean(Context context, String key, boolean fallback) {
        Bundle extras = typed("boolean");
        extras.putBoolean(SettingsProvider.EXTRA_VALUE, fallback);
        Bundle result = context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_GET, key, extras);
        return result == null ? fallback : result.getBoolean(SettingsProvider.EXTRA_VALUE, fallback);
    }

    public static String getString(Context context, String key, String fallback) {
        Bundle extras = typed("string");
        extras.putString(SettingsProvider.EXTRA_VALUE, fallback == null ? "" : fallback);
        Bundle result = context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_GET, key, extras);
        return result == null ? fallback : result.getString(SettingsProvider.EXTRA_VALUE, fallback);
    }

    private static Bundle typed(String type) {
        Bundle extras = new Bundle();
        extras.putString(SettingsProvider.EXTRA_TYPE, type);
        return extras;
    }

    private static void write(Context context, String key, Bundle extras) {
        context.getContentResolver().call(
                SettingsProvider.URI, SettingsProvider.METHOD_PUT, key, extras);
    }
}
