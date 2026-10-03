package com.nexbox.core.core.system.xposed;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class IssuedModuleStateTest {
    private final XposedConfigState original = XposedConfigState.empty()
            .withModule(0, "com.test.module", true, List.of("com.test.app"));
    private IssuedModuleState issued() {
        return new IssuedModuleState(0, "com.test.module", "com.test.app", original.modules(0).get("com.test.module"));
    }
    @Test public void anotherProfileOrModuleRevisionDoesNotRequireRestart() {
        var changed = original.withModule(1, "com.test.module", true, List.of("com.test.app"))
                .withModule(0, "com.test.other", true, List.of("com.test.app"));
        assertFalse(issued().requiresRestart(changed));
    }
    @Test public void disablingOrRemovingThisModuleRequiresRestart() {
        assertTrue(issued().requiresRestart(original.withModule(0, "com.test.module", false, List.of("com.test.app"))));
        assertTrue(issued().requiresRestart(original.removePackage(0, "com.test.module", false)));
    }
    @Test public void scopeChangesOnlyInvalidateTargetsWhoseInjectionChanges() {
        assertFalse(issued().requiresRestart(original.withModule(0, "com.test.module", true,
                List.of("com.test.app", "com.test.other"))));
        assertTrue(issued().requiresRestart(original.withModule(0, "com.test.module", true,
                List.of("com.test.other"))));
    }
    @Test public void codeUpdateBeforeFirstReportStillRequiresRestart() {
        var state = issued();
        state.invalidate("com.test.module", -1, false);
        assertTrue(state.requiresRestart(original));
    }
    @Test public void invalidationIsProfileAndPackageScoped() {
        var state = issued();
        state.invalidate("com.test.module", 1, false);
        state.invalidate("com.test.other", 0, true);
        assertFalse(state.requiresRestart(original));
        state.invalidate("com.test.app", 0, true);
        assertTrue(state.requiresRestart(original));
    }
}
