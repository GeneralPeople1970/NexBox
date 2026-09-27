package com.nexbox.core.fake.service;

import java.lang.reflect.Method;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClipboardCallPolicyTest {
    private static final String HOST = "com.nexbox.app";
    private static final String GUEST = "me.neko.lotus";

    interface Legacy {
        void setPrimaryClip(Object clip, String callingPackage);
        void removePrimaryClipChangedListener(Object listener);
    }
    interface Android10 {
        Object getPrimaryClipDescription(String callingPackage, int userId);
    }
    interface Android12 {
        Object getPrimaryClipDescription(String callingPackage, String attributionTag, int userId);
        void addPrimaryClipChangedListener(Object listener, String callingPackage, String attributionTag, int userId);
        void setPrimaryClipAsPackage(Object clip, String callingPackage, String attributionTag, int userId, String sourcePackage);
    }
    interface Android14 {
        void setPrimaryClip(Object clip, String callingPackage, String attributionTag, int userId, int deviceId);
        void clearPrimaryClip(String callingPackage, String attributionTag, int userId, int deviceId);
        Object getPrimaryClip(String callingPackage, String attributionTag, int userId, int deviceId);
        Object getPrimaryClipDescription(String callingPackage, String attributionTag, int userId, int deviceId);
        boolean hasPrimaryClip(String callingPackage, String attributionTag, int userId, int deviceId);
        boolean hasClipboardText(String callingPackage, String attributionTag, int userId, int deviceId);
        String getPrimaryClipSource(String callingPackage, String attributionTag, int userId, int deviceId);
        void setPrimaryClipAsPackage(Object clip, String callingPackage, String attributionTag, int userId, int deviceId, String sourcePackage);
        void removePrimaryClipChangedListener(Object listener, String callingPackage, String attributionTag, int userId, int deviceId);
        void vendorOperation(String arbitraryText, int arbitraryId);
    }

    @Test public void webViewDescriptionUsesRealHostPackageAndAndroidUser() throws Exception {
        Object[] android10 = {GUEST, 3};
        rewrite(Android10.class, "getPrimaryClipDescription", android10);
        assertArrayEquals(new Object[]{HOST, 10}, android10);

        Object[] android12 = {GUEST, "guest-attribution", 3};
        rewrite(Android12.class, "getPrimaryClipDescription", android12);
        assertArrayEquals(new Object[]{HOST, null, 10}, android12);

        Object[] android14 = {GUEST, "guest-attribution", 3, 42};
        rewrite(Android14.class, "getPrimaryClipDescription", android14);
        assertArrayEquals(new Object[]{HOST, null, 10, 42}, android14);
    }

    @Test public void clipAndSourceAttributionAreNotRewrittenAsCallingIdentity() throws Exception {
        Object clip = new Object();
        Object[] args = {clip, GUEST, "guest-attribution", 3, 42, GUEST};
        rewrite(Android14.class, "setPrimaryClipAsPackage", args);
        assertArrayEquals(new Object[]{clip, HOST, null, 10, 42, GUEST}, args);
        Object[] beforeDeviceId = {clip, GUEST, "guest-attribution", 3, GUEST};
        rewrite(Android12.class, "setPrimaryClipAsPackage", beforeDeviceId);
        assertArrayEquals(new Object[]{clip, HOST, null, 10, GUEST}, beforeDeviceId);
        Object[] legacy = {clip, GUEST};
        rewrite(Legacy.class, "setPrimaryClip", legacy);
        assertArrayEquals(new Object[]{clip, HOST}, legacy);
    }

    @Test public void listenerIdentityAndDeviceIdSurviveRegisterAndRemove() throws Exception {
        Object listener = new Object();
        Object[] add = {listener, GUEST, "guest-attribution", 3};
        rewrite(Android12.class, "addPrimaryClipChangedListener", add);
        assertArrayEquals(new Object[]{listener, HOST, null, 10}, add);
        Object[] remove = {listener, GUEST, "guest-attribution", 3, 42};
        rewrite(Android14.class, "removePrimaryClipChangedListener", remove);
        assertArrayEquals(new Object[]{listener, HOST, null, 10, 42}, remove);
        Object[] legacy = {listener};
        rewrite(Legacy.class, "removePrimaryClipChangedListener", legacy);
        assertSame(listener, legacy[0]);
    }

    @Test public void unknownMethodArgumentsRemainUntouched() throws Exception {
        Object[] args = {GUEST, 3};
        rewrite(Android14.class, "vendorOperation", args);
        assertArrayEquals(new Object[]{GUEST, 3}, args);
    }

    @Test public void allRegularReadAndClearMethodsUseTheSameCallingIdentity() throws Exception {
        for (String name : new String[]{"getPrimaryClip", "getPrimaryClipDescription", "hasPrimaryClip",
                "hasClipboardText", "getPrimaryClipSource", "clearPrimaryClip"}) {
            Object[] args = {GUEST, "guest-attribution", 3, 42};
            rewrite(Android14.class, name, args);
            assertArrayEquals(new Object[]{HOST, null, 10, 42}, args);
        }
        Object clip = new Object();
        Object[] set = {clip, GUEST, "guest-attribution", 3, 42};
        rewrite(Android14.class, "setPrimaryClip", set);
        assertArrayEquals(new Object[]{clip, HOST, null, 10, 42}, set);
    }

    private void rewrite(Class<?> api, String name, Object[] args) throws Exception {
        for (Method method : api.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                ClipboardCallPolicy.rewrite(method, args, HOST, 10);
                return;
            }
        }
        throw new AssertionError("No method " + name);
    }
}
