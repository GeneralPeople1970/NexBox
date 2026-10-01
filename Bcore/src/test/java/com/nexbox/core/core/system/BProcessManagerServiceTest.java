package com.nexbox.core.core.system;

import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class BProcessManagerServiceTest {
    @Test public void recoveryOnlyMatchesExactManifestGuestSlots() {
        assertEquals(0, BProcessManagerService.parseGuestSlot("com.nexbox.app", "com.nexbox.app:p0"));
        assertEquals(49, BProcessManagerService.parseGuestSlot("com.nexbox.app", "com.nexbox.app:p49"));
        for (String name : new String[]{null, "com.nexbox.app", "com.nexbox.app:nexbox_core",
                "com.nexbox.app:p50", "com.nexbox.app:p-1", "com.nexbox.app:p01",
                "com.nexbox.app:p+1", "com.nexbox.app:p1:background", "com.other.app:p1",
                "com.android.vending:background"}) {
            assertEquals(-1, BProcessManagerService.parseGuestSlot("com.nexbox.app", name));
        }
    }

    @Test public void recoveryNeverTargetsAnotherUidTheServerOrTheHostMainProcess() {
        assertTrue(BProcessManagerService.isGuestRecoveryCandidate("com.nexbox.app", 10435, 10,
                20, 10435, "com.nexbox.app:p2"));
        assertFalse(BProcessManagerService.isGuestRecoveryCandidate("com.nexbox.app", 10435, 10,
                20, 10120, "com.nexbox.app:p2"));
        assertFalse(BProcessManagerService.isGuestRecoveryCandidate("com.nexbox.app", 10435, 10,
                10, 10435, "com.nexbox.app:p2"));
        assertFalse(BProcessManagerService.isGuestRecoveryCandidate("com.nexbox.app", 10435, 10,
                20, 10435, "com.nexbox.app"));
        assertFalse(BProcessManagerService.isGuestRecoveryCandidate("com.nexbox.app", 10435, 10,
                0, 10435, "com.nexbox.app:p2"));
    }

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
