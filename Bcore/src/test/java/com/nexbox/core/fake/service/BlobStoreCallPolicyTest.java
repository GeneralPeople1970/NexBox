package com.nexbox.core.fake.service;

import org.junit.Test;

import static org.junit.Assert.*;

public class BlobStoreCallPolicyTest {
    private static final String GUEST = "com.google.android.apps.translate";
    private static final String HOST = "com.nexbox.app";
    private static final String STRING = "java.lang.String";
    private static final String HANDLE = "android.app.blob.BlobHandle";
    private static final String[] ACQUIRE = {HANDLE, "int", "java.lang.CharSequence", "long", STRING};

    private Object[] map(String method, String[] types, Object[] args) {
        return BlobStoreCallPolicy.rewrite(method, types, args, GUEST, HOST, resourceId -> {
            throw new AssertionError("Unexpected resource lookup: " + resourceId);
        });
    }

    @Test public void leaseQueriesAndBulkReleaseMapOnlyTheCallingPackage() {
        for (String method : new String[]{"getLeasedBlobs", "getRemainingLeaseQuotaBytes", "releaseAllLeases"}) {
            Object[] original = {GUEST};
            Object[] mapped = map(method, new String[]{STRING}, original);
            assertNotSame(original, mapped);
            assertArrayEquals(new Object[]{HOST}, mapped);
            assertEquals(GUEST, original[0]);
        }
    }

    @Test public void blobOperationsKeepTheExactBlobHandle() {
        Object handle = new Object();
        for (String method : new String[]{"createSession", "openBlob", "releaseLease", "getLeaseInfo"}) {
            Object[] original = {handle, GUEST};
            Object[] mapped = map(method, new String[]{HANDLE, STRING}, original);
            assertSame(handle, mapped[0]);
            assertEquals(HOST, mapped[1]);
            assertEquals(GUEST, original[1]);
        }
    }

    @Test public void sessionIdsAreNotUids() {
        for (String method : new String[]{"openSession", "abandonSession"}) {
            Object[] original = {10442L, GUEST};
            Object[] mapped = map(method, new String[]{"long", STRING}, original);
            assertEquals(10442L, mapped[0]);
            assertEquals(HOST, mapped[1]);
        }
    }

    @Test public void textDescriptionAndExpiryRemainPayloadEvenWhenTheyResembleIdentity() {
        Object handle = new Object();
        Object[] original = {handle, -1, GUEST, 10442L, GUEST};
        Object[] mapped = map("acquireLease", ACQUIRE, original);
        assertSame(handle, mapped[0]);
        assertEquals(-1, mapped[1]);
        assertEquals(GUEST, mapped[2]);
        assertEquals(10442L, mapped[3]);
        assertEquals(HOST, mapped[4]);
        assertEquals(GUEST, original[4]);
    }

    @Test public void guestResourceDescriptionIsResolvedBeforeChangingItsResourceNamespace() {
        Object handle = new Object();
        int resourceId = 0x7f120123;
        Object[] original = {handle, resourceId, null, 123456L, GUEST};
        Object[] mapped = BlobStoreCallPolicy.rewrite("acquireLease", ACQUIRE, original, GUEST, HOST, id -> {
            assertEquals(resourceId, id);
            return "Offline language model";
        });
        assertEquals(-1, mapped[1]);
        assertEquals("Offline language model", mapped[2]);
        assertEquals(123456L, mapped[3]);
        assertEquals(HOST, mapped[4]);
        assertEquals(resourceId, original[1]);
        assertNull(original[2]);
    }

    @Test public void resourceFailuresAreNotReportedAsSuccessfulLeases() {
        RuntimeException failure = new IllegalArgumentException("Missing resource");
        try {
            BlobStoreCallPolicy.rewrite("acquireLease", ACQUIRE,
                    new Object[]{new Object(), 0x7f120123, null, 0L, GUEST}, GUEST, HOST,
                    id -> { throw failure; });
            fail("Resource failure must escape");
        } catch (RuntimeException actual) {
            assertSame(failure, actual);
        }
    }

    @Test public void foreignPackagesAndHostCallsDoNotBecomeGuestRequests() {
        for (String caller : new String[]{HOST, "another.package", null}) {
            Object[] original = {caller};
            assertSame(original, map("getLeasedBlobs", new String[]{STRING}, original));
        }
        Object[] original = {GUEST};
        assertSame(original, BlobStoreCallPolicy.rewrite("getLeasedBlobs", new String[]{STRING},
                original, null, HOST, null));
    }

    @Test public void administrativeAndSessionAccessTargetArgumentsAreNotCallingIdentity() {
        Object[] user = {10442};
        assertSame(user, map("queryBlobsForUser", new String[]{"int"}, user));
        Object[] blob = {10442L};
        assertSame(blob, map("deleteBlob", new String[]{"long"}, blob));
        Object[] target = {GUEST, new byte[]{1, 2, 3}};
        assertSame(target, map("allowPackageAccess", new String[]{STRING, "[B"}, target));
        assertSame(target, map("isPackageAccessAllowed", new String[]{STRING, "[B"}, target));
    }

    @Test public void unknownVendorSignaturesAreNotGuessed() {
        String[] types = {STRING, "int", "android.content.AttributionSource"};
        Object[] original = {GUEST, 10442, new Object()};
        assertSame(original, map("getLeasedBlobs", types, original));
        assertSame(original, map("vendorMethod", types, original));
        assertSame(original, map("getLeasedBlobs", new String[]{STRING}, original));
        assertNull(map("getLeasedBlobs", new String[]{STRING}, null));
    }
}
