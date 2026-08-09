package app.lingualive.caption;

import android.content.Context;
import android.os.Bundle;

/** Process-safe write facade backed by {@link SettingsProvider}. */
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
