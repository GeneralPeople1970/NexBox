package top.niunaijun.blackbox.utils;

import org.junit.After;
import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import top.niunaijun.blackbox.xposed.RuntimeLog;
import static org.junit.Assert.*;

public class OperationLogTest {
    @After public void reset() { RuntimeLog.setSink(null); }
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
