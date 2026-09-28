package com.nexbox.core.fake.service.context.providers;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

/** Pure signature/argument mapping contracts; no Android services or provider queries are run. */
public class ProviderCallPolicyTest {
    private static final String HOST = "com.nexbox.app";
    private static final int UID = 10420;
    private static final String SOURCE = "android.content.AttributionSource";
    private static final String STRING = "java.lang.String";
    private static final String STRINGS = "[Ljava.lang.String;";
    private static final String URI = "android.net.Uri";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String CANCELLATION = "android.os.ICancellationSignal";
    private static final String CALLBACK = "android.os.RemoteCallback";

    private static final class Head {
        final String packageName;
        final int uid;
        Head(String packageName, int uid) { this.packageName = packageName; this.uid = uid; }
    }

    private static Object[] rewrite(String name, String[] types, Object... args) {
        return ProviderCallPolicy.rewrite(name, types, args, HOST, UID,
                (original, packageName, uid) -> new Head(packageName, uid));
    }

    @Test public void modernQueryCopiesOnlyTheCallingHeadAndKeepsPayloadAliases() {
        Head guest = new Head("com.android.vending", 10420);
        Object uri = new Object();
        String[] projection = {HOST, "value"};
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("android:query-arg-sql-selection", "package_name='" + HOST + "'");
        query.put("businessAttributionSource", guest);
        Object[] input = {guest, uri, projection, query, null};
        Object[] mapped = rewrite("query", new String[]{SOURCE, URI, STRINGS, BUNDLE, CANCELLATION}, input);
        assertNotSame(input, mapped);
        assertSame(guest, input[0]);
        assertNotSame(guest, mapped[0]);
        assertEquals(HOST, ((Head) mapped[0]).packageName);
        assertEquals(UID, ((Head) mapped[0]).uid);
        assertSame(uri, mapped[1]);
        assertSame(projection, mapped[2]);
        assertSame(query, mapped[3]);
        assertSame(guest, query.get("businessAttributionSource"));
        assertEquals("com.android.vending", guest.packageName);
    }

    @Test public void legacySelectionAndSortOrderAreNotCallingPackages() {
        Object uri = new Object();
        String[] projection = {"value"};
        String selection = "package_name='com.nexbox.app'";
        String[] selectionArgs = {HOST};
        String sortOrder = "com.nexbox.app DESC";
        Object[] input = {"com.android.vending", uri, projection, selection, selectionArgs, sortOrder, null};
        Object[] mapped = rewrite("query",
                new String[]{STRING, URI, STRINGS, STRING, STRINGS, STRING, CANCELLATION}, input);
        assertEquals(HOST, mapped[0]);
        assertEquals("com.android.vending", input[0]);
        assertSame(selection, mapped[3]);
        assertSame(selectionArgs, mapped[4]);
        assertSame(sortOrder, mapped[5]);
    }

    @Test public void fourArgumentLegacyCallHasNoAttributionTagOrAuthoritySlot() {
        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("package", HOST);
        Object[] mapped = rewrite("call", new String[]{STRING, STRING, STRING, BUNDLE},
                "com.android.vending", HOST, HOST + ".", extras);
        assertEquals(HOST, mapped[0]);
        assertEquals(HOST, mapped[1]);
        assertEquals(HOST + ".", mapped[2]);
        assertSame(extras, mapped[3]);
        ProviderCallPolicy.Layout layout = ProviderCallPolicy.layout("call",
                new String[]{STRING, STRING, STRING, BUNDLE});
        assertEquals(-1, layout.attributionTag);
        assertEquals(-1, layout.authority);
        assertEquals(1, layout.callMethod);
    }

    @Test public void taggedLegacyCallClearsOnlyItsDeclaredTag() {
        Object extras = new Object();
        Object[] mapped = rewrite("call",
                new String[]{STRING, STRING, STRING, STRING, STRING, BUNDLE},
                "com.android.vending", "guest-tag", "com.google.android.gsf.gservices", HOST, HOST + ".", extras);
        assertEquals(HOST, mapped[0]);
        assertNull(mapped[1]);
        assertEquals("com.google.android.gsf.gservices", mapped[2]);
        assertEquals(HOST, mapped[3]);
        assertEquals(HOST + ".", mapped[4]);
        assertSame(extras, mapped[5]);
    }

    @Test public void modernCallKeepsAuthorityRpcNameAndArgument() {
        Head guest = new Head("com.android.vending", UID);
        Object extras = new Object();
        Object[] mapped = rewrite("call", new String[]{SOURCE, STRING, STRING, STRING, BUNDLE},
                guest, "com.google.android.gsf.gservices", HOST, HOST + ".", extras);
        assertEquals("com.google.android.gsf.gservices", mapped[1]);
        assertEquals(HOST, mapped[2]);
        assertEquals(HOST + ".", mapped[3]);
        assertSame(extras, mapped[4]);
    }

