package com.nexbox.core.core.system.xposed;

import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Modifier;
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

    @Test public void encodingKeepsVersionOneFieldOrderAndSortedCollections() throws Exception {
        var state = XposedConfigState.empty().migrateLegacy(List.of("z.old", "a.old"))
                .withModule(7, "m.z", true, List.of("t.b", "t.a"))
                .withModule(3, "m.a", false, List.of("t.z"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream expected = new DataOutputStream(bytes);
        expected.writeInt(0x4e585053);
        expected.writeInt(1);
        expected.writeLong(3);
        expected.writeBoolean(true);
        expected.writeInt(2);
        expected.writeUTF("a.old");
        expected.writeUTF("z.old");
        expected.writeInt(2);
        expected.writeInt(3);
        expected.writeInt(1);
        expected.writeUTF("m.a");
        expected.writeBoolean(false);
        expected.writeInt(1);
        expected.writeUTF("t.z");
        expected.writeInt(7);
        expected.writeInt(1);
        expected.writeUTF("m.z");
        expected.writeBoolean(true);
        expected.writeInt(2);
        expected.writeUTF("t.a");
        expected.writeUTF("t.b");
        expected.flush();
        assertArrayEquals(bytes.toByteArray(), state.encode());
        assertArrayEquals(bytes.toByteArray(), XposedConfigState.decode(bytes.toByteArray()).encode());
    }

    @Test public void nullableJavaInputsKeepTheirPriorValidationSemantics() {
        assertFalse(new XposedConfigState.ModuleConfig(true, null).enabled);
        assertTrue(new XposedConfigState.ModuleConfig(true, null).scope.isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> new XposedConfigState.ModuleConfig(true, Arrays.asList((String) null)));
        assertThrows(IllegalArgumentException.class, () -> XposedConfigState.requirePackage(null));
        assertThrows(IOException.class, () -> XposedConfigState.decode(null));
        assertFalse(XposedConfigState.isPackage(null));
        assertTrue(XposedConfigState.parseLegacy(null).isEmpty());
        assertThrows(NullPointerException.class, () -> XposedConfigState.empty().migrateLegacy(null));
        var migrated = XposedConfigState.empty().migrateLegacy(List.of());
        assertSame(migrated, migrated.migrateLegacy(null));
    }

    @Test public void mapsScopesAndPendingSetsRemainImmutableAndDetached() {
        var input = new ArrayList<>(List.of("com.test.first"));
        var state = XposedConfigState.empty().migrateLegacy(List.of("com.test.pending"))
                .withModule(0, "com.test.module", true, input);
        input.clear();
        var module = state.modules(0).get("com.test.module");
        assertEquals(Set.of("com.test.first"), module.scope);
        assertThrows(UnsupportedOperationException.class, () -> module.scope.clear());
        assertThrows(UnsupportedOperationException.class, () -> state.modules(0).clear());
        assertThrows(UnsupportedOperationException.class, () -> state.pendingLegacy.clear());
        var next = state.withModule(1, "com.test.other", true, List.of("com.test.second"));
        assertSame(module, next.modules(0).get("com.test.module"));
        assertTrue(state.modules(1).isEmpty());
        assertNotSame(module, new XposedConfigState.ModuleConfig(true, module.scope));
    }

    @Test public void revisionsStillAdvanceForNoOpMutationsButNotRepeatedLegacyMigration() {
        var state = XposedConfigState.empty().removeUser(7).removePackage(-1, "com.test.missing", true);
        assertEquals(2L, state.revision);
        state = state.withModule(0, "com.test.module", true, null);
        assertEquals(3L, state.revision);
        assertFalse(state.modules(0).get("com.test.module").enabled);
        state = state.migrateLegacy(Arrays.asList(null, "bad", "com.test.pending"));
        assertEquals(4L, state.revision);
        assertSame(state, state.migrateLegacy(List.of("com.test.ignored")));
        assertEquals(Set.of("com.test.pending"), state.pendingLegacy);
    }

    @Test public void legacyTrimAndPackageMatchingKeepAsciiAndLengthBoundaries() {
        assertEquals(Set.of("com.test.valid"), XposedConfigState.parseLegacy(
                "\t com.test.valid \u001f\r\n\u00a0com.test.nonbreaking\u00a0\n\u2003com.test.wide\u2003"));
        assertTrue(XposedConfigState.isPackage("_fixture._app1"));
        assertTrue(XposedConfigState.isPackage("a".repeat(253) + ".b"));
        assertFalse(XposedConfigState.isPackage("a".repeat(254) + ".b"));
        assertFalse(XposedConfigState.isPackage("com.test\n"));
        assertFalse(XposedConfigState.isPackage("com.测试"));
    }

    @Test public void javaFieldsStaticsConstructorsAndCheckedExceptionsRemainAvailable() throws Exception {
        assertEquals(2 * 1024 * 1024, XposedConfigState.MAX_BYTES);
        assertTrue(Modifier.isStatic(XposedConfigState.class.getMethod("empty").getModifiers()));
        assertTrue(Modifier.isStatic(XposedConfigState.class.getMethod("decode", byte[].class).getModifiers()));
        assertEquals(IOException.class, XposedConfigState.class.getMethod("encode").getExceptionTypes()[0]);
        assertEquals(IOException.class, XposedConfigState.class.getMethod("decode", byte[].class).getExceptionTypes()[0]);
        assertTrue(Modifier.isFinal(XposedConfigState.class.getField("revision").getModifiers()));
        assertEquals(long.class, XposedConfigState.class.getField("revision").getType());
        assertEquals(boolean.class, XposedConfigState.class.getField("legacyMigrated").getType());
        assertEquals(Set.class, XposedConfigState.class.getField("pendingLegacy").getType());
        assertEquals(boolean.class, XposedConfigState.ModuleConfig.class.getField("enabled").getType());
        assertEquals(Set.class, XposedConfigState.ModuleConfig.class.getField("scope").getType());
        assertNotNull(XposedConfigState.ModuleConfig.class.getConstructor(boolean.class, Collection.class));
    }
}
