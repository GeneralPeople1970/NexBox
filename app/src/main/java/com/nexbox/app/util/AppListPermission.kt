package com.nexbox.app.util

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.util.Locale
import kotlinx.coroutines.CancellationException

internal enum class AppListPermissionState { GRANTED, DENIED, UNKNOWN }

/** QUERY_ALL_PACKAGES is not a runtime permission: this helper only inspects it and opens settings. */
internal object AppListPermission {
    fun read(context: Context): AppListPermissionState = inspect(Build.VERSION.SDK_INT) {
        context.checkSelfPermission(Manifest.permission.QUERY_ALL_PACKAGES) == PackageManager.PERMISSION_GRANTED
    }

    /** An unreadable vendor permission state is not evidence of a denial. */
    fun inspect(sdkInt: Int, isGranted: () -> Boolean): AppListPermissionState {
        if (sdkInt < 30) return AppListPermissionState.GRANTED
        return try {
            if (isGranted()) AppListPermissionState.GRANTED else AppListPermissionState.DENIED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            AppListPermissionState.UNKNOWN
        }
    }

    fun isMiuiFamily(manufacturer: String?, brand: String?): Boolean {
        val vendors = setOf("xiaomi", "redmi", "poco")
        return listOf(manufacturer, brand).any {
            val vendor = it?.trim()?.lowercase(Locale.ROOT)
            vendor != null && vendor in vendors
        }
    }

    fun isMiuiDevice(): Boolean = isMiuiFamily(Build.MANUFACTURER, Build.BRAND)

    fun shouldShowHelp(
        state: AppListPermissionState,
        loading: Boolean,
        appCount: Int,
        miuiDevice: Boolean
    ): Boolean = !loading && appCount == 0 && (state != AppListPermissionState.GRANTED || miuiDevice)

    fun shouldRefreshAfterResume(
        previous: AppListPermissionState,
        current: AppListPermissionState,
        returningFromSettings: Boolean
    ): Boolean = returningFromSettings || previous != current

    internal enum class SettingsTarget { MIUI_PERMISSIONS, APP_DETAILS, APP_LIST, SYSTEM_SETTINGS }

    fun settingsTargets(miuiDevice: Boolean): List<SettingsTarget> = buildList {
        if (miuiDevice) add(SettingsTarget.MIUI_PERMISSIONS)
        add(SettingsTarget.APP_DETAILS)
        add(SettingsTarget.APP_LIST)
        add(SettingsTarget.SYSTEM_SETTINGS)
    }

    /** Avoid resolveActivity: package-visibility restrictions can hide an otherwise usable handler. */
    fun openSettings(context: Context): Boolean = trySettingsTargets(settingsTargets(isMiuiDevice())) { target ->
        val intent = when (target) {
            SettingsTarget.MIUI_PERMISSIONS -> Intent("miui.intent.action.APP_PERM_EDITOR")
                .setPackage("com.miui.securitycenter")
                .putExtra("extra_pkgname", context.packageName)
            SettingsTarget.APP_DETAILS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.packageName, null))
            SettingsTarget.APP_LIST -> Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
            SettingsTarget.SYSTEM_SETTINGS -> Intent(Settings.ACTION_SETTINGS)
        }
        if (!context.hasActivity()) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** OEM targets may be absent or non-exported; each failure falls back without changing permissions. */
    fun trySettingsTargets(targets: List<SettingsTarget>, start: (SettingsTarget) -> Unit): Boolean {
        for (target in targets) {
            try {
                start(target)
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // ActivityNotFoundException and SecurityException are normal on other ROM versions.
            }
        }
        return false
    }

    private tailrec fun Context.hasActivity(): Boolean = when (this) {
        is Activity -> true
        is ContextWrapper -> baseContext !== this && baseContext.hasActivity()
        else -> false
    }
}
