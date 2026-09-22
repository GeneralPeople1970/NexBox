package top.niunaijun.blackbox.core.system;

import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class BProcessManagerServiceTest {
    @Test public void lateDeathCannotRemoveAReplacementWithTheSameName() {
        Object previous = new Object();
        Object replacement = new Object();
        Map<Integer, Map<String, Object>> records = new HashMap<>();
        Map<String, Object> processes = new HashMap<>();
        processes.put("com.example.app", replacement);
        records.put(110001, processes);
        assertFalse(BProcessManagerService.removeIfCurrent(records, 110001, "com.example.app", previous));
        assertSame(replacement, records.get(110001).get("com.example.app"));
    }

    @Test public void userScopedKeyCannotRemoveAnotherUsersProcess() {
        Object first = new Object();
        Object second = new Object();
        Map<Integer, Map<String, Object>> records = new HashMap<>();
        records.put(10001, new HashMap<>());
        records.put(110001, new HashMap<>());
        records.get(10001).put("com.example.app", first);
        records.get(110001).put("com.example.app", second);
        assertTrue(BProcessManagerService.removeIfCurrent(records, 110001, "com.example.app", second));
        assertFalse(records.containsKey(110001));
        assertSame(first, records.get(10001).get("com.example.app"));
    }

    @Test public void removingOneProcessPreservesOtherProcessesForTheUid() {
        Object first = new Object();
        Object second = new Object();
        Map<Integer, Map<String, Object>> records = new HashMap<>();
        Map<String, Object> processes = new HashMap<>();
        processes.put("main", first);
        processes.put("worker", second);
        records.put(110001, processes);
        assertTrue(BProcessManagerService.removeIfCurrent(records, 110001, "main", first));
        assertSame(second, records.get(110001).get("worker"));
    }
}
