package com.nexbox.core.fake.service;

import org.junit.Test;
import static org.junit.Assert.*;

public class ServiceBindingPolicyTest {
    private static String[] named(String flags) {
        return new String[]{"android.app.IApplicationThread", "android.os.IBinder", "android.content.Intent",
                "java.lang.String", "android.app.IServiceConnection", flags, "java.lang.String",
                "java.lang.String", "int"};
    }

    @Test public void androidNamedBindingsKeepTheirCallingPackageAndInstanceSlotsSeparate() {
        ServiceBindingPolicy.Layout layout = ServiceBindingPolicy.layout("bindServiceInstance", named("long"));
        assertNotNull(layout);
        assertEquals(6, layout.instanceName);
        assertEquals(7, layout.callingPackage);
        assertEquals(8, layout.userId);
        assertTrue(layout.longFlags);
        assertNotNull(ServiceBindingPolicy.layout("bindIsolatedService", named("int")));
    }

    @Test public void ordinaryBindingHasNoInstanceSlotAndRetainsItsFlagsType() {
        String[] types = new String[]{"android.app.IApplicationThread", "android.os.IBinder", "android.content.Intent",
                "java.lang.String", "android.app.IServiceConnection", "int", "java.lang.String", "int"};
        ServiceBindingPolicy.Layout layout = ServiceBindingPolicy.layout("bindService", types);
        assertNotNull(layout);
        assertEquals(-1, layout.instanceName);
        assertEquals(6, layout.callingPackage);
        assertEquals(7, layout.userId);
        assertFalse(layout.longFlags);
        types[5] = "long";
        assertTrue(ServiceBindingPolicy.layout("bindService", types).longFlags);
    }

    @Test public void unknownLayoutsDoNotGuessAStringOrIntegerPosition() {
        String[] changed = named("long");
        changed[7] = "android.os.IBinder";
        assertNull(ServiceBindingPolicy.layout("bindServiceInstance", changed));
        assertNull(ServiceBindingPolicy.layout("bindServiceInstance", new String[]{"int", "java.lang.String"}));
        assertNull(ServiceBindingPolicy.layout("bindService", named("long")));
        assertNull(ServiceBindingPolicy.layout("bindService", (Class<?>[]) null));
    }

    @Test public void externalSystemWebViewKeepsItsInstanceName() {
        assertEquals("renderer-7", ServiceBindingPolicy.instanceForRoute("renderer-7", false));
        assertNull(ServiceBindingPolicy.instanceForRoute(null, false));
        assertNull(ServiceBindingPolicy.instanceForRoute("renderer-7", true));
    }

    @Test public void integerExternalBitIsUnsignedAndModernHighBitsAreNotTruncated() {
        assertEquals(0x80000001L, ServiceBindingPolicy.readFlags(Integer.valueOf(0x80000001)));
        long modern = (1L << 62) | (1L << 40) | 0x2001;
        assertEquals(modern, ServiceBindingPolicy.readFlags(Long.valueOf(modern)));
        assertEquals(Long.valueOf(modern), ServiceBindingPolicy.flagsArgument(modern, true));
        assertEquals(Integer.valueOf(0x80000001), ServiceBindingPolicy.flagsArgument(0x80000001L, false));
        assertTrue(ServiceBindingPolicy.isExternal(modern));
    }

    @Test public void ordinaryProxyRemovesOnlyExternalFlagsAndKeepsAllOtherFlags() {
        long flags = (1L << 62) | 0x80000000L | (1L << 40) | 0x2001;
        assertEquals((1L << 40) | 0x2001, ServiceBindingPolicy.flagsForOrdinaryProxy(flags));
    }

    @Test public void onlyTheActualContainerProxyMayLoseAnInstanceName() {
        assertTrue(ServiceBindingPolicy.isOrdinaryProxy("com.nexbox.app",
                "com.nexbox.core.proxy.ProxyService$P3", "com.nexbox.app", 50));
        assertFalse(ServiceBindingPolicy.isOrdinaryProxy("com.google.android.webview",
                "org.chromium.content.app.SandboxedProcessService0", "com.nexbox.app", 50));
        assertFalse(ServiceBindingPolicy.isOrdinaryProxy("other.app",
                "com.nexbox.core.proxy.ProxyService$P3", "com.nexbox.app", 50));
        assertFalse(ServiceBindingPolicy.isOrdinaryProxy("com.nexbox.app",
                "com.nexbox.core.proxy.ProxyService$P03", "com.nexbox.app", 50));
        assertFalse(ServiceBindingPolicy.isOrdinaryProxy("com.nexbox.app",
                "com.nexbox.core.proxy.ProxyService$P50", "com.nexbox.app", 50));
        assertFalse(ServiceBindingPolicy.isOrdinaryProxy("com.nexbox.app",
                "com.nexbox.core.proxy.ProxyService$P3.fake", "com.nexbox.app", 50));
    }
}
