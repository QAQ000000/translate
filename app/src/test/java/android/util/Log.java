package android.util;

/** JVM-only logging fixture for controller and diagnostic tests. */
public final class Log {
    private Log() {
    }

    public static int d(String tag, String message) {
        return 0;
    }

    public static int w(String tag, String message) {
        return 0;
    }

    public static int w(String tag, String message, Throwable error) {
        return 0;
    }

    public static int e(String tag, String message) {
        return 0;
    }

    public static int e(String tag, String message, Throwable error) {
        return 0;
    }

    public static boolean isLoggable(String tag, int priority) {
        return false;
    }
}
