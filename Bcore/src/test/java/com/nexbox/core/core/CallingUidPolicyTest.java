package com.nexbox.core.core;

import org.junit.Test;

import java.util.function.IntUnaryOperator;

import static org.junit.Assert.assertEquals;

public class CallingUidPolicyTest {
    private static final int HOST = 1010420;
    private static final int SELF_PID = 300;
    private static final int SELF_GUEST = 21001;
    private static final IntUnaryOperator NO_LOOKUP = pid -> {
        throw new AssertionError("This caller must not use the guest registry");
    };

    @Test public void unknownOnewayPidNeverGuessesAUidFromTheReceivingGuest() {
        assertEquals(HOST, resolve(HOST, 0, false, NO_LOOKUP));
        assertEquals(HOST, resolve(HOST, -1, false, NO_LOOKUP));
    }

    @Test public void realSystemCallersKeepTheirIdentity() {
        assertEquals(1000, resolve(1000, 500, false, NO_LOOKUP));
        assertEquals(23001, resolve(23001, 500, false, NO_LOOKUP));
    }

    @Test public void localCallsUseTheOutgoingRouteNotAnInheritedGuest() {
        assertEquals(SELF_GUEST, resolve(HOST, SELF_PID, false, NO_LOOKUP));
        assertEquals(HOST, resolve(HOST, SELF_PID, true, NO_LOOKUP));
    }

    @Test public void remoteGuestResolutionUsesTheActualPidAndKeepsUnknownHostCallers() {
        assertEquals(22001, resolve(HOST, 400, false, pid -> {
            assertEquals(400, pid);
            return 22001;
        }));
        assertEquals(HOST, resolve(HOST, 401, false, pid -> -1));
    }

    private static int resolve(int realUid, int callerPid, boolean system,
            IntUnaryOperator resolver) {
        return CallingUidPolicy.resolve(realUid, HOST, callerPid, SELF_PID, SELF_GUEST,
                system, resolver);
    }
}
