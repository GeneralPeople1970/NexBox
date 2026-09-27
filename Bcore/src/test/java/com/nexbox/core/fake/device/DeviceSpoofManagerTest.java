package com.nexbox.core.fake.device;

import org.junit.Test;
import static org.junit.Assert.*;

public class DeviceSpoofManagerTest {
    @Test public void legacyProfileKeysMatchTheCompleteNumericOwner() {
        assertTrue(DeviceSpoofManager.belongsToUser("android_id_1", 1));
        assertFalse(DeviceSpoofManager.belongsToUser("android_id_11", 1));
        assertFalse(DeviceSpoofManager.belongsToUser("android_id_1", 11));
    }

    @Test public void packageSubstringsNeverIdentifyAnotherProfilesOwner() {
        String otherUser = "app_com.example._0_client_3_android_id_";
        assertFalse(DeviceSpoofManager.belongsToUser(otherUser, 0));
        assertTrue(DeviceSpoofManager.belongsToUser(otherUser, 3));
    }

    @Test public void appOwnerIsImmediatelyBeforeAKnownFieldSuffix() {
        assertTrue(DeviceSpoofManager.belongsToUser("app_com.example.client_0_manufacturer_", 0));
        assertTrue(DeviceSpoofManager.belongsToUser("app_com.example.client_0_oaid_", 0));
        assertFalse(DeviceSpoofManager.belongsToUser("app_com.example.client_10_oaid_", 0));
        assertFalse(DeviceSpoofManager.belongsToUser("app_com.example._0_unknown", 0));
        assertFalse(DeviceSpoofManager.belongsToUser(null, 0));
    }

    @Test public void legacyEsimKeyBelongsOnlyToItsUserForMigrationAndCleanup() {
        assertTrue(DeviceSpoofManager.belongsToUser("esim_enabled_1", 1));
        assertFalse(DeviceSpoofManager.belongsToUser("esim_enabled_11", 1));
    }

    @Test public void savingUneditedDraftKeepsAllPresetFields() {
        DeviceSpoofProfile preset = presetFixture();
        DeviceSpoofProfile edited = DeviceSpoofManager.editProfile(0, preset,
                preset.manufacturer, preset.model, preset.androidId.toUpperCase(java.util.Locale.US));
        assertEquals(preset.manufacturer, edited.manufacturer);
        assertEquals(preset.brand, edited.brand);
        assertEquals(preset.model, edited.model);
        assertEquals(preset.device, edited.device);
        assertEquals(preset.product, edited.product);
        assertEquals(preset.fingerprint, edited.fingerprint);
        assertEquals(preset.androidId, edited.androidId);
        assertEquals(preset.serial, edited.serial);
        assertEquals(preset.imei, edited.imei);
        assertEquals(preset.macAddress, edited.macAddress);
        assertEquals(preset.oaid, edited.oaid);
        assertEquals(preset.catalogId, edited.catalogId);
        assertEquals(preset.buildMode, edited.buildMode);
        assertSame(preset.simProfile, edited.simProfile);
    }

    @Test public void randomizedIdentifiersHaveValidFormats() {
        DeviceSpoofProfile preset = presetFixture();
        for (int sample = 0; sample < 1000; sample++) {
            DeviceSpoofProfile profile = DeviceSpoofManager.randomizeIdentifiers(preset);
            assertTrue(profile.androidId.matches("[0-9a-f]{16}"));
            assertNotEquals("0000000000000000", profile.androidId);
            assertTrue(profile.serial.matches("[0-9A-Z]{12}"));
            assertTrue(profile.macAddress.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}"));
            assertEquals(0, Integer.parseInt(profile.macAddress.substring(0, 2), 16) & 1);
            assertEquals(2, Integer.parseInt(profile.macAddress.substring(0, 2), 16) & 2);
            assertTrue(profile.imei.matches("[0-9]{15}"));
            int checksum = 0;
            for (int i = 0; i < profile.imei.length(); i++) {
                int value = profile.imei.charAt(i) - '0';
                if (i % 2 == 1) value *= 2;
                checksum += value / 10 + value % 10;
            }
            assertEquals(0, checksum % 10);
            assertNotNull(java.util.UUID.fromString(profile.oaid));
        }
    }

    @Test public void randomizingIdentifiersKeepsModelAndSim() {
        DeviceSpoofProfile preset = presetFixture();
        DeviceSpoofProfile randomized = DeviceSpoofManager.randomizeIdentifiers(preset);
        assertEquals(preset.manufacturer, randomized.manufacturer);
        assertEquals(preset.brand, randomized.brand);
        assertEquals(preset.model, randomized.model);
        assertEquals(preset.device, randomized.device);
        assertEquals(preset.product, randomized.product);
        assertEquals(preset.fingerprint, randomized.fingerprint);
        assertEquals(preset.catalogId, randomized.catalogId);
        assertEquals(preset.buildMode, randomized.buildMode);
        assertSame(preset.simProfile, randomized.simProfile);
        assertNotEquals(preset.androidId, randomized.androidId);
        assertNotEquals(preset.serial, randomized.serial);
        assertNotEquals(preset.imei, randomized.imei);
        assertNotEquals(preset.macAddress, randomized.macAddress);
        assertNotEquals(preset.oaid, randomized.oaid);
    }

    // Pure JVM tests exercise field logic without Android assets or NexBoxCore initialization.
    // DeviceCatalogIntegrationTest covers the bundled catalogue and generateRandomProfile on Android.
    private static DeviceSpoofProfile presetFixture() {
        return new DeviceSpoofProfile("FixtureMaker", "fixturebrand", "Fixture Model", "fixture_device",
                "fixture_product", "fixturebrand/fixture_product/fixture_device:14/TEST/1:user/release-keys",
                "ABCDEF123456", "1234567890abcdef", DeviceIdentifierGenerator.stableImei("fixture"),
                "02:12:34:56:78:9A", "12345678-1234-4234-8234-123456789abc",
                "catalog:fixture", DeviceSpoofProfile.MODE_TEMPLATE, SimProfile.noSim());
    }
}
