package com.nexbox.core.fake.device;

import org.junit.Test;
import static org.junit.Assert.*;

public class RandomizedSimProfileTest {
    @Test public void completeRandomizationKeepsOperatorsSlotsAndDefaultsConsistent() {
        for (int sample = 0; sample < 100; sample++) {
            SimProfile profile = SimProfile.randomized();
            assertTrue(profile.enabled);
            assertTrue(profile.cards.size() == 1 || profile.cards.size() == 2);
            assertNull(profile.validationError());
            assertNotNull(profile.cardForSubscription(profile.defaultVoiceSubId));
            assertNotNull(profile.cardForSubscription(profile.defaultDataSubId));
            assertNotNull(profile.cardForSubscription(profile.defaultSmsSubId));
            for (int slot = 0; slot < profile.cards.size(); slot++) {
                SimProfile.Card card = profile.cardForSlot(slot);
                assertNotNull(card);
                assertTrue(card.imsi.startsWith(card.home.numeric()));
                assertTrue(card.phoneNumber.startsWith("+" + card.home.dialCode + " "));
                assertTrue(card.e164PhoneNumber().matches("\\+[1-9][0-9]{3,14}"));
                assertEquals(19, card.iccid.length());
                assertFalse(card.roaming);
                assertEquals(card.home.numeric(), card.network.numeric());
                if (slot > 0) assertNotEquals(profile.cards.get(0).subscriptionId, card.subscriptionId);
            }
        }
    }

    @Test public void phoneFormattingPreservesIncompleteDraftsAndCanonicalRuntimeNumber() {
        SimCarrier carrier = SimCarrier.PRESETS.get(0);
        SimProfile.Card card = new SimProfile.Card(0, 1, carrier, carrier, false, "+8613812345678", "format");
        assertEquals("+86 13812345678", card.formattedPhoneNumber());
        assertEquals("+8613812345678", card.withPhoneNumber("+86 13812345678").e164PhoneNumber());
        assertEquals("+", card.withPhoneNumber("+").formattedPhoneNumber());
        assertEquals("+86 ", card.withPhoneNumber("+86 ").formattedPhoneNumber());
    }

    @Test public void formerRoamingSnapshotsUseTheHomeNetwork() {
        SimCarrier home = SimCarrier.PRESETS.get(0);
        SimCarrier visited = SimCarrier.PRESETS.get(3);
        SimProfile.Card card = new SimProfile.Card(0, 1, home, visited, true, "", "legacy");
        assertFalse(card.roaming);
        assertEquals(home.numeric(), card.network.numeric());
    }
}
