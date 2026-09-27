package com.nexbox.core.core.system.xposed;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class XposedConfigStoreTest {
    private static final String MODULE = "com.test.module";
    private static final String FIRST = "com.test.first";
    private static final String SECOND = "com.test.second";

    @Test public void moduleMayOnlyNarrowItsOwnCurrentScope() {
        XposedConfigStore store = store();
        assertTrue(store.setModule(3, MODULE, true, List.of(FIRST, SECOND)));
        assertTrue(store.setModule(4, MODULE, true, List.of(FIRST)));
        var selected = store.snapshot().modules(3).get(MODULE);
        assertTrue(store.removeScopeIfUnchanged(3, MODULE, selected, List.of(FIRST)));
        assertEquals(Set.of(SECOND), store.snapshot().modules(3).get(MODULE).scope);
        assertEquals(Set.of(FIRST), store.snapshot().modules(4).get(MODULE).scope);
    }

    @Test public void staleModuleRequestCannotReenableAHostDisabledModule() {
        XposedConfigStore store = store();
        store.setModule(0, MODULE, true, List.of(FIRST, SECOND));
        var stale = store.snapshot().modules(0).get(MODULE);
        store.setModule(0, MODULE, false, List.of(FIRST, SECOND));
        assertFalse(store.removeScopeIfUnchanged(0, MODULE, stale, List.of(FIRST)));
        assertFalse(store.snapshot().modules(0).get(MODULE).enabled);
        assertEquals(Set.of(FIRST, SECOND), store.snapshot().modules(0).get(MODULE).scope);
    }

    @Test public void deletedProfileCannotBeRecreatedByAModuleService() {
        XposedConfigStore store = store();
        store.setModule(2, MODULE, true, List.of(FIRST));
        var stale = store.snapshot().modules(2).get(MODULE);
        store.removeUser(2);
        assertFalse(store.removeScopeIfUnchanged(2, MODULE, stale, List.of(FIRST)));
        assertTrue(store.snapshot().modules(2).isEmpty());
    }

    @Test public void removingLastTargetDisablesTheModule() {
        XposedConfigStore store = store();
        store.setModule(0, MODULE, true, List.of(FIRST));
        assertTrue(store.removeScopeIfUnchanged(0, MODULE, store.snapshot().modules(0).get(MODULE), List.of(FIRST)));
        assertFalse(store.snapshot().modules(0).get(MODULE).enabled);
    }

    private static XposedConfigStore store() {
        return new XposedConfigStore(new XposedConfigStore.Storage() {
            @Override public byte[] read() { return null; }
            @Override public void write(byte[] bytes) throws IOException {}
        });
    }
}
