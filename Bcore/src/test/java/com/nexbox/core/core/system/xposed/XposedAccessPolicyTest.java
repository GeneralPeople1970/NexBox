package com.nexbox.core.core.system.xposed;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class XposedAccessPolicyTest {
    private static final String HOST = "com.nexbox.app";
    private static final int HOST_UID = 10234;
    private static final int PID = 2345;

    @Test public void mainProcessIsAllowedWithoutProcfsOrDebuggableState() {
        assertTrue(allowed(PID, HOST_UID, HOST, false));
    }

    @Test public void hostSubprocessesAreNotManagers() {
        assertFalse(allowed(PID, HOST_UID, HOST + ":nexbox_core", false));
        assertFalse(allowed(PID, HOST_UID, HOST + ":p0", false));
        assertFalse(allowed(PID, HOST_UID, HOST + ":worker", false));
    }

    @Test public void registeredGuestCannotSpoofTheHostName() {
        assertFalse(allowed(PID, HOST_UID, HOST, true));
    }

    @Test public void stalePidOrDifferentUidCannotMatchTheManager() {
        assertFalse(allowed(PID + 1, HOST_UID, HOST, false));
        assertFalse(allowed(PID, HOST_UID + 1, HOST, false));
        assertFalse(XposedAccessPolicy.canManage(PID, HOST_UID + 1, HOST_UID,
                PID, HOST_UID, HOST, HOST, false));
    }

    @Test public void missingSystemIdentityFailsClosed() {
        assertFalse(allowed(-1, -1, null, false));
        assertFalse(allowed(PID, HOST_UID, null, false));
        assertFalse(XposedAccessPolicy.canManage(0, HOST_UID, HOST_UID,
                0, HOST_UID, HOST, HOST, false));
    }

    @Test public void suffixedDiagnosticApplicationUsesItsOwnExactIdentity() {
        String testHost = HOST + ".logtest";
        assertTrue(XposedAccessPolicy.canManage(PID, HOST_UID, HOST_UID,
                PID, HOST_UID, testHost, testHost, false));
        assertFalse(XposedAccessPolicy.canManage(PID, HOST_UID, HOST_UID,
                PID, HOST_UID, HOST, testHost, false));
    }

    private static boolean allowed(int processPid, int processUid, String name, boolean guest) {
        return XposedAccessPolicy.canManage(PID, HOST_UID, HOST_UID,
                processPid, processUid, name, HOST, guest);
    }
}
