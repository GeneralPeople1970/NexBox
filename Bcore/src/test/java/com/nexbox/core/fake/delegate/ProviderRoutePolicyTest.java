package com.nexbox.core.fake.delegate;

import org.junit.Test;
import static org.junit.Assert.*;

public class ProviderRoutePolicyTest {
    @Test public void sharedMediaUsesOnlyTheExactContainerProvider() {
        assertTrue(ProviderRoutePolicy.isContainerAuthority(
                "com.nexbox.app.nexbox.MediaProvider", "com.nexbox.app", 50));
        assertFalse(ProviderRoutePolicy.isContainerAuthority(
                "other.nexbox.MediaProvider", "com.nexbox.app", 50));
        assertFalse(ProviderRoutePolicy.isContainerAuthority(
                "com.nexbox.app.nexbox.MediaProvider.extra", "com.nexbox.app", 50));
    }

    @Test public void clonedGoogleProvidersUseTheGuestBeforeAnyHostFallback() {
        for (String authority : new String[]{"com.google.android.gms.chimera",
                "com.google.android.gsf.gservices", "com.android.vending.example.provider"}) {
            assertEquals(ProviderRoutePolicy.Route.GUEST,
                    ProviderRoutePolicy.choose(authority, true, true, true));
        }
    }

    @Test public void missingGoogleProviderDoesNotAuthorizeItsPrivateHostCounterpart() {
        assertEquals(ProviderRoutePolicy.Route.UNAVAILABLE,
                ProviderRoutePolicy.choose("com.android.vending.example.private", false, false, true));
        assertEquals(ProviderRoutePolicy.Route.UNAVAILABLE,
                ProviderRoutePolicy.choose("other.com.google.android.gms.provider", false, false, true));
    }

    @Test public void reservedSystemProvidersKeepTheirExplicitRouting() {
        for (String authority : new String[]{"settings", "media", "telephony",
                "com.google.android.setupwizard.partner"}) {
            assertEquals(ProviderRoutePolicy.Route.SYSTEM,
                    ProviderRoutePolicy.choose(authority, true, false, false));
        }
        assertFalse(ProviderRoutePolicy.isReservedSystemAuthority("settings.fake"));
        assertFalse(ProviderRoutePolicy.isReservedSystemAuthority(
                "com.google.android.setupwizard.partner.private"));
    }

    @Test public void hostFallbackRequiresBothAnOpenPackageAndItsOptInPolicy() {
        assertEquals(ProviderRoutePolicy.Route.SYSTEM,
                ProviderRoutePolicy.choose("host.provider", false, true, true));
        assertEquals(ProviderRoutePolicy.Route.UNAVAILABLE,
                ProviderRoutePolicy.choose("host.provider", false, true, false));
        assertEquals(ProviderRoutePolicy.Route.GUEST,
                ProviderRoutePolicy.choose("host.provider", true, true, false));
    }

    @Test public void samsungAccountPolicyIsLimitedToTheExistingCallerAndProviderPair() {
        String authority = "com.samsung.android.samsungaccount.accountmanagerprovider";
        assertTrue(ProviderRoutePolicy.requiresSamsungAccountOptIn(
                "com.sec.android.app.shealth", authority, "com.osp.app.signin"));
        assertFalse(ProviderRoutePolicy.requiresSamsungAccountOptIn(
                "another.app", authority, "com.osp.app.signin"));
        assertFalse(ProviderRoutePolicy.requiresSamsungAccountOptIn(
                "com.sec.android.app.shealth", "other.provider", "com.osp.app.signin"));
    }

    @Test public void aProxySubstringCannotOpenAnUnrelatedHostProvider() {
        assertTrue(ProviderRoutePolicy.isContainerAuthority("com.nexbox.app.proxy_content_provider_0",
                "com.nexbox.app", 50));
        assertFalse(ProviderRoutePolicy.isContainerAuthority("other.proxy_content_provider_0",
                "com.nexbox.app", 50));
        assertFalse(ProviderRoutePolicy.isContainerAuthority("com.nexbox.app.proxy_content_provider_50",
                "com.nexbox.app", 50));
        assertFalse(ProviderRoutePolicy.isContainerAuthority("com.nexbox.app.proxy_content_provider_1.more",
                "com.nexbox.app", 50));
    }

    @Test public void cachedGuestIdentityCannotCrossUsersOrUseAPathPrefix() {
        String expected = "/container/data/user/3/com.google.android.gms";
        assertTrue(ProviderRoutePolicy.sameDataDirectory(expected, expected));
        assertFalse(ProviderRoutePolicy.sameDataDirectory("/container/data/user/0/com.google.android.gms", expected));
        assertFalse(ProviderRoutePolicy.sameDataDirectory(expected + ".other", expected));
        assertFalse(ProviderRoutePolicy.sameDataDirectory(null, expected));
    }
}
