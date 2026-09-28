package com.nexbox.core.utils;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/** Scope-only contracts; the Binder authentication boundary needs a real multi-process device. */
public class GuestProviderIdentityTest {
    @Test public void nestedCallsRestoreThePreviousUidEvenWhenDispatchFails() {
        assertEquals(-1, GuestProviderIdentity.getUid());
        try (GuestProviderIdentity outer = GuestProviderIdentity.enter(21001)) {
            assertEquals(21001, GuestProviderIdentity.getUid());
            try {
                try (GuestProviderIdentity inner = GuestProviderIdentity.enter(22001)) {
                    assertEquals(22001, GuestProviderIdentity.getUid());
                    throw new IllegalStateException("provider failure");
                }
            } catch (IllegalStateException expected) {
                assertEquals(21001, GuestProviderIdentity.getUid());
            }
        }
        assertEquals(-1, GuestProviderIdentity.getUid());
    }

    @Test public void asyncWorkDoesNotInheritTheIncomingTransactionsUid() throws InterruptedException {
        AtomicInteger otherThreadUid = new AtomicInteger();
        try (GuestProviderIdentity ignored = GuestProviderIdentity.enter(21001)) {
            Thread worker = new Thread(() -> otherThreadUid.set(GuestProviderIdentity.getUid()));
            worker.start();
            worker.join();
            assertEquals(-1, otherThreadUid.get());
            assertEquals(21001, GuestProviderIdentity.getUid());
        }
        assertEquals(-1, GuestProviderIdentity.getUid());
    }

    @Test public void unknownUidCannotEstablishAScope() {
        try {
            GuestProviderIdentity.enter(-1);
            fail("An authenticated caller must have a UID");
        } catch (IllegalArgumentException expected) {
            assertEquals(-1, GuestProviderIdentity.getUid());
        }
    }
}
