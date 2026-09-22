package com.nexbox.app.data

import android.content.Context
import com.nexbox.app.R
import com.nexbox.app.app.App
import com.nexbox.app.app.AppManager
import com.nexbox.app.util.getString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.entity.pm.InstallOption

/** A numeric ID is not an identity: zero generation explicitly means an absent user. */
data class CloneTarget(val userId: Int, val createTime: Long) {
    init { require(userId >= 0 && createTime >= 0) }
}

data class CloneInstallReceipt(val userId: Int, val createTime: Long, val packageName: String) {
    fun target() = CloneTarget(userId, createTime)
}

/** Shared by host navigation and external APK intents; never silently selects another user. */
object CurrentUserSelection {
    private val preferences by lazy { App.getContext().getSharedPreferences("app_prefs", Context.MODE_PRIVATE) }
    private val mutableTarget by lazy {
        val values = preferences.all
        val id = values["clone_selected_user"] as? Int
        val created = values["clone_selected_generation"] as? Long
        MutableStateFlow(if (id != null && id >= 0 && created != null && created >= 0L)
            CloneTarget(id, created) else null)
    }
    val target: StateFlow<CloneTarget?> by lazy { mutableTarget.asStateFlow() }
    fun select(target: CloneTarget) {
        if (mutableTarget.value == target) return
        preferences.edit().putInt("clone_selected_user", target.userId)
            .putLong("clone_selected_generation", target.createTime).apply()
        mutableTarget.value = target
    }
}

/** One checked installation path for the in-app picker and external APK imports. Call on IO. */
object CloneInstallCoordinator {
    fun captureTarget(userId: Int): CloneTarget {
        require(userId >= 0)
        val user = UsersRepository.users().firstOrNull { it.id == userId }
        return CloneTarget(userId, user?.createTime ?: 0L)
    }

    fun validateTarget(target: CloneTarget) {
        check(target == captureTarget(target.userId)) { getString(R.string.clone_user_changed) }
    }

    fun requiresNewUser(source: CloneInstallSource, target: CloneTarget): Boolean =
        synchronized(UsersRepository.mutationLock) {
            validateTarget(target)
            checkNotNull(BlackBoxCore.getBPackageManager().service).isInstalled(source.packageName, target.userId)
        }

    fun install(source: CloneInstallSource, target: CloneTarget): CloneInstallReceipt =
        synchronized(UsersRepository.mutationLock) {
            validateTarget(target)
            if (target.createTime == 0L) UsersRepository.prepareInstall(target.userId)
            val packages = checkNotNull(BlackBoxCore.getBPackageManager().service)
            val option = if (source.fromInstalledPackage) InstallOption.installBySystem()
                else InstallOption.installByStorage()
            val result = packages.installPackageAsUserIfMatches(
                source.source, option, target.userId, target.createTime, source.packageName
            )
            check(result.success) { result.msg ?: getString(R.string.install_not_confirmed) }
            check(result.userId == target.userId && result.userCreateTime > 0L &&
                result.packageName == source.packageName &&
                (target.createTime == 0L || result.userCreateTime == target.createTime)) {
                getString(R.string.install_not_confirmed)
            }
            val receipt = CloneInstallReceipt(result.userId, result.userCreateTime, source.packageName)
            validateTarget(receipt.target())
            check(packages.isInstalled(source.packageName, target.userId)) { getString(R.string.install_not_confirmed) }
            val key = "AppList${target.userId}"
            val order = AppManager.mRemarkSharedPreferences.getString(key, "").orEmpty()
                .split(',').filter { it.isNotBlank() }.toMutableSet().apply { add(source.packageName) }
            AppManager.mRemarkSharedPreferences.edit().putString(key, order.joinToString(",")).apply()
            receipt
        }

    fun installInNewUser(source: CloneInstallSource): CloneInstallReceipt =
        synchronized(UsersRepository.mutationLock) {
            install(source, CloneTarget(UsersRepository.nextId(), 0L))
        }

    fun uninstall(packageName: String, target: CloneTarget) = synchronized(UsersRepository.mutationLock) {
        require(target.createTime > 0L)
        check(checkNotNull(BlackBoxCore.getBPackageManager().service)
            .uninstallPackageAsUserIfMatches(packageName, target.userId, target.createTime)) {
            getString(R.string.user_action_failed)
        }
        UsersRepository.pruneEmptyUser(target)
    }

    fun clearData(packageName: String, target: CloneTarget) = synchronized(UsersRepository.mutationLock) {
        require(target.createTime > 0L)
        check(checkNotNull(BlackBoxCore.getBPackageManager().service)
            .clearPackageIfMatches(packageName, target.userId, target.createTime)) {
            getString(R.string.user_action_failed)
        }
    }
}