    @Test public void permissionTargetUidAndModeAreBusinessArguments() {
        Object[] mapped = rewrite("checkUriPermission", new String[]{SOURCE, URI, "int", "int"},
                new Head("com.android.vending", UID), new Object(), 23001, 3);
        assertEquals(23001, mapped[2]);
        assertEquals(3, mapped[3]);
    }

    @Test public void anonymousMimeAndUnknownVendorMethodsAreUntouched() {
        Object uri = new Object();
        Object[] mime = {uri, "application/com.nexbox.app"};
        Object[] mapped = rewrite("getStreamTypes", new String[]{URI, STRING}, mime);
        assertArrayEquals(mime, mapped);
        assertNotSame(mime, mapped);

        Object[] vendor = {new Head("guest", 20001), HOST, HOST};
        assertArrayEquals(vendor, rewrite("vendorQuery", new String[]{SOURCE, STRING, STRING}, vendor));
        assertArrayEquals(vendor, rewrite("query", new String[]{SOURCE, STRING, STRING}, vendor));
    }

    @Test public void anIdentityCopyFailureIsNotConvertedIntoAForwardedOrSuccessfulCall() {
        IllegalStateException expected = new IllegalStateException("unsupported platform state");
        try {
            ProviderCallPolicy.rewrite("call", new String[]{SOURCE, STRING, STRING, STRING, BUNDLE},
                    new Object[]{new Head("guest", UID), "authority", "method", null, null}, HOST, UID,
                    (source, packageName, uid) -> { throw expected; });
            fail("The identity-copy failure must propagate");
        } catch (IllegalStateException actual) {
            assertSame(expected, actual);
        }
    }

    @Test public void allPlatformAsyncShapesUseTheAuthenticatedTransport() {
        assertTrue(ProviderCallPolicy.isOneway("getTypeAsync", new String[]{URI, CALLBACK}));
        assertTrue(ProviderCallPolicy.isLegacyGetTypeAsync("getTypeAsync", new String[]{URI, CALLBACK}));
        for (String name : new String[]{"getTypeAsync", "canonicalizeAsync", "uncanonicalizeAsync"}) {
            assertTrue(name, ProviderCallPolicy.isOneway(name, new String[]{SOURCE, URI, CALLBACK}));
            assertFalse(name, ProviderCallPolicy.isLegacyGetTypeAsync(name,
                    new String[]{SOURCE, URI, CALLBACK}));
        }
        assertTrue(ProviderCallPolicy.isOneway("getTypeAnonymousAsync", new String[]{URI, CALLBACK}));
        assertFalse(ProviderCallPolicy.isOneway("getType", new String[]{SOURCE, URI}));
        assertFalse(ProviderCallPolicy.isOneway("canonicalize", new String[]{SOURCE, URI}));
        assertFalse(ProviderCallPolicy.isOneway("vendorAsync", new String[]{SOURCE, URI, CALLBACK}));
        assertFalse(ProviderCallPolicy.isOneway("getTypeAsync", new String[]{SOURCE, STRING, CALLBACK}));
    }

    @Test public void asyncMappingPreservesTheUriAndOriginalCallbackObject() {
        for (String name : new String[]{"getTypeAsync", "canonicalizeAsync", "uncanonicalizeAsync"}) {
            Head source = new Head("previous.hop", 21001);
            Object uri = new Object();
            Object callback = new Object();
            Object[] original = {source, uri, callback};
            Object[] mapped = ProviderCallPolicy.rewriteGuest(name,
                    new String[]{SOURCE, URI, CALLBACK}, original, "current.guest", 22001,
                    (head, packageName, uid) -> new Head(packageName, uid));
            assertEquals("current.guest", ((Head) mapped[0]).packageName);
            assertEquals(22001, ((Head) mapped[0]).uid);
            assertSame(source, original[0]);
            assertSame(uri, mapped[1]);
            assertSame(callback, mapped[2]);
        }
    }

    @Test public void legacyMimeAsyncHasNoInventedIdentityField() {
        Object uri = new Object();
        Object callback = new Object();
        Object[] original = {uri, callback};
        Object[] mapped = ProviderCallPolicy.rewriteGuest("getTypeAsync",
                new String[]{URI, CALLBACK}, original, "current.guest", 22001,
                (head, packageName, uid) -> { throw new AssertionError("Legacy wire has no source"); });
        assertNotSame(original, mapped);
        assertArrayEquals(original, mapped);
    }
}
