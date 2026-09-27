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
    @Test fun bundledCatalogGeneratesTemplateBackedProfiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = DeviceCatalog.get(context)
        assertEquals("", catalog.warning)
        assertTrue(catalog.entries.any { !it.supplementalOnly && it.template == null })
        val templates = catalog.search("", true, true).associateBy { it.id }
        assertTrue(templates.isNotEmpty())
        repeat(25) {
            val profile = DeviceSpoofManager.generateRandomProfile()
            val template = requireNotNull(templates[profile.catalogId]?.template)
            assertEquals(DeviceSpoofProfile.MODE_TEMPLATE, profile.buildMode)
            assertEquals(template.manufacturer, profile.manufacturer)
            assertEquals(template.brand, profile.brand)
            assertEquals(template.model, profile.model)
            assertEquals(template.device, profile.device)
            assertEquals(template.product, profile.product)
            assertEquals(template.fingerprint, profile.fingerprint)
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

    @Test fun fullRandomizationChangesTheModelIdentifiersAndSimWithoutSaving() {
        val original = DeviceSpoofManager.generateRandomProfile()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val templates = DeviceCatalog.get(context).search("", true, true)
        val randomized = DeviceSpoofManager.randomizeAll(original)
        if (templates.map { it.template!!.manufacturer to it.template.model }.distinct().size > 1) {
            assertNotEquals(original.manufacturer to original.model, randomized.manufacturer to randomized.model)
        }
        assertEquals(DeviceSpoofProfile.MODE_TEMPLATE, randomized.buildMode)
        assertTrue(randomized.product.isNotBlank())
        assertTrue(randomized.fingerprint.isNotBlank())
        assertNotEquals(original.androidId, randomized.androidId)
        assertNotEquals(original.serial, randomized.serial)
        assertNotEquals(original.imei, randomized.imei)
        assertNotEquals(original.macAddress, randomized.macAddress)
        assertNotEquals(original.oaid, randomized.oaid)
        assertTrue(randomized.simProfile.enabled)
        assertNull(randomized.simProfile.validationError())
    }
}
