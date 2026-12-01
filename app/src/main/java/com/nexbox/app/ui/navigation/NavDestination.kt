package com.nexbox.app.ui.navigation

import android.net.Uri
import android.os.Bundle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.nexbox.app.R
import com.nexbox.app.data.CloneTarget

/**
 * 主页沿用 `apps` 路由以兼容子页面；修改展示名不改变路由标识。
 */
enum class NavDestination(
    val route: String,
    val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    APPS("apps", R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home),
    SETTINGS("settings", R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings)
}

/** 子路由继承对应主标签的高亮。 */
fun selectedDestination(route: String?): NavDestination =
    NavDestination.entries.firstOrNull { destination ->
        route != null && (route == destination.route || route.startsWith("${destination.route}/"))
    } ?: NavDestination.APPS

/** Route changes and primary chrome commit together; exiting entries never delay the bar. */
fun primaryNavigationVisible(route: String?): Boolean = NavDestination.entries.any { it.route == route }

/**
 * 分身专属页面保留 userId 与创建代次；共享相册不绑定用户。
 */
object SubRoutes {

    /** 应用选择器：克隆宿主已安装的应用到指定分身 */
    const val APP_PICKER = "apps/picker/{userId}/{generation}"
    fun appPicker(target: CloneTarget) = "apps/picker/${target.userId}/${target.createTime}"
    fun appPicker(userId: Int, generation: Long) = "apps/picker/$userId/$generation"

    const val FAKE_LOCATION = "settings/fake_location/{userId}/{generation}"
    fun fakeLocation(target: CloneTarget) = "settings/fake_location/${target.userId}/${target.createTime}"
    fun fakeLocation(userId: Int, generation: Long) = "settings/fake_location/$userId/$generation"

    const val FAKE_LOCATION_SCOPE = "settings/fake_location/{userId}/{generation}/scope"
    fun fakeLocationScope(target: CloneTarget) = "settings/fake_location/${target.userId}/${target.createTime}/scope"
    fun fakeLocationScope(userId: Int, generation: Long) = "settings/fake_location/$userId/$generation/scope"

    const val FAKE_LOCATION_APP = "settings/fake_location/{userId}/scope/{packageName}/{generation}?label={appLabel}"
    fun fakeLocationApp(userId: Int, packageName: String, appLabel: String, generation: Long) =
        "settings/fake_location/$userId/scope/${Uri.encode(packageName)}/$generation?label=${Uri.encode(appLabel)}"

    const val DEVICE_SPOOFING = "settings/device_spoofing/{userId}/{generation}"
    fun deviceSpoofing(target: CloneTarget) = "settings/device_spoofing/${target.userId}/${target.createTime}"
    fun deviceSpoofing(userId: Int, generation: Long) = "settings/device_spoofing/$userId/$generation"

    /** One gallery shared by all clone users; it can be opened before any user exists. */
    const val GALLERY = "settings/gallery"

    /** GMS and module overviews are global; the scoped module entry prefers an exact owner. */
    const val GMS = "settings/gms"
    const val XP_MODULES_GLOBAL = "settings/xp_modules"
    const val XP_MODULES = "settings/xp_modules/{userId}/{generation}"
    fun xpModules(target: CloneTarget) = "settings/xp_modules/${target.userId}/${target.createTime}"
    fun xpModules(userId: Int, generation: Long) = "settings/xp_modules/$userId/$generation"

    internal const val LEGACY_XP_MODULES = "settings/xp_modules/{userId}"
    internal val expiredUserRoutes = listOf(
        "apps/picker/{userId}", "settings/fake_location/{userId}",
        "settings/fake_location/{userId}/scope", "settings/device_spoofing/{userId}", LEGACY_XP_MODULES
    )

    const val SETTINGS_ABOUT = "settings/about"
    const val SETTINGS_UPDATES = "settings/about/updates"

    /** 运行环境（隐藏 Root / 应用冷冻）二级页，入口在「沙盒」分组里。 */
    const val RUNTIME = "settings/runtime"

    /** 调试日志页，从「关于」进入。 */
    const val LOGS = "settings/logs"

    const val ARG_USER_ID = "userId"
    const val ARG_GENERATION = "generation"
    const val ARG_PACKAGE_NAME = "packageName"
    const val ARG_APP_LABEL = "appLabel"

    internal fun userTarget(userId: Int?, generation: Long?, allowAbsent: Boolean = false): CloneTarget? =
        if (userId == null || generation == null || userId < 0 || generation < 0L ||
            generation == 0L && !allowAbsent) null
        else CloneTarget(userId, generation)

    @Suppress("DEPRECATION")
    internal fun userTarget(arguments: Bundle?, allowAbsent: Boolean = false): CloneTarget? {
        if (arguments == null || !arguments.containsKey(ARG_USER_ID) || !arguments.containsKey(ARG_GENERATION)) return null
        return userTarget(arguments.getInt(ARG_USER_ID), arguments.getLong(ARG_GENERATION), allowAbsent)
    }
}

/**
 * 原生视图无法可靠采样。导航栏与 content 是兄弟节点，因此由外壳统一关闭玻璃采样。
 */
private val GLASS_UNFRIENDLY_ROUTES = setOf(SubRoutes.FAKE_LOCATION, SubRoutes.FAKE_LOCATION_APP)

/** 当前路由是否允许玻璃采样。 */
fun routeAllowsGlass(route: String?): Boolean = route !in GLASS_UNFRIENDLY_ROUTES
