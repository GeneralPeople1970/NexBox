package com.nexbox.core.core.system.am;

import org.junit.Test;

import static org.junit.Assert.*;

public class PendingLaunchPolicyTest {
    @Test public void recycledUserIdDoesNotAuthorizeAnOldPendingLaunch() {
        Object space = new Object();
        assertTrue(PendingLaunchPolicy.isCurrentSpace(100L, 100L, space, space));
        assertFalse(PendingLaunchPolicy.isCurrentSpace(100L, 101L, space, space));
        assertFalse(PendingLaunchPolicy.isCurrentSpace(0L, 0L, space, space));
    }

    @Test public void replacedOrRemovedSpaceRejectsTheCapturedLaunch() {
        Object oldSpace = new Object();
        assertFalse(PendingLaunchPolicy.isCurrentSpace(100L, 100L, oldSpace, new Object()));
        assertFalse(PendingLaunchPolicy.isCurrentSpace(100L, 100L, oldSpace, null));
        assertFalse(PendingLaunchPolicy.isCurrentSpace(100L, 100L, null, null));
    }

    @Test public void deadOrReplacedPreparedProcessCannotTriggerAFallbackLaunch() {
        Object prepared = new Object();
        assertTrue(PendingLaunchPolicy.isCurrentProcess(1, 100L, 1, 100L, prepared, prepared, true));
        assertFalse(PendingLaunchPolicy.isCurrentProcess(1, 100L, 1, 100L, prepared, prepared, false));
        assertFalse(PendingLaunchPolicy.isCurrentProcess(1, 100L, 1, 100L, prepared, new Object(), true));
        assertFalse(PendingLaunchPolicy.isCurrentProcess(1, 100L, 1, 100L, prepared, null, true));
        assertFalse(PendingLaunchPolicy.isCurrentProcess(1, 100L, 1, 100L, null, null, true));
    }

    @Test public void identicalProcessHandleDoesNotOverrideTheCapturedUserGeneration() {
        Object process = new Object();
        assertFalse(PendingLaunchPolicy.isCurrentProcess(1, 100L, 1, 101L, process, process, true));
        assertFalse(PendingLaunchPolicy.isCurrentProcess(1, 100L, 2, 100L, process, process, true));
    }
}
