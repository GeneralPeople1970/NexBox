package com.nexbox.core.utils;

import org.junit.After;
import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import com.nexbox.core.xposed.RuntimeLog;
import static org.junit.Assert.*;

public class OperationLogTest {
    @After public void reset() { RuntimeLog.setSink(null); }

    @Test public void disabledOperationsDoNotFormatTheirResultOrChangeFailures() throws Exception {
        RuntimeLog.setSink(null);
        Number result = new Number() {
            public int intValue() { return 1; }
            public long longValue() { return 1; }
            public float floatValue() { return 1; }
            public double doubleValue() { return 1; }
            @Override public String toString() { throw new AssertionError("Disabled logging must not format the result"); }
        };
        assertSame(result, OperationLog.call("Test", "disabled", "", () -> result));
        IOException expected = new IOException("expected");
        try { OperationLog.call("Test", "failure", "", () -> { throw expected; }); fail(); }
        catch (IOException failure) { assertSame(expected, failure); }
    }

    @Test public void lazyDiagnosticExpressionsAreSkippedWhenOffAndIsolatedWhenOn() {
        RuntimeLog.setSink(null);
        Slog.dLazy("Test", () -> { throw new AssertionError("Disabled supplier evaluated"); });
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return true; }
            public void write(int level, String tag, String message, Throwable error) { fail("No message was produced"); }
        });
        Slog.iLazy("Test", () -> { throw new IllegalStateException("Diagnostic expression failed"); });
    }

    @Test public void checkedFailureAndFalseResultsAreNotTurnedIntoSuccess() throws Exception {
        List<Integer> levels = new ArrayList<>();
        List<Throwable> failures = new ArrayList<>();
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return true; }
            public void write(int level, String tag, String message, Throwable error) { levels.add(level); failures.add(error); }
        });
        assertFalse(OperationLog.call("Test", "rejected", "userId=2", () -> false));
        assertEquals(Integer.valueOf(5), levels.get(levels.size() - 1));
        IOException original = new IOException("original");
        try { OperationLog.call("Test", "failure", "", () -> { throw original; }); fail(); }
        catch (IOException failure) { assertSame(original, failure); }
        assertSame(original, failures.get(failures.size() - 1));
    }
}
