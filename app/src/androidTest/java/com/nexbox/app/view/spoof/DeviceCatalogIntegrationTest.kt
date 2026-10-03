package com.nexbox.app.view.spoof

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import com.nexbox.core.fake.device.DeviceCatalog
import com.nexbox.core.fake.device.DeviceIdentifierGenerator
import com.nexbox.core.fake.device.DeviceSpoofManager
import com.nexbox.core.fake.device.DeviceSpoofProfile

/** Checks the bundled catalogue without installing a fixture or changing user profiles. */
@RunWith(AndroidJUnit4::class)
class DeviceCatalogIntegrationTest {
    @Test fun bundledCatalogGeneratesProfilesFromTheMainCatalog() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = DeviceCatalog.get(context)
        assertTrue(catalog.search("", false).size > 10_000)
        val candidates = catalog.search("", true).associateBy { it.id }
        assertTrue(candidates.isNotEmpty())
        repeat(25) {
            val profile = DeviceSpoofManager.generateRandomProfile()
            val candidate = requireNotNull(candidates[profile.catalogId])
            assertEquals(DeviceSpoofProfile.MODE_BASIC, profile.buildMode)
            assertEquals(candidate.manufacturer, profile.manufacturer)
            assertEquals(candidate.brand, profile.brand)
            assertEquals(candidate.modelName, profile.model)
            assertEquals(candidate.device, profile.device)
            assertEquals("", profile.product)
            assertEquals("", profile.fingerprint)
            assertTrue(DeviceIdentifierGenerator.isValidAndroidId(profile.androidId))
            assertTrue(DeviceIdentifierGenerator.isValidSerial(profile.serial))
            assertTrue(DeviceIdentifierGenerator.isValidImei(profile.imei))
            assertTrue(DeviceIdentifierGenerator.isValidMac(profile.macAddress))
            assertTrue(DeviceIdentifierGenerator.isValidOaid(profile.oaid))
            assertProfile(profile, DeviceSpoofManager.editProfile(0, profile,
                profile.manufacturer, profile.model, profile.androidId.uppercase(java.util.Locale.ROOT)))
        }
    }

    private fun assertProfile(expected: DeviceSpoofProfile, actual: DeviceSpoofProfile) {
        fun values(p: DeviceSpoofProfile) = listOf(p.manufacturer, p.brand, p.model, p.device,
            p.product, p.fingerprint, p.serial, p.androidId, p.imei, p.macAddress, p.oaid,
            p.catalogId, p.buildMode, p.simProfile.toJson())
        assertEquals(values(expected), values(actual))
    }

    @Test fun fullRandomizationChangesTheModelAndIdentifiersButPreservesSimWithoutSaving() {
        val original = DeviceSpoofManager.generateRandomProfile()
            .withSimProfile(com.nexbox.core.fake.device.SimProfile.randomized())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val candidates = DeviceCatalog.get(context).search("", true)
        val randomized = DeviceSpoofManager.randomizeAll(original)
        if (candidates.map { it.manufacturer to it.modelName }.distinct().size > 1) {
            assertNotEquals(original.manufacturer to original.model, randomized.manufacturer to randomized.model)
        }
        assertEquals(DeviceSpoofProfile.MODE_BASIC, randomized.buildMode)
        assertTrue(randomized.product.isBlank())
        assertTrue(randomized.fingerprint.isBlank())
        assertNotEquals(original.androidId, randomized.androidId)
        assertNotEquals(original.serial, randomized.serial)
        assertNotEquals(original.imei, randomized.imei)
        assertNotEquals(original.macAddress, randomized.macAddress)
        assertNotEquals(original.oaid, randomized.oaid)
        assertEquals(original.simProfile.toJson(), randomized.simProfile.toJson())
        assertNull(randomized.simProfile.validationError())
    }
}
