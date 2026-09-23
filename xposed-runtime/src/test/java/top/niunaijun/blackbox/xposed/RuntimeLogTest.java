package top.niunaijun.blackbox.xposed;

import org.junit.After;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class RuntimeLogTest {
    @After public void reset() { RuntimeLog.setSink(null); RuntimeLog.setProcessContext(""); }

    @Test public void disabledAndRecursiveTransportLogsDoNotReachTheSink() {
        List<String> output = new ArrayList<>();
        boolean[] enabled = {false};
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return enabled[0]; }
            public void write(int level, String tag, String message, Throwable error) { output.add(message); }
        });
        RuntimeLog.i("test", "off");
        enabled[0] = true;
        RuntimeLog.withoutLogging(() -> RuntimeLog.i("test", "transport"));
        RuntimeLog.i("test", "visible");
        assertEquals(java.util.Collections.singletonList("visible"), output);
    }

    @Test public void configurationUpdatesInsideTransportSuppressionKeepTheActualEnabledState() throws Exception {
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return true; }
            public void write(int level, String tag, String message, Throwable error) { }
        });
        List<Boolean> states = new ArrayList<>();
        try (AutoCloseable ignored = RuntimeLog.addConfigurationListener(states::add)) {
            RuntimeLog.withoutLogging(RuntimeLog::configurationChanged);
            assertEquals(java.util.Arrays.asList(true, true), states);
        }
    }

    @Test public void destinationFailureNeverEscapesToTheApplication() {
        RuntimeLog.setSink(new RuntimeLog.Sink() {
            public boolean isEnabled() { return true; }
            public void write(int level, String tag, String message, Throwable error) { throw new IllegalStateException("disk"); }
        });
        RuntimeLog.e("test", "failed");
    }
}
