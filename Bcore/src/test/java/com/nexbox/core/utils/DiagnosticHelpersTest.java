package com.nexbox.core.utils;

import org.junit.After;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import com.nexbox.core.xposed.RuntimeLog;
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

    @Test public void crashDelegationRecordsAndCallsCapturedHandlerOnce() {
        List<String> calls = new ArrayList<>();
        Throwable original = new IllegalStateException("original");
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return true; }
            public void write(int level, String tag, String message, Throwable error) { }
            public void crash(Thread thread, Throwable error) {
                assertSame(original, error);
                calls.add("record");
            }
        });
        Thread.UncaughtExceptionHandler captured = (thread, error) -> {
            assertSame(original, error);
            calls.add("previous");
        };
        CrashMonitor.createHandler(captured, () -> calls.add("terminate"))
                .uncaughtException(Thread.currentThread(), original);
        assertEquals(List.of("record", "previous", "terminate"), calls);
    }

    @Test public void diagnosticFailureCannotSkipTerminalDelegation() {
        List<String> calls = new ArrayList<>();
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return true; }
            public void write(int level, String tag, String message, Throwable error) { }
            public void crash(Thread thread, Throwable error) { throw new AssertionError("diagnostic"); }
        });
        CrashMonitor.createHandler((thread, error) -> calls.add("previous"), () -> calls.add("terminate"))
                .uncaughtException(Thread.currentThread(), new RuntimeException());
        assertEquals(List.of("previous", "terminate"), calls);
    }

    @Test public void missingPlatformHandlerStillTerminates() {
        List<String> calls = new ArrayList<>();
        CrashMonitor.createHandler(null, () -> calls.add("terminate"))
                .uncaughtException(Thread.currentThread(), new RuntimeException());
        assertEquals(List.of("terminate"), calls);
    }

    @Test public void recursiveGuestHandlerDoesNotReenterDiagnostics() {
        int[] calls = {0};
        Thread.UncaughtExceptionHandler[] handler = new Thread.UncaughtExceptionHandler[1];
        handler[0] = CrashMonitor.createHandler((thread, error) -> handler[0].uncaughtException(thread, error), () -> calls[0]++);
        handler[0].uncaughtException(Thread.currentThread(), new RuntimeException());
        assertEquals(2, calls[0]);
    }
}
