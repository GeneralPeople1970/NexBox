package com.nexbox.app.data

import androidx.lifecycle.MutableLiveData
import top.niunaijun.blackbox.BlackBoxCore
import com.nexbox.app.R
import com.nexbox.app.app.AppManager
import com.nexbox.app.bean.GmsBean
import com.nexbox.app.bean.GmsInstallBean
import com.nexbox.app.util.getString
import com.nexbox.app.util.NexLog


class GmsRepository {


    fun getGmsInstalledList(mInstalledLiveData: MutableLiveData<List<GmsBean>>) {
        val userList = arrayListOf<GmsBean>()

        BlackBoxCore.get().users.forEach {
            val userId = it.id
            val userName =
                AppManager.mRemarkSharedPreferences.getString("Remark$userId", "User $userId") ?: ""
            val isInstalled = BlackBoxCore.get().isInstallGms(userId)
            val hasTraces = BlackBoxCore.get().hasGmsTraces(userId)
            val bean = GmsBean(userId, userName, isInstalled, hasTraces)
            userList.add(bean)
        }

        mInstalledLiveData.postValue(userList)
        userList.forEach { NexLog.d("GMS", "action=readState userId=${it.userId} installed=${it.isInstalled} traces=${it.hasTraces}") }
        NexLog.d("GMS", "action=listProfiles count=${userList.size}")
    }

    fun installGms(
        userID: Int,
        mUpdateInstalledLiveData: MutableLiveData<GmsInstallBean>
    ) {
        val installResult = installCore(userID)

        val installedNow = BlackBoxCore.get().isInstallGms(userID)
        val hasTracesNow = BlackBoxCore.get().hasGmsTraces(userID)

        val result = if (installResult.success) {
            getString(R.string.install_success)
        } else {
            getString(R.string.install_fail, installResult.msg)
        }

        val bean = GmsInstallBean(userID, installResult.success, result, installedNow, hasTracesNow)
        mUpdateInstalledLiveData.postValue(bean)
    }

    fun uninstallGms(
        userID: Int,
        mUpdateInstalledLiveData: MutableLiveData<GmsInstallBean>
    ) {
        var isSuccess = false
        if (BlackBoxCore.get().isInstallGms(userID)) {
            isSuccess = uninstallCore(userID)
        }

        val installedNow = BlackBoxCore.get().isInstallGms(userID)
        val hasTracesNow = BlackBoxCore.get().hasGmsTraces(userID)

        val result = if (isSuccess) {
            getString(R.string.uninstall_success)
        } else {
            getString(R.string.uninstall_fail)
        }

        val bean = GmsInstallBean(userID, isSuccess, result, installedNow, hasTracesNow)

        mUpdateInstalledLiveData.postValue(bean)
    }

    fun wipeGms(
        userID: Int,
        mUpdateInstalledLiveData: MutableLiveData<GmsInstallBean>
    ) {
        val isSuccess = wipeCore(userID)

        val installedNow = BlackBoxCore.get().isInstallGms(userID)
        val hasTracesNow = BlackBoxCore.get().hasGmsTraces(userID)

        val result = if (isSuccess) {
            getString(R.string.uninstall_success)
        } else {
            getString(R.string.uninstall_fail)
        }

        val bean = GmsInstallBean(userID, isSuccess, result, installedNow, hasTracesNow)
        mUpdateInstalledLiveData.postValue(bean)
    }

    fun getGmsInstalledListSync(): List<GmsBean> {
        val userList = arrayListOf<GmsBean>()
        val users = BlackBoxCore.get().users
        if (users.isEmpty()) {
            userList.add(GmsBean(0, "User 0", BlackBoxCore.get().isInstallGms(0), BlackBoxCore.get().hasGmsTraces(0)))
        } else {
            users.forEach {
                val userId = it.id
                val userName = AppManager.mRemarkSharedPreferences.getString("Remark$userId", "User $userId") ?: "User $userId"
                val isInstalled = BlackBoxCore.get().isInstallGms(userId)
                val hasTraces = BlackBoxCore.get().hasGmsTraces(userId)
                userList.add(GmsBean(userId, userName, isInstalled, hasTraces))
            }
        }
        userList.forEach { NexLog.d("GMS", "action=readState userId=${it.userId} installed=${it.isInstalled} traces=${it.hasTraces}") }
        NexLog.d("GMS", "action=listProfiles count=${userList.size}")
        return userList
    }

    fun installGms(userID: Int) {
        installCore(userID)
    }

    fun uninstallGms(userID: Int) {
        if (BlackBoxCore.get().isInstallGms(userID)) {
            uninstallCore(userID)
        } else {
            NexLog.w("GMS", "action=uninstall userId=$userID skipped=not_installed")
        }
    }

    fun clearGmsData(userID: Int) {
        wipeCore(userID)
    }

    private fun installCore(userId: Int) = NexLog.trace("GMS", "install", "userId=$userId") { operation ->
        BlackBoxCore.get().installGms(userId).also {
            operation.finish(it.success, "reason=${it.msg}")
        }
    }
    private fun uninstallCore(userId: Int) = NexLog.trace("GMS", "uninstall", "userId=$userId") { operation ->
        BlackBoxCore.get().uninstallGms(userId).also { operation.finish(it) }
    }
    private fun wipeCore(userId: Int) = NexLog.trace("GMS", "wipe", "userId=$userId") { operation ->
        BlackBoxCore.get().wipeGms(userId).also { operation.finish(it) }
    }
}
