package com.nexbox.core.fake.service.context;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static com.nexbox.core.fake.service.context.ContentObserverRouting.Destination.*;
import static org.junit.Assert.*;

public class ContentObserverRoutingTest {
    private static final String HOST = "test.nexbox.host";
    private static final String DIAGNOSTIC_AUTHORITY = HOST + ".diagnostics";
    private static final String PRIVATE_MEDIA = HOST + ".nexbox.MediaProvider";

    private ContentObserverRouting.Destination route(String scheme, String authority) {
        return ContentObserverRouting.destination(scheme, authority, HOST, "media", PRIVATE_MEDIA);
    }

    @Test public void onlyTheExactHostDiagnosticAuthorityIsForwardedUnchanged() {
        assertEquals(ContentObserverRouting.Destination.DIAGNOSTICS, route("content", DIAGNOSTIC_AUTHORITY));
        for (String authority : new String[] {
                "guest.diagnostics", "evil." + DIAGNOSTIC_AUTHORITY, DIAGNOSTIC_AUTHORITY + ".evil",
                DIAGNOSTIC_AUTHORITY + ":80", "10@" + DIAGNOSTIC_AUTHORITY, HOST, HOST + ".diagnostics2"
        }) {
            assertEquals(authority, BLOCKED, route("content", authority));
        }
    }

    @Test public void diagnosticForwardingRequiresContentSchemeAndAnInitializedHostIdentity() {
        assertEquals(BLOCKED, route("file", DIAGNOSTIC_AUTHORITY));
        assertEquals(BLOCKED, route("https", DIAGNOSTIC_AUTHORITY));
        assertEquals(BLOCKED, route(null, DIAGNOSTIC_AUTHORITY));
        assertEquals(BLOCKED, route("content", null));
        assertEquals(BLOCKED, ContentObserverRouting.destination("content", "null.diagnostics",
                null, "media", PRIVATE_MEDIA));
        assertEquals(BLOCKED, ContentObserverRouting.destination("content", ".diagnostics",
                "", "media", PRIVATE_MEDIA));
    }

    @Test public void mediaStillUsesPrivateRoutingAndOtherGuestProvidersRemainBlocked() {
        assertEquals(MEDIA, route("content", "media"));
        assertEquals(MEDIA, route("content", PRIVATE_MEDIA));
        assertEquals(BLOCKED, route("content", "com.android.contacts"));
        assertEquals(BLOCKED, route("content", "guest.files"));
        assertEquals(BLOCKED, route("content", HOST + ".other"));
    }

    @Test public void hostPackageChangesDoNotKeepTheOldDiagnosticAuthorityAllowed() {
        assertEquals(BLOCKED, ContentObserverRouting.destination("content", DIAGNOSTIC_AUTHORITY,
                HOST + ".debug", "media", PRIVATE_MEDIA));
        assertEquals(ContentObserverRouting.Destination.DIAGNOSTICS,
                ContentObserverRouting.destination("content", HOST + ".debug.diagnostics",
                        HOST + ".debug", "media", PRIVATE_MEDIA));
    }

    @Test public void aDisabledRelayCanReceiveTheNotificationThatEnablesItWithoutPolling() {
        // Contract harness: routing is independent of the guest's current recording state.
        // Android/Binder delivery itself is intentionally not emulated by these JVM tests.
        boolean[] hostEnabled = {false};
        boolean[] guestEnabled = {false};
        int[] refreshes = {0};
        Map<String, Runnable> observers = new HashMap<>();
        if (route("content", DIAGNOSTIC_AUTHORITY) == ContentObserverRouting.Destination.DIAGNOSTICS) {
            observers.put(DIAGNOSTIC_AUTHORITY, () -> {
                guestEnabled[0] = hostEnabled[0];
                refreshes[0]++;
            });
        }
        assertFalse(guestEnabled[0]);
        hostEnabled[0] = true;
        if (route("content", DIAGNOSTIC_AUTHORITY) == ContentObserverRouting.Destination.DIAGNOSTICS) {
            Runnable observer = observers.get(DIAGNOSTIC_AUTHORITY);
            if (observer != null) observer.run();
        }
        assertTrue(guestEnabled[0]);
        assertEquals(1, refreshes[0]);
        assertEquals(BLOCKED, route("content", "another.guest.diagnostics"));
    }
}
