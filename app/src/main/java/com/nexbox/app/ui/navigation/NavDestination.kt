package com.nexbox.app.ui.navigation

import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.nexbox.app.R

/**
 * 底栏的两个主标签页。
 *
 * [APPS] 的路由段仍是 `apps`（二级路由 `apps/picker/{userId}` 依赖它），但呈现给用户的
 * 是「主页」。路由标识与展示名不必一致，改展示名不应连带改路由。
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

/**
 * 由 NavController 上注册的路由模式解析当前高亮的主标签页。
 *
 * 取代此前 `currentRoute.startsWith("settings")` 的字符串前缀硬编码。新增二级页面时
 * 只要挂在对应主标签页的路由前缀下就会自动高亮；忘了挂前缀也会被
 * `NavDestinationTest` 立刻发现，而不是静默丢失高亮。
 */
fun selectedDestination(route: String?): NavDestination =
    NavDestination.entries.firstOrNull { destination ->
        route != null && (route == destination.route || route.startsWith("${destination.route}/"))
    } ?: NavDestination.APPS

/** Route changes and primary chrome commit together; exiting entries never delay the bar. */
fun primaryNavigationVisible(route: String?): Boolean = NavDestination.entries.any { it.route == route }

/**
 * 二级页面路由。
 *
 * 需要针对某个分身生效的页面（虚拟定位、设备伪装、相册、应用选择器）都把
 * userId 编进路径，而不是依赖屏幕内 `= 0` 的默认参数——否则在选中第二个
 * 分身时修改配置会静默写到 0 号分身上。
 */
object SubRoutes {

    /** 应用选择器：克隆宿主已安装的应用到指定分身 */
    const val APP_PICKER = "apps/picker/{userId}"
    fun appPicker(userId: Int) = "apps/picker/$userId"

    const val FAKE_LOCATION = "settings/fake_location/{userId}"
    fun fakeLocation(userId: Int) = "settings/fake_location/$userId"

    const val FAKE_LOCATION_SCOPE = "settings/fake_location/{userId}/scope"
    fun fakeLocationScope(userId: Int) = "settings/fake_location/$userId/scope"

    const val FAKE_LOCATION_APP = "settings/fake_location/{userId}/scope/{packageName}/{generation}?label={appLabel}"
    fun fakeLocationApp(userId: Int, packageName: String, appLabel: String, generation: Long) =
        "settings/fake_location/$userId/scope/${Uri.encode(packageName)}/$generation?label=${Uri.encode(appLabel)}"

    const val DEVICE_SPOOFING = "settings/device_spoofing/{userId}"
    fun deviceSpoofing(userId: Int) = "settings/device_spoofing/$userId"

    /** One gallery shared by all clone users; it can be opened before any user exists. */
    const val GALLERY = "settings/gallery"

    /** Google 服务管理列出全部分身；模块管理按当前分身设置作用域。 */
    const val GMS = "settings/gms"
    const val XP_MODULES = "settings/xp_modules/{userId}"
    fun xpModules(userId: Int) = "settings/xp_modules/$userId"

    /** About is the only settings category with a separate page. */
    const val SETTINGS_ABOUT = "settings/about"

    /** 运行环境（隐藏 Root / 应用冷冻）二级页，入口在「沙盒」分组里。 */
    const val RUNTIME = "settings/runtime"

    /** 调试日志页，从「关于」进入。 */
    const val LOGS = "settings/logs"

    const val ARG_USER_ID = "userId"
    const val ARG_PACKAGE_NAME = "packageName"
    const val ARG_APP_LABEL = "appLabel"
    const val ARG_GENERATION = "generation"
}

/**
 * 采样不可靠的路由：原生 MapView / 视频 SurfaceView 无法作为玻璃背景源。
 *
 * 这些页面维持同一套布局与配色，只关闭玻璃采样。判断必须同时覆盖页面内容与导航外壳——
 * 导航栏是 `content()` 的兄弟节点，仅靠页面内的 CompositionLocal 覆盖不到它，所以规则
 * 放在路由表里，由外壳统一应用一次。
 */
private val GLASS_UNFRIENDLY_ROUTES = setOf(SubRoutes.FAKE_LOCATION, SubRoutes.FAKE_LOCATION_APP)

/** 当前路由是否允许玻璃采样。 */
fun routeAllowsGlass(route: String?): Boolean = route !in GLASS_UNFRIENDLY_ROUTES
