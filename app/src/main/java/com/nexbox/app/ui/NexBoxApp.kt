package com.nexbox.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexbox.app.data.CurrentUserSelection
import com.nexbox.app.util.NexLog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraph
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.nexbox.app.ui.navigation.NavDestination
import com.nexbox.app.ui.navigation.SubRoutes
import com.nexbox.app.ui.navigation.routeAllowsGlass
import com.nexbox.app.ui.navigation.selectedDestination
import com.nexbox.app.ui.navigation.primaryNavigationVisible
import com.nexbox.app.ui.components.LocalGlassAllowed
import com.nexbox.app.ui.components.NexBoxNavigationScaffold
import com.nexbox.app.view.apps.AppPickerScreen
import com.nexbox.app.view.apps.AppsScreen
import com.nexbox.app.view.fake.FakeLocationScreen
import com.nexbox.app.view.gallery.GalleryScreen
import com.nexbox.app.view.gms.GmsScreen
import com.nexbox.app.view.list.XpModulesScreen
import com.nexbox.app.view.setting.AboutSettingScreen
import com.nexbox.app.view.setting.LogScreen
import com.nexbox.app.view.setting.RuntimeSettingsScreen
import com.nexbox.app.view.setting.SettingScreen
import com.nexbox.app.view.spoof.DeviceSpoofingScreen

@Composable
fun NexBoxApp() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val visibleEntries by navController.visibleEntries.collectAsStateWithLifecycle()

    // 当前正在查看的分身。唯一真源，供主界面页签与各二级页面共用——
    // 二级页面此前一律默认 userId = 0，导致在第二个分身上修改配置会写到 0 号分身。
    var currentUserId by rememberSaveable { mutableStateOf(0) }
    val currentTarget by CurrentUserSelection.target.collectAsStateWithLifecycle()
    LaunchedEffect(currentTarget) { currentTarget?.let { currentUserId = it.userId } }
    LaunchedEffect(currentRoute, currentTarget) {
        NexLog.i("Navigation", "route=$currentRoute userId=${currentTarget?.userId} generation=${currentTarget?.createTime}")
    }

    // MapView 等原生表面无法被玻璃采样；规则集中在路由表，见 NavDestination.routeAllowsGlass。
    CompositionLocalProvider(LocalGlassAllowed provides routeAllowsGlass(currentRoute)) {
    NexBoxNavigationScaffold(
        selectedDestination = selectedDestination(currentRoute),
        showNavigation = primaryNavigationVisible(currentRoute,
            visibleEntries.filterNot { it.destination is NavGraph }.map { it.destination.route }),
        onNavigate = { destination ->
            navController.navigate(destination.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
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
                    selectedUserId = currentUserId,
                    onSelectedUserChange = { currentUserId = it },
                    onNavigateToAppPicker = { navController.navigate(SubRoutes.appPicker(it)) }
                )
            }

            composable(NavDestination.SETTINGS.route) {
                SettingScreen(
                    onNavigateToDeviceSpoofing = { navController.navigate(SubRoutes.deviceSpoofing(currentUserId)) },
                    onNavigateToFakeLocation = { navController.navigate(SubRoutes.fakeLocation(currentUserId)) },
                    onNavigateToGms = { navController.navigate(SubRoutes.GMS) },
                    onNavigateToXpModules = { navController.navigate(SubRoutes.xpModules(currentUserId)) },
                    onNavigateToGallery = { navController.navigate(SubRoutes.gallery(currentUserId)) },
                    onNavigateToRuntime = { navController.navigate(SubRoutes.RUNTIME) },
                    onNavigateToAbout = { navController.navigate(SubRoutes.SETTINGS_ABOUT) }
                )
            }

            composable(SubRoutes.SETTINGS_ABOUT) {
                AboutSettingScreen(
                    onBack = { navController.popBackStack() },
                    onNavigateToLogs = { navController.navigate(SubRoutes.LOGS) }
                )
            }

            composable(SubRoutes.RUNTIME) {
                RuntimeSettingsScreen(onBack = { navController.popBackStack() })
            }

            composable(SubRoutes.LOGS) {
                LogScreen(onBack = { navController.popBackStack() })
            }

            composable(
                route = SubRoutes.APP_PICKER,
                arguments = listOf(
                    navArgument(SubRoutes.ARG_USER_ID) {
                        type = NavType.IntType
                        defaultValue = 0
                    }
                )
            ) { entry ->
                AppPickerScreen(
                    userId = entry.arguments?.getInt(SubRoutes.ARG_USER_ID) ?: 0,
                    onBack = { navController.popBackStack() },
                    onInstalled = { currentUserId = it }
                )
            }

            composable(
                route = SubRoutes.DEVICE_SPOOFING,
                arguments = listOf(
                    navArgument(SubRoutes.ARG_USER_ID) {
                        type = NavType.IntType
                        defaultValue = 0
                    }
                )
            ) { entry ->
                DeviceSpoofingScreen(
                    userId = entry.arguments?.getInt(SubRoutes.ARG_USER_ID) ?: 0,
                    onBack = { navController.popBackStack() }
                )
            }

            composable(
                route = SubRoutes.FAKE_LOCATION,
                arguments = listOf(
                    navArgument(SubRoutes.ARG_USER_ID) {
                        type = NavType.IntType
                        defaultValue = 0
                    }
                )
            ) { entry ->
                FakeLocationScreen(
                    userId = entry.arguments?.getInt(SubRoutes.ARG_USER_ID) ?: 0,
                    onBack = { navController.popBackStack() }
                )
            }

            composable(SubRoutes.GMS) {
                GmsScreen(onBack = { navController.popBackStack() })
            }

            composable(
                route = SubRoutes.XP_MODULES,
                arguments = listOf(navArgument(SubRoutes.ARG_USER_ID) {
                    type = NavType.IntType
                    defaultValue = 0
                })
            ) { entry ->
                XpModulesScreen(userId = entry.arguments?.getInt(SubRoutes.ARG_USER_ID) ?: 0,
                    onBack = { navController.popBackStack() })
            }

            composable(
                route = SubRoutes.GALLERY,
                arguments = listOf(
                    navArgument(SubRoutes.ARG_USER_ID) {
                        type = NavType.IntType
                        defaultValue = 0
                    }
                )
            ) { entry ->
                GalleryScreen(
                    userId = entry.arguments?.getInt(SubRoutes.ARG_USER_ID) ?: 0,
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
    }
}
