package com.nexbox.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nexbox.app.ui.navigation.NavDestination
import com.nexbox.app.ui.navigation.SubRoutes
import com.nexbox.app.view.apps.AppsScreen
import com.nexbox.app.view.fake.FakeLocationScreen
import com.nexbox.app.view.gallery.GalleryScreen
import com.nexbox.app.view.gms.GmsScreen
import com.nexbox.app.view.list.XpModulesScreen
import com.nexbox.app.view.setting.SettingScreen
import com.nexbox.app.view.spoof.DeviceSpoofingScreen

@Composable
fun NexBoxApp() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            NavDestination.entries.forEach { destination ->
                val selected = when (destination) {
                    NavDestination.APPS -> currentRoute == NavDestination.APPS.route
                    NavDestination.SETTINGS -> currentRoute == NavDestination.SETTINGS.route ||
                            currentRoute?.startsWith("settings/") == true
                }
                item(
                    selected = selected,
                    onClick = {
                        navController.navigate(destination.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    icon = {
                        Icon(
                            imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                            contentDescription = stringResource(id = destination.titleRes)
                        )
                    },
                    label = { Text(text = stringResource(id = destination.titleRes)) }
                )
            }
        }
    ) {
        NavHost(
            navController = navController,
            startDestination = NavDestination.APPS.route,
            modifier = Modifier.fillMaxSize()
        ) {
            composable(NavDestination.APPS.route) {
                AppsScreen(
                    onNavigateToXpModules = {
                        navController.navigate(SubRoutes.XP_MODULES)
                    }
                )
            }
            composable(NavDestination.SETTINGS.route) {
                SettingScreen(
                    onNavigateToDeviceSpoofing = {
                        navController.navigate(SubRoutes.DEVICE_SPOOFING)
                    },
                    onNavigateToFakeLocation = {
                        navController.navigate(SubRoutes.FAKE_LOCATION)
                    },
                    onNavigateToGms = {
                        navController.navigate(SubRoutes.GMS)
                    },
                    onNavigateToXpModules = {
                        navController.navigate(SubRoutes.XP_MODULES)
                    },
                    onNavigateToGallery = {
                        navController.navigate(SubRoutes.GALLERY)
                    }
                )
            }
            composable(SubRoutes.DEVICE_SPOOFING) {
                DeviceSpoofingScreen()
            }
            composable(SubRoutes.FAKE_LOCATION) {
                FakeLocationScreen()
            }
            composable(SubRoutes.GMS) {
                GmsScreen()
            }
            composable(SubRoutes.XP_MODULES) {
                XpModulesScreen()
            }
            composable(SubRoutes.GALLERY) {
                GalleryScreen()
            }
        }
    }
}
