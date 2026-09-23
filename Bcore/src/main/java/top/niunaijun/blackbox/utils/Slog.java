

package top.niunaijun.blackbox.utils;

import android.util.Log;
import top.niunaijun.blackbox.xposed.RuntimeLog;


public final class Slog {
     public static final int LOG_ID_SYSTEM = 3;

    private Slog() {
    }

    public static boolean isLoggable(String tag, int level) { return RuntimeLog.isEnabled(); }

    public static int v(String tag, String msg) {
        return RuntimeLog.write(Log.VERBOSE, tag, msg, null);
    }

    public static int v(String tag, String msg, Throwable tr) {
        return RuntimeLog.write(Log.VERBOSE, tag, msg, tr);
    }

    
    public static int d(String tag, String msg) {
        return RuntimeLog.write(Log.DEBUG, tag, msg, null);
    }

    
    public static int d(String tag, String msg, Throwable tr) {
        return RuntimeLog.write(Log.DEBUG, tag, msg, tr);
    }

    
    public static int i(String tag, String msg) {
        return RuntimeLog.write(Log.INFO, tag, msg, null);
    }

    public static int i(String tag, String msg, Throwable tr) {
        return RuntimeLog.write(Log.INFO, tag, msg, tr);
    }

    
    public static int w(String tag, String msg) {
        return RuntimeLog.write(Log.WARN, tag, msg, null);
    }

    
    public static int w(String tag, String msg, Throwable tr) {
        return RuntimeLog.write(Log.WARN, tag, msg, tr);
    }

    public static int w(String tag, Throwable tr) {
        return RuntimeLog.write(Log.WARN, tag, "Exception", tr);
    }

    
    public static int e(String tag, String msg) {
        return RuntimeLog.write(Log.ERROR, tag, msg, null);
    }

    
    public static int e(String tag, String msg, Throwable tr) {
        return RuntimeLog.write(Log.ERROR, tag, msg, tr);
    }

    public static int println(int priority, String tag, String msg) {
        return RuntimeLog.write(priority, tag, msg, null);
    }

    public static int wtf(String tag, String msg) { return e(tag, msg); }
    public static int wtf(String tag, String msg, Throwable error) { return e(tag, msg, error); }
}
