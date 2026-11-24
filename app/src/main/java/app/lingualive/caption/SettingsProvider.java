package app.lingualive.caption;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/** Serializes settings writes from helper processes in the application's main process. */
public final class SettingsProvider extends ContentProvider {
    static final String AUTHORITY = "app.lingualive.caption.settings";
    static final Uri URI = Uri.parse("content://" + AUTHORITY);
    static final String METHOD_PUT = "put";
    static final String METHOD_GET = "get";
    static final String METHOD_GET_CAPTURE_STATE = "get_capture_state";
    static final String METHOD_UPDATE_CAPTURE_STATE = "update_capture_state";
    static final String METHOD_PUBLISH_CAPTURE_RUNTIME = "publish_capture_runtime";
    static final String EXTRA_TYPE = "type";
    static final String EXTRA_VALUE = "value";
    static final String EXTRA_DESIRED = "desired";
    static final String EXTRA_RUNTIME_STATE = "runtime_state";
    static final String EXTRA_RUNTIME_MESSAGE = "runtime_message";
    static final String EXTRA_GENERATION = "generation";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public synchronized Bundle call(String method, String key, Bundle extras) {
        if (Binder.getCallingUid() != Process.myUid()) {
            throw new SecurityException("Settings are private to this application");
        }
        if (key == null || extras == null || getContext() == null) {
            return Bundle.EMPTY;
        }
        if (METHOD_GET_CAPTURE_STATE.equals(method)) {
            return "capture".equals(key) ? readCaptureState() : Bundle.EMPTY;
        }
        if (METHOD_UPDATE_CAPTURE_STATE.equals(method)) {
            if (!"capture".equals(key)) {
                return Bundle.EMPTY;
            }
            SharedPreferences preferences = getContext()
                    .getSharedPreferences(AppSettings.PREFS, 0);
            long generation = preferences.getLong(AppSettings.PREF_CAPTURE_GENERATION, 0L) + 1L;
            preferences.edit()
                    .putBoolean(AppSettings.PREF_CAPTURE_DESIRED,
                            extras.getBoolean(EXTRA_DESIRED, false))
                    .putString(AppSettings.PREF_RECOGNITION_RUNTIME_STATE,
                            extras.getString(EXTRA_RUNTIME_STATE, CaptureState.RUNTIME_STOPPED))
                    .putString(AppSettings.PREF_RECOGNITION_RUNTIME_MESSAGE,
                            extras.getString(EXTRA_RUNTIME_MESSAGE, ""))
                    .putLong(AppSettings.PREF_CAPTURE_GENERATION, generation)
                    .commit();
            Bundle result = new Bundle();
            result.putLong(EXTRA_GENERATION, generation);
            return result;
        }
        if (METHOD_PUBLISH_CAPTURE_RUNTIME.equals(method)) {
            if (!"capture".equals(key)) {
                return Bundle.EMPTY;
            }
            SharedPreferences preferences = getContext()
                    .getSharedPreferences(AppSettings.PREFS, 0);
            long expectedGeneration = extras.getLong(EXTRA_GENERATION, -1L);
            long currentGeneration = preferences.getLong(
                    AppSettings.PREF_CAPTURE_GENERATION, 0L);
            boolean accepted = expectedGeneration == currentGeneration;
            if (accepted) {
                preferences.edit()
                        .putBoolean(AppSettings.PREF_CAPTURE_DESIRED,
                                extras.getBoolean(EXTRA_DESIRED, false))
                        .putString(AppSettings.PREF_RECOGNITION_RUNTIME_STATE,
                                extras.getString(EXTRA_RUNTIME_STATE,
                                        CaptureState.RUNTIME_STOPPED))
                        .putString(AppSettings.PREF_RECOGNITION_RUNTIME_MESSAGE,
                                extras.getString(EXTRA_RUNTIME_MESSAGE, ""))
                        .commit();
            }
            Bundle result = new Bundle();
            result.putBoolean(EXTRA_VALUE, accepted);
            return result;
        }
        if (METHOD_GET.equals(method)) {
            return read(key, extras);
        }
        if (!METHOD_PUT.equals(method)) {
            return Bundle.EMPTY;
        }
        SharedPreferences.Editor editor = getContext()
                .getSharedPreferences(AppSettings.PREFS, 0).edit();
        String type = extras.getString(EXTRA_TYPE, "");
        if ("boolean".equals(type)) {
            editor.putBoolean(key, extras.getBoolean(EXTRA_VALUE));
        } else if ("int".equals(type)) {
            editor.putInt(key, extras.getInt(EXTRA_VALUE));
        } else if ("long".equals(type)) {
            editor.putLong(key, extras.getLong(EXTRA_VALUE));
        } else if ("string".equals(type)) {
            editor.putString(key, extras.getString(EXTRA_VALUE, ""));
        } else {
            throw new IllegalArgumentException("Unsupported settings type");
        }
        editor.apply();
        return Bundle.EMPTY;
    }

    private Bundle read(String key, Bundle extras) {
        SharedPreferences preferences = getContext()
                .getSharedPreferences(AppSettings.PREFS, 0);
        String type = extras.getString(EXTRA_TYPE, "");
        Bundle result = new Bundle();
        if ("boolean".equals(type)) {
            result.putBoolean(EXTRA_VALUE, preferences.getBoolean(key,
                    extras.getBoolean(EXTRA_VALUE)));
        } else if ("int".equals(type)) {
            result.putInt(EXTRA_VALUE, preferences.getInt(key, extras.getInt(EXTRA_VALUE)));
        } else if ("long".equals(type)) {
            result.putLong(EXTRA_VALUE, preferences.getLong(key, extras.getLong(EXTRA_VALUE)));
        } else if ("string".equals(type)) {
            result.putString(EXTRA_VALUE, preferences.getString(key,
                    extras.getString(EXTRA_VALUE, "")));
        } else {
            throw new IllegalArgumentException("Unsupported settings type");
        }
        return result;
    }

    private Bundle readCaptureState() {
        SharedPreferences preferences = getContext().getSharedPreferences(AppSettings.PREFS, 0);
        Bundle result = new Bundle();
        result.putLong(EXTRA_GENERATION,
                preferences.getLong(AppSettings.PREF_CAPTURE_GENERATION, 0L));
        result.putBoolean(EXTRA_DESIRED,
                preferences.getBoolean(AppSettings.PREF_CAPTURE_DESIRED, false));
        result.putString(EXTRA_RUNTIME_STATE, preferences.getString(
                AppSettings.PREF_RECOGNITION_RUNTIME_STATE, CaptureState.RUNTIME_STOPPED));
        result.putString(EXTRA_RUNTIME_MESSAGE,
                preferences.getString(AppSettings.PREF_RECOGNITION_RUNTIME_MESSAGE, ""));
        return result;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        return 0;
    }
}
