package com.nexbox.app.util

import com.nexbox.app.util.AppListPermission.SettingsTarget
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AppListPermissionTest {
    @Test fun unsupportedRomsNeverCheckOrRequestTheVendorPermission() {
        var checked = false
        val result = AppListPermission.inspectMiui({ false }, { checked = true; false })
        assertEquals(MiuiAppListPermission.UNSUPPORTED, result)
        assertFalse(checked)
        assertTrue(HostAppListAccess(AppListPermissionState.UNKNOWN, result).canEnumerate)
    }

    @Test fun supportedPermissionMustBeGrantedBeforeHostEnumeration() {
        listOf(false, true).forEach { granted ->
            val state = AppListPermission.inspectMiui({ true }, { granted })
            assertEquals(granted, HostAppListAccess(AppListPermissionState.GRANTED, state).canEnumerate)
            assertEquals(if (granted) MiuiAppListPermission.GRANTED else MiuiAppListPermission.DENIED, state)
        }
    }

    @Test fun failedCapabilityLookupIsNotTreatedAsUnsupportedAndCancellationEscapes() {
        val state = AppListPermission.inspectMiui({ throw SecurityException("unavailable") }, { true })
        assertEquals(MiuiAppListPermission.UNKNOWN, state)
        assertFalse(HostAppListAccess(AppListPermissionState.GRANTED, state).canEnumerate)
        val cancellation = CancellationException("gone")
        try { AppListPermission.inspectMiui({ throw cancellation }, { true }); fail("must escape") }
        catch (actual: CancellationException) { assertSame(cancellation, actual) }
    }
    @Test
    fun oldAndroidDoesNotCheckANonexistentQueryPermission() {
        var checked = false
        assertEquals(AppListPermissionState.GRANTED, AppListPermission.inspect(29) {
            checked = true
            false
        })
        assertFalse(checked)
    }

    @Test
    fun Android30AndLaterDistinguishAnActualDenialFromAGrant() {
        listOf(30, 31, 35).forEach { sdk ->
            assertEquals(AppListPermissionState.DENIED, AppListPermission.inspect(sdk) { false })
            assertEquals(AppListPermissionState.GRANTED, AppListPermission.inspect(sdk) { true })
        }
    }

    @Test
    fun unreadableVendorPermissionStateDoesNotPretendToBeADenial() {
        assertEquals(AppListPermissionState.UNKNOWN, AppListPermission.inspect(35) {
            throw SecurityException("Vendor service unavailable")
        })
    }

    @Test
    fun permissionChecksDoNotSwallowCancellation() {
        val cancelled = CancellationException("Leaving screen")
        try {
            AppListPermission.inspect(35) { throw cancelled }
            fail("Cancellation must escape")
        } catch (actual: CancellationException) {
            assertSame(cancelled, actual)
        }
    }

    @Test
    fun XiaomiRedmiAndPocoAreRecognizedWithoutRelyingOnCaseOrHiddenProperties() {
        assertTrue(AppListPermission.isMiuiFamily("Xiaomi", "MI"))
        assertTrue(AppListPermission.isMiuiFamily(" other ", " Redmi "))
        assertTrue(AppListPermission.isMiuiFamily(null, "POCO"))
        assertFalse(AppListPermission.isMiuiFamily("Google", "google"))
        assertFalse(AppListPermission.isMiuiFamily(null, null))
    }

    @Test
    fun noPermissionMessageIsShownWhileTheHostScanIsStillRunning() {
        AppListPermissionState.entries.forEach { state ->
            assertFalse(AppListPermission.shouldShowHelp(state, loading = true, appCount = 0, miuiDevice = true))
        }
    }

    @Test
    fun aSearchMissCannotReplaceARealListWithPermissionHelp() {
        AppListPermissionState.entries.forEach { state ->
            assertFalse(AppListPermission.shouldShowHelp(state, loading = false, appCount = 12, miuiDevice = true))
        }
    }

    @Test
    fun emptyResultsExplainDeniedUnknownAndPotentialVendorRestrictions() {
        assertTrue(AppListPermission.shouldShowHelp(AppListPermissionState.DENIED, false, 0, false))
        assertTrue(AppListPermission.shouldShowHelp(AppListPermissionState.UNKNOWN, false, 0, false))
        assertTrue(AppListPermission.shouldShowHelp(AppListPermissionState.GRANTED, false, 0, true))
        assertFalse(AppListPermission.shouldShowHelp(AppListPermissionState.GRANTED, false, 0, false))
    }

    @Test
    fun returningFromSettingsForcesARescanEvenIfThePublicPermissionBitDidNotChange() {
        AppListPermissionState.entries.forEach { state ->
            assertTrue(AppListPermission.shouldRefreshAfterResume(state, state, returningFromSettings = true))
            assertFalse(AppListPermission.shouldRefreshAfterResume(state, state, returningFromSettings = false))
        }
    }

    @Test
    fun permissionChangesOutsideTheInAppSettingsShortcutAlsoInvalidateTheEmptyCache() {
        assertTrue(AppListPermission.shouldRefreshAfterResume(
            AppListPermissionState.DENIED, AppListPermissionState.GRANTED, returningFromSettings = false
        ))
        assertTrue(AppListPermission.shouldRefreshAfterResume(
            AppListPermissionState.GRANTED, AppListPermissionState.DENIED, returningFromSettings = false
        ))
    }

    @Test
    fun settingsFallbackStartsWithTheOemEditorOnlyOnCompatibleDevices() {
        assertEquals(listOf(SettingsTarget.MIUI_PERMISSIONS, SettingsTarget.APP_DETAILS,
            SettingsTarget.APP_LIST, SettingsTarget.SYSTEM_SETTINGS), AppListPermission.settingsTargets(true))
        assertEquals(listOf(SettingsTarget.APP_DETAILS, SettingsTarget.APP_LIST, SettingsTarget.SYSTEM_SETTINGS),
            AppListPermission.settingsTargets(false))
    }

    @Test
    fun anUnexportedOemEditorFallsBackToAppDetailsAndStopsThere() {
        val attempted = mutableListOf<SettingsTarget>()
        assertTrue(AppListPermission.trySettingsTargets(AppListPermission.settingsTargets(true)) { target ->
            attempted += target
            if (target == SettingsTarget.MIUI_PERMISSIONS) throw SecurityException("Not exported")
        })
        assertEquals(listOf(SettingsTarget.MIUI_PERMISSIONS, SettingsTarget.APP_DETAILS), attempted)
    }

    @Test
    fun devicesWithoutAnySettingsHandlerReturnFailureForTheUiToExplain() {
        val attempted = mutableListOf<SettingsTarget>()
        assertFalse(AppListPermission.trySettingsTargets(AppListPermission.settingsTargets(false)) { target ->
            attempted += target
            throw IllegalStateException("No activity")
        })
        assertEquals(AppListPermission.settingsTargets(false), attempted)
    }

    @Test
    fun cancellationIsNotTreatedAsAMissingSettingsApp() {
        val cancelled = CancellationException("Leaving screen")
        val attempted = mutableListOf<SettingsTarget>()
        try {
            AppListPermission.trySettingsTargets(AppListPermission.settingsTargets(true)) { target ->
                attempted += target
                throw cancelled
            }
            fail("Cancellation must escape")
        } catch (actual: CancellationException) {
            assertSame(cancelled, actual)
        }
        assertEquals(listOf(SettingsTarget.MIUI_PERMISSIONS), attempted)
    }
}
