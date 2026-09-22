package com.nexbox.app.view.spoof

import android.os.Build
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.data.LifecycleFixtures
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.ui.theme.NexBoxTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager
import top.niunaijun.blackbox.fake.device.DeviceSpoofProfile
import top.niunaijun.blackbox.fake.device.DeviceCatalog
import top.niunaijun.blackbox.fake.device.DeviceIdentifierGenerator
import top.niunaijun.blackbox.fake.device.SimProfile

@RunWith(AndroidJUnit4::class)
class DeviceSpoofingTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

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

    @Test fun defaultsResetAndEsimAreIsolatedByProfileAndGeneration() {
        LifecycleFixtures().use { fixture ->
            val first = fixture.create(fixture.ids[0])
            val second = fixture.create(fixture.ids[1])
            val initial = DeviceSpoofManager.getProfile(first.id)
            assertHost(initial)
            assertFalse(DeviceSpoofManager.isEsimSpoofEnabled(first.id))
            val random = DeviceSpoofManager.generateRandomProfile().withSimProfile(SimProfile.noSim().withCount(2))
            DeviceSpoofManager.saveUserProfile(first.id, random, true)
            assertProfile(random, DeviceSpoofManager.getProfile(first.id))
            assertTrue(DeviceSpoofManager.isEsimSpoofEnabled(first.id))
            assertFalse(DeviceSpoofManager.isEsimSpoofEnabled(second.id))
            assertHost(DeviceSpoofManager.getProfile(second.id))

            // Saving unchanged real or randomized fields must retain the complete build identity.
            for (profile in listOf(initial, random)) {
                val edited = DeviceSpoofManager.editProfile(first.id, profile,
                    profile.manufacturer, profile.model, profile.androidId)
                assertProfile(profile, edited)
            }
            DeviceSpoofManager.resetToDefaults(first.id)
            assertProfile(initial, DeviceSpoofManager.getProfile(first.id))
            assertFalse(DeviceSpoofManager.isEsimSpoofEnabled(first.id))
            DeviceSpoofManager.saveUserProfile(first.id, random, true)
            UsersRepository.delete(first)
            fixture.deleted(first)
            fixture.create(first.id)
            assertHost(DeviceSpoofManager.getProfile(first.id))
            assertFalse(DeviceSpoofManager.isEsimSpoofEnabled(first.id))
        }
    }

    @Test fun randomAndSwitchAreUnsavedDraftsUntilSaveAndResetRestoresHost() {
        LifecycleFixtures().use { fixture ->
            val user = fixture.create(fixture.ids[0])
            val initial = DeviceSpoofManager.getProfile(user.id)
            val restoration = StateRestorationTester(compose)
            restoration.setContent { NexBoxTheme { DeviceSpoofingScreen(user.id) } }
            compose.onAllNodesWithText(text(R.string.device_randomize_ids)).assertCountEquals(1)
            compose.onNodeWithText(text(R.string.device_randomize_ids)).performScrollTo().performClick()
            val field = hasSetTextAction() and hasText(text(R.string.device_spoofing_android_id))
            val randomId = compose.onNode(field).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
            assertNotEquals(initial.androidId, randomId)
            val esimSwitch = compose.onNodeWithContentDescription(text(R.string.device_spoofing_esim))
            esimSwitch.performScrollTo().performClick().assertIsOn()
            assertProfile(initial, DeviceSpoofManager.getProfile(user.id))
            assertFalse(DeviceSpoofManager.isEsimSpoofEnabled(user.id))

            restoration.emulateSavedInstanceStateRestore()
            esimSwitch.assertIsOn()
            assertEquals(randomId, compose.onNode(field).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            compose.onNodeWithText(text(R.string.device_spoofing_accept_change)).performScrollTo().performClick()
            compose.runOnIdle {
                assertEquals(randomId, DeviceSpoofManager.getProfile(user.id).androidId)
                assertFalse(DeviceSpoofManager.getProfile(user.id).fingerprint.contains("NEX1.1"))
                assertTrue(DeviceSpoofManager.isEsimSpoofEnabled(user.id))
            }
            compose.onNodeWithText(text(R.string.device_spoofing_reset_to_default)).performScrollTo().performClick()
            esimSwitch.assertIsOff()
            assertProfile(initial, DeviceSpoofManager.getProfile(user.id))
            assertFalse(DeviceSpoofManager.isEsimSpoofEnabled(user.id))
        }
    }

    private fun assertHost(profile: DeviceSpoofProfile) {
        assertEquals(Build.MANUFACTURER, profile.manufacturer)
        assertEquals(Build.BRAND, profile.brand)
        assertEquals(Build.MODEL, profile.model)
        assertEquals(Build.DEVICE, profile.device)
        assertEquals(Build.PRODUCT, profile.product)
        assertEquals(Build.FINGERPRINT, profile.fingerprint)
    }

    private fun assertProfile(expected: DeviceSpoofProfile, actual: DeviceSpoofProfile) {
        fun values(p: DeviceSpoofProfile) = listOf(p.manufacturer, p.brand, p.model, p.device,
            p.product, p.fingerprint, p.serial, p.androidId, p.imei, p.macAddress, p.oaid,
            p.catalogId, p.buildMode, p.simProfile.toJson())
        assertEquals(values(expected), values(actual))
    }
}
