package android.util;

public final class Log {
    private Log() {}

    public static int v(String tag, String msg) { return println(tag, msg); }
    public static int d(String tag, String msg) { return println(tag, msg); }
    public static int i(String tag, String msg) { return println(tag, msg); }
    public static int w(String tag, String msg) { return println(tag, msg); }
    public static int e(String tag, String msg) { return println(tag, msg); }
    public static int d(String tag, String msg, Throwable tr) { return println(tag, msg); }
    public static int w(String tag, String msg, Throwable tr) { return println(tag, msg); }
    public static int e(String tag, String msg, Throwable tr) { return println(tag, msg); }

    private static int println(String tag, String msg) {
        if (Boolean.getBoolean("bbb.verboseLog")) System.out.println(tag + ": " + msg);
        return 0;
    }
}
