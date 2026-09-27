package com.nexbox.core.core.system.xposed;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class CallingIdentityScopeTest {
    @Test public void readClearsBeforeQueryAndRestoresExactToken() {
        List<String> calls = new ArrayList<>();
        String result = CallingIdentityScope.read(() -> { calls.add("clear"); return 123L; },
                token -> calls.add("restore:" + token), () -> { calls.add("query"); return "main"; });
        assertEquals("main", result);
        assertEquals(List.of("clear", "query", "restore:123"), calls);
    }

    @Test public void missingProcessStillRestoresIdentity() {
        List<Long> restored = new ArrayList<>();
        assertNull(CallingIdentityScope.read(() -> 87L, restored::add, () -> null));
        assertEquals(List.of(87L), restored);
    }

    @Test public void failedProcessQueryStillRestoresIdentity() {
        List<Long> restored = new ArrayList<>();
        assertThrows(SecurityException.class, () -> CallingIdentityScope.read(() -> 91L,
                restored::add, () -> { throw new SecurityException("AMS denied"); }));
        assertEquals(List.of(91L), restored);
    }

    @Test public void sameProcessInvocationWithZeroTokenIsRestoredToo() {
        List<Long> restored = new ArrayList<>();
        assertTrue(CallingIdentityScope.read(() -> 0L, restored::add, () -> true));
        assertEquals(List.of(0L), restored);
    }
}
