package com.nexbox.app.data

import android.content.Context
import com.nexbox.app.R
import com.nexbox.app.app.App
import com.nexbox.app.app.AppManager
import com.nexbox.app.util.getString
import com.nexbox.app.util.NexLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.nexbox.core.NexBoxCore
import com.nexbox.core.entity.pm.InstallOption

/** A numeric ID is not an identity: zero generation explicitly means an absent user. */
data class CloneTarget(val userId: Int, val createTime: Long) {
    init { require(userId >= 0 && createTime >= 0) }
}

data class CloneInstallReceipt(val userId: Int, val createTime: Long, val packageName: String) {
    fun target() = CloneTarget(userId, createTime)
}

data class CloneGroupChoice(val target: CloneTarget, val name: String)

data class CloneGroupOptions(val groupCount: Int, val available: List<CloneGroupChoice>)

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
        NexLog.i("Users", "action=select userId=${target.userId} generation=${target.createTime}")
    }
}

/** One checked installation path for the in-app picker and external APK imports. Call on IO. */
object CloneInstallCoordinator {
    /** Capture names, identities and duplicate eligibility under one mutation boundary. */
    fun availableGroups(source: CloneInstallSource): CloneGroupOptions =
        synchronized(UsersRepository.mutationLock) {
            val users = UsersRepository.cloneGroups()
            val packages = checkNotNull(NexBoxCore.getBPackageManager().service)
            CloneGroupOptions(users.size, users.filterNot {
                packages.isInstalled(source.packageName, it.id)
            }.map { CloneGroupChoice(CloneTarget(it.id, it.createTime), UsersRepository.displayName(it)) })
        }

    fun captureTarget(userId: Int): CloneTarget {
        require(userId >= 0)
        val user = UsersRepository.users().firstOrNull { it.id == userId }
        return CloneTarget(userId, user?.createTime ?: 0L)
    }

    fun captureDefaultTarget(): CloneTarget = synchronized(UsersRepository.mutationLock) {
        val userZero = captureTarget(0)
        if (userZero.createTime > 0L) userZero else CloneTarget(UsersRepository.nextId(), 0L)
    }

    fun validateTarget(target: CloneTarget) {
        val actual = captureTarget(target.userId)
        if (target != actual) NexLog.w("Install", "action=validateTarget userId=${target.userId} expectedGeneration=${target.createTime} actualGeneration=${actual.createTime}")
        check(target == actual) { getString(R.string.clone_user_changed) }
    }

    fun requiresNewUser(source: CloneInstallSource, target: CloneTarget): Boolean =
        NexLog.trace("Install", "checkDuplicate", "package=${source.packageName} userId=${target.userId} generation=${target.createTime}") { operation ->
          synchronized(UsersRepository.mutationLock) {
            validateTarget(target)
            checkNotNull(NexBoxCore.getBPackageManager().service).isInstalled(source.packageName, target.userId)
                .also { operation.step("checked", "duplicate=$it") }
          }
        }

    fun install(source: CloneInstallSource, target: CloneTarget): CloneInstallReceipt =
        NexLog.trace("Install", "clone", "package=${source.packageName} userId=${target.userId} generation=${target.createTime} source=${if (source.fromInstalledPackage) "host" else "document"}") { operation ->
          synchronized(UsersRepository.mutationLock) {
            validateTarget(target)
            operation.step("targetValidated")
            if (target.createTime == 0L) UsersRepository.prepareInstall(target.userId)
            val packages = checkNotNull(NexBoxCore.getBPackageManager().service)
            val option = if (source.fromInstalledPackage) InstallOption.installBySystem()
                else InstallOption.installByStorage()
            val result = source.preparedSession?.commit(target.userId, target.createTime)
                ?: packages.installPackageAsUserIfMatches(
                source.source, option, target.userId, target.createTime, source.packageName
            )
            operation.step("receipt", "success=${result.success} returnedUser=${result.userId} returnedGeneration=${result.userCreateTime} returnedPackage=${result.packageName} reason=${result.msg}")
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
            operation.step("readBackConfirmed", "generation=${receipt.createTime}")
            UsersRepository.notifyChanged()
            receipt
          }
        }

    fun installInNewUser(source: CloneInstallSource): CloneInstallReceipt =
        synchronized(UsersRepository.mutationLock) {
            val userId = UsersRepository.nextId()
            NexLog.i("Install", "action=allocateCloneTarget package=${source.packageName} userId=$userId generation=0")
            install(source, CloneTarget(userId, 0L))
        }

    fun uninstall(packageName: String, target: CloneTarget) = synchronized(UsersRepository.mutationLock) {
      NexLog.trace("Install", "uninstall", "package=$packageName userId=${target.userId} generation=${target.createTime}") {
        require(target.createTime > 0L)
        check(checkNotNull(NexBoxCore.getBPackageManager().service)
            .uninstallPackageAsUserIfMatches(packageName, target.userId, target.createTime)) {
            getString(R.string.user_action_failed)
        }
        UsersRepository.pruneEmptyUser(target)
      }
    }

    fun stop(packageName: String, target: CloneTarget) = synchronized(UsersRepository.mutationLock) {
      NexLog.trace("Install", "stopApp", "package=$packageName userId=${target.userId} generation=${target.createTime}") {
        require(target.createTime > 0L)
        // Read the service receipt directly: the legacy convenience API logs Binder
        // failures and returns void, which made the UI report a stop that never happened.
        check(checkNotNull(NexBoxCore.getBPackageManager().service)
            .stopPackageIfMatches(packageName, target.userId, target.createTime)) {
            getString(R.string.user_action_failed)
        }
      }
    }

    fun clearData(packageName: String, target: CloneTarget) = synchronized(UsersRepository.mutationLock) {
      NexLog.trace("Install", "clearAppData", "package=$packageName userId=${target.userId} generation=${target.createTime}") {
        require(target.createTime > 0L)
        check(checkNotNull(NexBoxCore.getBPackageManager().service)
            .clearPackageIfMatches(packageName, target.userId, target.createTime)) {
            getString(R.string.user_action_failed)
        }
      }
    }
}
