package com.nexbox.core.fake.service;

import org.junit.Test;

import static org.junit.Assert.*;

public class ConnectivityCallPolicyTest {
    private static final String GUEST = "mark.via";
    private static final String HOST = "com.nexbox.app";
    private static final int GUEST_UID = 110321;
    private static final int HOST_UID = 10420;
    private static final String[] REQUEST = {"int", "android.net.NetworkCapabilities", "int",
            "android.os.Messenger", "int", "android.os.IBinder", "int", "int",
            "java.lang.String", "java.lang.String"};

    private Object[] map(String name, String[] types, Object[] args) {
        return ConnectivityCallPolicy.rewrite(name, types, args, GUEST, GUEST_UID, 1, HOST, HOST_UID, 0);
    }

    @Test public void defaultCallbackKeepsInvalidUidAndRealCallbackTokens() {
        Object messenger = new Object();
        Object binder = new Object();
        Object[] original = {-1, null, 2, messenger, 0, binder, -1, GUEST_UID, GUEST, "guest-tag"};
        Object[] mapped = map("requestNetwork", REQUEST, original);
        assertNotSame(original, mapped);
        assertEquals(-1, mapped[0]);
        assertNull(mapped[1]);
        assertSame(messenger, mapped[3]);
        assertSame(binder, mapped[5]);
        assertEquals(GUEST_UID, mapped[7]); // Flags, never a last-UID heuristic.
        assertEquals(HOST, mapped[8]);
        assertNull(mapped[9]);
        assertEquals(GUEST, original[8]);
        assertEquals("guest-tag", original[9]);
    }

    @Test public void onlySelfUidChangesNotOtherUidsOrSentinels() {
        Object[] original = {GUEST_UID, new Object(), 1, new Object(), 5, new Object(), 7, 3, GUEST, null};
        Object[] mapped = map("requestNetwork", REQUEST, original);
        assertEquals(HOST_UID, mapped[0]);
        assertSame(original[1], mapped[1]);
        original[0] = 1000;
        assertEquals(1000, map("requestNetwork", REQUEST, original)[0]);
        original[0] = -1;
        assertEquals(-1, map("requestNetwork", REQUEST, original)[0]);
    }

    @Test public void unknownCallerPackageDoesNotBecomeHostIdentity() {
        Object[] args = {GUEST_UID, null, 2, new Object(), 0, new Object(), -1, 0, "another.package", "tag"};
        assertArrayEquals(args, map("requestNetwork", REQUEST, args));
    }

    @Test public void newerCallbackMethodFlagsRemainPayload() {
        String[] types = java.util.Arrays.copyOf(REQUEST, 11);
        types[10] = "int";
        Object[] args = {-1, null, 2, new Object(), 0, new Object(), -1, 0, GUEST, "tag", GUEST_UID};
        Object[] mapped = map("requestNetwork", types, args);
        assertEquals(HOST, mapped[8]);
        assertNull(mapped[9]);
        assertEquals(GUEST_UID, mapped[10]);
    }

    @Test public void listenAndPendingRequestsPreserveTheRealRegistrationObjects() {
        Object capabilities = new Object();
        Object messenger = new Object();
        Object binder = new Object();
        String[] listen = {"android.net.NetworkCapabilities", "android.os.Messenger", "android.os.IBinder",
                "int", "java.lang.String", "java.lang.String"};
        Object[] mapped = map("listenForNetwork", listen, new Object[]{capabilities, messenger, binder, 7, GUEST, "tag"});
        assertSame(capabilities, mapped[0]);
        assertSame(messenger, mapped[1]);
        assertSame(binder, mapped[2]);
        assertEquals(7, mapped[3]);
        assertEquals(HOST, mapped[4]);
        assertNull(mapped[5]);

        Object pending = new Object();
        String[] pendingTypes = {"android.net.NetworkCapabilities", "android.app.PendingIntent", "java.lang.String", "java.lang.String"};
        for (String method : new String[]{"pendingRequestForNetwork", "pendingListenForNetwork"}) {
            mapped = map(method, pendingTypes, new Object[]{capabilities, pending, GUEST, "tag"});
            assertSame(capabilities, mapped[0]);
            assertSame(pending, mapped[1]);
            assertEquals(HOST, mapped[2]);
            assertNull(mapped[3]);
        }
    }

    @Test public void releaseDoesNotReplaceTheRegisteredNetworkRequest() {
        Object request = new Object();
        Object[] mapped = map("releaseNetworkRequest", new String[]{"android.net.NetworkRequest"}, new Object[]{request});
        assertSame(request, mapped[0]);
    }

    @Test public void namedAndroidUserIsMappedWithoutTouchingNetworkTypeIntegers() {
        Object[] mapped = map("getDefaultNetworkCapabilitiesForUser",
                new String[]{"int", "java.lang.String", "java.lang.String"}, new Object[]{1, GUEST, "tag"});
        assertEquals(0, mapped[0]);
        assertEquals(HOST, mapped[1]);
        assertNull(mapped[2]);
        mapped = map("getNetworkInfo", new String[]{"int"}, new Object[]{GUEST_UID});
        assertEquals(GUEST_UID, mapped[0]);
    }

    @Test public void redactionDoesNotChangeTheSubjectOfAnotherAppsQuery() {
        String[] types = {"android.net.LinkProperties", "int", "java.lang.String", "java.lang.String"};
        Object[] other = {new Object(), 12345, "another.package", "tag"};
        assertArrayEquals(other, map("getRedactedLinkPropertiesForPackage", types, other));
        Object[] self = {new Object(), GUEST_UID, GUEST, "tag"};
        Object[] mapped = map("getRedactedLinkPropertiesForPackage", types, self);
        assertSame(self[0], mapped[0]);
        assertEquals(HOST_UID, mapped[1]);
        assertEquals(HOST, mapped[2]);
        assertNull(mapped[3]);
    }

    @Test public void unknownSignaturesDoNotRewriteArbitraryStrings() {
        String[] types = {"java.lang.String", "int", "java.lang.String"};
        Object[] args = {GUEST, GUEST_UID, "query-payload"};
        assertArrayEquals(args, map("vendorRequestNetwork", types, args));
        assertArrayEquals(args, map("requestNetwork", types, args));
    }
}
