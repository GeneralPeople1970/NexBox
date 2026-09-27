package com.nexbox.app.view.spoof

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import com.nexbox.core.fake.device.DeviceIdentifierGenerator
import com.nexbox.core.fake.device.DeviceSpoofProfile
import com.nexbox.core.fake.device.SimProfile

/** Pure draft operations: never write a real user profile. */
@RunWith(AndroidJUnit4::class)
class DeviceProfileDraftTest {
    @Test fun recreationRetainsIncompleteInputAndEveryGeneratedValue() {
        val edited = fixture().copy(androidId = "12", imei = "")
        val restored = DeviceProfileDraft.restore(edited.values())
        assertTrue(edited.sameValues(restored))
        assertEquals("12", restored.androidId)
        assertEquals("", restored.imei)
        assertNotNull(restored.validationError())
    }

    @Test fun simChangesParticipateInUnsavedComparison() {
        val saved = fixture()
        assertTrue(saved.sameValues(DeviceProfileDraft.restore(saved.values())))
        assertFalse(saved.withSim(SimProfile.randomized()).sameValues(saved))
        assertTrue(saved.sameValues(saved))
    }

    @Test fun restoringLegacyDraftIgnoresItsFormerEsimSwitch() {
        val saved = fixture()
        val legacy = saved.values().toMutableList().apply { add(14, "true") }
        assertTrue(saved.sameValues(DeviceProfileDraft.restore(legacy)))
    }

    @Test fun recreationKeepsAnIncompleteSimPhoneWithoutMakingItAnActiveProfile() {
        val saved = fixture()
        val card = saved.base.simProfile.cards.first()
        val edited = saved.withSim(saved.base.simProfile.withCard(card.withPhoneNumber("+")))
        val restored = DeviceProfileDraft.restore(edited.values())

        assertTrue(edited.sameValues(restored))
        assertEquals("+", restored.base.simProfile.cards.first().phoneNumber)
        assertNotNull(restored.validationError())
        // Persisted/runtime JSON retains the existing fail-closed validation boundary.
        val runtime = SimProfile.fromJson(edited.base.simProfile.toJson())
        assertTrue(runtime.enabled)
        assertTrue(runtime.cards.isEmpty())
    }

    @Test fun saveKeepsTheCompleteSelectedBuildAndEditedIdentifiers() {
        val draft = fixture().copy(serial = "UPDATED123", androidId = "fedcba9876543210")
        assertNull(draft.validationError())
        val result = draft.toProfile(0)
        assertEquals(draft.base.fingerprint, result.fingerprint)
        assertEquals(draft.base.product, result.product)
        assertEquals("UPDATED123", result.serial)
        assertEquals("fedcba9876543210", result.androidId)
        assertEquals(draft.base.simProfile.toJson(), result.simProfile.toJson())
    }

    private fun fixture() = DeviceProfileDraft(DeviceSpoofProfile(
        "Fixture", "fixture", "Model", "device", "product", "fixture/product/device:14/TEST/1:user/release-keys",
        "ABCDEF123456", "1234567890abcdef", DeviceIdentifierGenerator.stableImei("draft"),
        "02:12:34:56:78:9A", "12345678-1234-4234-8234-123456789abc",
        "catalog:fixture", DeviceSpoofProfile.MODE_TEMPLATE, SimProfile.randomized()))
}
