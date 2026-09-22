package top.niunaijun.blackbox.core.system.xposed;

import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class XposedConfigStateTest {
    @Test public void sameModuleHasIndependentProfileScopes() throws Exception {
        var state = XposedConfigState.empty().withModule(0, "com.test.module", true, List.of("com.test.first"))
                .withModule(1, "com.test.module", false, List.of("com.test.second"));
        var copy = XposedConfigState.decode(state.encode());
        assertTrue(copy.modules(0).get("com.test.module").enabled);
        assertFalse(copy.modules(1).get("com.test.module").enabled);
        assertEquals(Set.of("com.test.first"), copy.modules(0).get("com.test.module").scope);
        assertEquals(Set.of("com.test.second"), copy.modules(1).get("com.test.module").scope);
    }
    @Test public void removingLastTargetDisablesOnlyAffectedProfile() {
        var state = XposedConfigState.empty().withModule(0, "com.test.module", true, List.of("com.test.app"))
                .withModule(1, "com.test.module", true, List.of("com.test.app"))
                .removePackage(0, "com.test.app", false);
        assertFalse(state.modules(0).get("com.test.module").enabled);
        assertTrue(state.modules(1).get("com.test.module").enabled);
    }
    @Test public void legacyGlobalSelectionDoesNotEnableAnyGuest() {
        var state = XposedConfigState.empty().migrateLegacy(List.of("com.test.module"));
        assertEquals(Set.of("com.test.module"), state.pendingLegacy);
        assertTrue(state.modules(0).isEmpty());
        assertTrue(state.modules(1).isEmpty());
    }
    @Test public void invalidScopeAndCorruptStateAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> XposedConfigState.empty()
                .withModule(0, "com.test.module", true, List.of("../another/profile")));
        assertThrows(java.io.IOException.class, () -> XposedConfigState.decode(new byte[]{1, 2, 3}));
    }
}
