package com.nexbox.app.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 二级路由必须挂在某个主标签页的路由前缀下，否则该标签页在二级页面上不会高亮。
 *
 * 这组用例取代了此前 `currentRoute.startsWith("settings")` 的硬编码：新增二级页面时
 * 如果忘了挂前缀，这里会失败，而不是静默丢失高亮。
 */
class NavDestinationTest {

    @Test fun primaryChromeFollowsTheCommittedRootWithoutWaitingForExitingPages() {
        NavDestination.entries.forEach { assertTrue(primaryNavigationVisible(it.route)) }
        val secondary = listOf(SubRoutes.APP_PICKER, SubRoutes.appPicker(4), SubRoutes.FAKE_LOCATION,
            SubRoutes.DEVICE_SPOOFING, SubRoutes.GALLERY, SubRoutes.GMS, SubRoutes.XP_MODULES,
            SubRoutes.SETTINGS_ABOUT, SubRoutes.RUNTIME, SubRoutes.LOGS, "settings/future/deep", null)
        secondary.forEach { route ->
            assertFalse("$route must hide primary chrome", primaryNavigationVisible(route))
            assertTrue("Returning from $route must restore chrome immediately", primaryNavigationVisible("settings"))
        }
        assertFalse(primaryNavigationVisible("settings-old"))
        assertTrue(primaryNavigationVisible("apps"))
    }

    @Test fun sharedGalleryRouteDoesNotRequireACloneUser() {
        assertEquals("settings/gallery", SubRoutes.GALLERY)
        assertFalse(SubRoutes.GALLERY.contains("{"))
    }

    @Test
    fun rootRoutesResolveToThemselves() {
        assertEquals(NavDestination.APPS, selectedDestination(NavDestination.APPS.route))
        assertEquals(NavDestination.SETTINGS, selectedDestination(NavDestination.SETTINGS.route))
    }

    @Test
    fun settingsSubRoutesHighlightSettingsTab() {
        val settingsRoutes = listOf(
            SubRoutes.FAKE_LOCATION,
            SubRoutes.DEVICE_SPOOFING,
            SubRoutes.GALLERY,
            SubRoutes.GMS,
            SubRoutes.XP_MODULES,
            SubRoutes.SETTINGS_ABOUT,
            SubRoutes.RUNTIME,
            SubRoutes.LOGS
        )
        settingsRoutes.forEach { route ->
            assertEquals("$route 应高亮设置页签", NavDestination.SETTINGS, selectedDestination(route))
        }
    }

    @Test
    fun appsSubRouteHighlightsAppsTab() {
        assertEquals(NavDestination.APPS, selectedDestination(SubRoutes.APP_PICKER))
    }

    @Test
    fun unknownRouteFallsBackToApps() {
        assertEquals(NavDestination.APPS, selectedDestination(null))
        assertEquals(NavDestination.APPS, selectedDestination("something/else"))
    }

    @Test
    fun glassIsDisabledOnUnsampleableRoutesOnly() {
        assertFalse(routeAllowsGlass(SubRoutes.FAKE_LOCATION))
        assertTrue(routeAllowsGlass(NavDestination.SETTINGS.route))
        assertTrue(routeAllowsGlass(NavDestination.APPS.route))
        assertTrue(routeAllowsGlass(null))
    }
}
