package com.nexbox.core.fake.service;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** Pure contracts: no Android Binder calls, no permission changes and no device access. */
public class PermissionCheckPolicyTest {
    private static final String STRING = "java.lang.String";
    private static final PermissionCheckPolicy.Identity IDENTITY = new PermissionCheckPolicy.Identity(
            "com.nexbox.probe", 110007, 1, "com.nexbox.app", 10420, 0, 23704);

    @Test public void android15SelfCheckMapsTheThirdArgumentNotTheLastDeviceId() {
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.ACTIVITY,
                "checkPermissionForDevice", new String[]{STRING, "int", "int", "int"});
        Object[] original = {"android.permission.INTERNET", 23704, 110007, 17};
        assertTrue(PermissionCheckPolicy.isCurrentGuest(layout, original, IDENTITY));
        Object[] mapped = PermissionCheckPolicy.mapCurrentGuest(layout, original, IDENTITY);
        assertNotSame(original, mapped);
        assertEquals(110007, original[2]);
        assertEquals(10420, mapped[2]);
        assertEquals(23704, mapped[1]);
        assertEquals(17, mapped[3]);
        assertEquals("android.permission.INTERNET", mapped[0]);
    }

    @Test public void theLegacyActivityCheckKeepsPidIncludingTheUnknownPidSentinel() {
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.ACTIVITY,
                "checkPermission", new String[]{STRING, "int", "int"});
        Object[] original = {"android.permission.WAKE_LOCK", -1, 110007};
        Object[] mapped = PermissionCheckPolicy.mapCurrentGuest(layout, original, IDENTITY);
        assertEquals(-1, mapped[1]);
        assertEquals(10420, mapped[2]);
    }

    @Test public void otherUidPidAndNegativeTargetUidAreNotAssumedToBeTheGuest() {
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.ACTIVITY,
                "checkPermissionForDevice", new String[]{STRING, "int", "int", "int"});
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{"android.permission.INTERNET", 23704, 22002, 0}, IDENTITY));
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{"android.permission.INTERNET", 55555, 110007, 0}, IDENTITY));
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{"android.permission.INTERNET", 23704, -1, 0}, IDENTITY));
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{"android.permission.INTERNET", -1, 10420, 0}, IDENTITY));
    }

    @Test public void realHostUidIsGuestSelfOnlyWithTheCurrentPid() {
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.ACTIVITY,
                "checkPermissionForDevice", new String[]{STRING, "int", "int", "int"});
        Object[] original = {"android.permission.INTERNET", 23704, 10420, 110007};
        assertTrue(PermissionCheckPolicy.isCurrentGuest(layout, original, IDENTITY));
        Object[] mapped = PermissionCheckPolicy.mapCurrentGuest(layout, original, IDENTITY);
        assertEquals(10420, mapped[2]);
        assertEquals(110007, mapped[3]); // Even a device ID equal to the guest UID is payload.
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{"android.permission.INTERNET", 55555, 10420, 110007}, IDENTITY));
    }

    @Test public void missingOrInvalidBoundIdentityCannotMapQueriesToRoot() {
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.ACTIVITY,
                "checkPermission", new String[]{STRING, "int", "int"});
        Object[] query = {"android.permission.INTERNET", 23704, 110007};
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout, query, null));
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout, query, new PermissionCheckPolicy.Identity(
                "com.nexbox.probe", 110007, 1, "com.nexbox.app", 0, 0, 23704)));
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout, query, new PermissionCheckPolicy.Identity(
                "com.nexbox.probe", 110007, 1, "com.nexbox.app", 10420, 0, -1)));
    }

    @Test public void permissionManagerAndPackageManagerDoNotShareStringArgumentOrder() {
        PermissionCheckPolicy.Layout current = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.PERMISSION,
                "checkPermission", new String[]{STRING, STRING, STRING, "int"});
        Object[] currentArgs = {"com.nexbox.probe", "android.permission.INTERNET", "virtual:device-42", 1};
        Object[] mapped = PermissionCheckPolicy.mapCurrentGuest(current, currentArgs, IDENTITY);
        assertEquals("com.nexbox.app", mapped[0]);
        assertEquals("android.permission.INTERNET", mapped[1]);
        assertEquals("virtual:device-42", mapped[2]);
        assertEquals(0, mapped[3]);

        PermissionCheckPolicy.Layout legacy = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.PACKAGE,
                "checkPermission", new String[]{STRING, STRING, "int"});
        mapped = PermissionCheckPolicy.mapCurrentGuest(legacy,
                new Object[]{"android.permission.INTERNET", "com.nexbox.probe", 0}, IDENTITY);
        assertEquals("android.permission.INTERNET", mapped[0]);
        assertEquals("com.nexbox.app", mapped[1]);
        assertEquals(0, mapped[2]);
    }

    @Test public void otherPackagesUsersAndUnknownPermissionServiceShapesAreUntouched() {
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.PERMISSION,
                "checkPermission", new String[]{STRING, STRING, STRING, "int"});
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{"com.example.other", "android.permission.INTERNET", "default:0", 0}, IDENTITY));
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{"com.nexbox.probe", "android.permission.INTERNET", "default:0", 9}, IDENTITY));
        assertSame(PermissionCheckPolicy.Layout.UNKNOWN, PermissionCheckPolicy.layout(
                PermissionCheckPolicy.Backend.PERMISSION, "checkPermission", new String[]{STRING, STRING, "int"}));
        assertSame(PermissionCheckPolicy.Layout.UNKNOWN, PermissionCheckPolicy.layout(
                PermissionCheckPolicy.Backend.PACKAGE, "checkSelfPermission", new String[]{STRING, STRING, "int"}));
    }

    @Test public void uidQueriesKeepTheirVersionSpecificDeviceArgumentAndOtherUids() {
        PermissionCheckPolicy.Layout layout = PermissionCheckPolicy.layout(PermissionCheckPolicy.Backend.PERMISSION,
                "checkUidPermission", new String[]{"int", STRING, "int"});
        Object[] mapped = PermissionCheckPolicy.mapCurrentGuest(layout,
                new Object[]{110007, "android.permission.ACCESS_NETWORK_STATE", 52}, IDENTITY);
        assertEquals(10420, mapped[0]);
        assertEquals(52, mapped[2]);
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{10420, "android.permission.ACCESS_NETWORK_STATE", 52}, IDENTITY));
        assertFalse(PermissionCheckPolicy.isCurrentGuest(layout,
                new Object[]{23001, "android.permission.ACCESS_NETWORK_STATE", 52}, IDENTITY));
    }

    @Test public void declaredNormalAndDangerousPermissionsBothRequireTheRealHostGrant() throws Throwable {
        Set<String> declared = new HashSet<>(Arrays.asList("android.permission.INTERNET", "android.permission.RECORD_AUDIO"));
        assertEquals(0, PermissionCheckPolicy.checkDeclared(declared, "android.permission.INTERNET", () -> 0));
        assertEquals(-1, PermissionCheckPolicy.checkDeclared(declared, "android.permission.INTERNET", () -> -1));
        assertEquals(-1, PermissionCheckPolicy.checkDeclared(declared, "android.permission.RECORD_AUDIO", () -> -1));
        assertEquals(0, PermissionCheckPolicy.checkDeclared(declared, "android.permission.RECORD_AUDIO", () -> 0));
    }

    @Test public void eachDeclaredQueryChecksTheHostExactlyOnceWithoutCachingGrants() throws Throwable {
        AtomicInteger systemQueries = new AtomicInteger();
        PermissionCheckPolicy.HostCheck changingGrant = () -> systemQueries.incrementAndGet() == 1 ? 0 : -1;
        Set<String> declared = Collections.singleton("android.permission.RECORD_AUDIO");
        assertEquals(0, PermissionCheckPolicy.checkDeclared(declared, "android.permission.RECORD_AUDIO", changingGrant));
        assertEquals(1, systemQueries.get());
        assertEquals(-1, PermissionCheckPolicy.checkDeclared(declared, "android.permission.RECORD_AUDIO", changingGrant));
        assertEquals(2, systemQueries.get());
    }

    @Test public void undeclaredOrMissingManifestNeverQueriesOrBorrowsHostPermissions() throws Throwable {
        AtomicInteger systemQueries = new AtomicInteger();
        PermissionCheckPolicy.HostCheck granted = () -> { systemQueries.incrementAndGet(); return 0; };
        assertEquals(-1, PermissionCheckPolicy.checkDeclared(Collections.emptySet(), "android.permission.INTERNET", granted));
        assertEquals(-1, PermissionCheckPolicy.checkDeclared(null, "android.permission.INTERNET", granted));
        assertEquals(-1, PermissionCheckPolicy.checkDeclared(Collections.singleton("android.permission.INTERNET"),
                "android.permission.CAMERA", granted));
        assertEquals(0, systemQueries.get());
    }

    @Test public void aSystemPermissionFailureDoesNotBecomeAGrant() {
        SecurityException expected = new SecurityException("real permission service refused");
        try {
            PermissionCheckPolicy.checkDeclared(Collections.singleton("android.permission.INTERNET"),
                    "android.permission.INTERNET", () -> { throw expected; });
            fail("The original error must propagate");
        } catch (Throwable actual) {
            assertSame(expected, actual);
        }
    }
}
