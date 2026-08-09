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
    static final String EXTRA_TYPE = "type";
    static final String EXTRA_VALUE = "value";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String key, Bundle extras) {
        if (Binder.getCallingUid() != Process.myUid()) {
            throw new SecurityException("Settings are private to this application");
        }
        if (key == null || extras == null || getContext() == null) {
            return Bundle.EMPTY;
        }
        if (METHOD_GET.equals(method)) {
            return read(key, extras);
        }
        if (!METHOD_PUT.equals(method)) {
            return Bundle.EMPTY;
        }
        SharedPreferences.Editor editor = getContext()
                .getSharedPreferences(MainActivity.PREFS, 0).edit();
        String type = extras.getString(EXTRA_TYPE, "");
        if ("boolean".equals(type)) {
            editor.putBoolean(key, extras.getBoolean(EXTRA_VALUE));
        } else if ("int".equals(type)) {
            editor.putInt(key, extras.getInt(EXTRA_VALUE));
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
                .getSharedPreferences(MainActivity.PREFS, 0);
        String type = extras.getString(EXTRA_TYPE, "");
        Bundle result = new Bundle();
        if ("boolean".equals(type)) {
            result.putBoolean(EXTRA_VALUE, preferences.getBoolean(key,
                    extras.getBoolean(EXTRA_VALUE)));
        } else if ("int".equals(type)) {
            result.putInt(EXTRA_VALUE, preferences.getInt(key, extras.getInt(EXTRA_VALUE)));
        } else if ("string".equals(type)) {
            result.putString(EXTRA_VALUE, preferences.getString(key,
                    extras.getString(EXTRA_VALUE, "")));
        } else {
            throw new IllegalArgumentException("Unsupported settings type");
        }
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
