package top.niunaijun.blackbox.utils;

import org.junit.After;
import org.junit.Test;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import top.niunaijun.blackbox.xposed.RuntimeLog;
import static org.junit.Assert.*;

public class DiagnosticHelpersTest {
    @After public void reset() { RuntimeLog.setSink(null); }

    @Test public void reflectiveDiagnosticsUseTheSinkAndHandleInterfaces() {
        List<String> output = new ArrayList<>();
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return true; }
            public void write(int level, String tag, String message, Throwable error) { output.add(message); }
        });
        ReflectionClass.printExtendsChain(Runnable.class);
        ReflectionClass.print("java.lang.String");
        String text = String.join("\n", output);
        assertTrue(text.contains("java.lang.Runnable")); assertTrue(text.contains("substring"));
    }

    @Test public void nativeCrashDelegationRetainsTheOriginalHandler() throws Exception {
        Field saved = NativeCrashPrevention.class.getDeclaredField("sOriginalExceptionHandler");
        Method original = NativeCrashPrevention.class.getDeclaredMethod("getOriginalExceptionHandler");
        saved.setAccessible(true); original.setAccessible(true);
        Object previous = saved.get(null);
        Thread.UncaughtExceptionHandler handler = (thread, error) -> { };
        try {
            saved.set(null, handler);
            assertSame(handler, original.invoke(null));
        } finally { saved.set(null, previous); }
    }
}
