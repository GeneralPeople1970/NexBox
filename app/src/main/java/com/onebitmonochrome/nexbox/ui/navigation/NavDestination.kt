package com.onebitmonochrome.nexbox.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.onebitmonochrome.nexbox.R

enum class NavDestination(
    val route: String,
    val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    APPS("apps", R.string.nav_apps, Icons.Filled.Apps, Icons.Outlined.Apps),
    SETTINGS("settings", R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings)
}

object SubRoutes {
    const val FAKE_LOCATION = "settings/fake_location"
    const val DEVICE_SPOOFING = "settings/device_spoofing"
    const val GMS = "settings/gms"
    const val GALLERY = "settings/gallery"
    const val XP_MODULES = "settings/xp_modules"
}
