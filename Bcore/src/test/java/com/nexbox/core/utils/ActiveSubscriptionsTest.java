package com.nexbox.core.utils;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class ActiveSubscriptionsTest {
    @Test public void oneTimerIsSharedAndLastRemovalCancelsIt() {
        int[] starts = {0}, stops = {0};
        var entries = new ActiveSubscriptions<String, Object>(() -> {
            starts[0]++;
            return () -> stops[0]++;
        });
        Object first = new Object(), second = new Object();
        assertTrue(entries.add("a", first));
        assertFalse(entries.add("a", new Object()));
        assertTrue(entries.add("b", second));
        assertEquals(1, starts[0]);
        assertSame(first, entries.remove("a"));
        assertEquals(0, stops[0]);
        assertSame(second, entries.remove("b"));
        assertEquals(1, stops[0]);
        assertTrue(entries.snapshot().isEmpty());
        entries.add("a", first);
        assertEquals(2, starts[0]);
    }

    @Test public void oldDeathOrQueuedDeliveryCannotUseReplacement() {
        var entries = new ActiveSubscriptions<String, Object>(() -> () -> { });
        Object old = new Object(), replacement = new Object();
        entries.add("listener", old);
        var queued = entries.snapshot().get(0);
        entries.remove("listener");
        entries.add("listener", replacement);
        assertFalse(entries.isCurrent(queued.getKey(), queued.getValue()));
        assertFalse(entries.remove("listener", old));
        assertTrue(entries.isCurrent("listener", replacement));
    }

    @Test public void removingUserReturnsOnlyOwnedSubscriptionsAndStopsAtZero() {
        List<String> events = new ArrayList<>();
        var entries = new ActiveSubscriptions<Integer, String>(() -> () -> events.add("stop"));
        entries.add(1, "user-a"); entries.add(2, "user-b"); entries.add(3, "user-a");
        assertEquals(List.of("user-a", "user-a"), entries.removeMatching("user-a"::equals));
        assertEquals(1, entries.snapshot().size());
        assertTrue(events.isEmpty());
        entries.removeMatching(value -> true);
        assertEquals(List.of("stop"), events);
    }

    @Test public void failedSchedulerDoesNotLeaveGhostSubscription() {
        var entries = new ActiveSubscriptions<String, String>(() -> { throw new IllegalStateException("closed"); });
        try { entries.add("a", "value"); fail(); } catch (IllegalStateException expected) { }
        assertTrue(entries.snapshot().isEmpty());
    }
}
