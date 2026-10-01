package com.nexbox.app.data

import androidx.lifecycle.MutableLiveData
import com.nexbox.core.NexBoxCore
import com.nexbox.app.R
import com.nexbox.app.bean.GmsBean
import com.nexbox.app.bean.GmsInstallBean
import com.nexbox.app.util.getString
import com.nexbox.app.util.NexLog


class GmsRepository {


    fun getGmsInstalledList(mInstalledLiveData: MutableLiveData<List<GmsBean>>) {
        mInstalledLiveData.postValue(getGmsInstalledListSync())
    }

    fun installGms(
        userID: Int,
        mUpdateInstalledLiveData: MutableLiveData<GmsInstallBean>
    ) {
        val installResult = installCore(userID)

        val installedNow = NexBoxCore.get().isInstallGms(userID)
        val hasTracesNow = NexBoxCore.get().hasGmsTraces(userID)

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
        if (NexBoxCore.get().isInstallGms(userID)) {
            isSuccess = uninstallCore(userID)
        }

        val installedNow = NexBoxCore.get().isInstallGms(userID)
        val hasTracesNow = NexBoxCore.get().hasGmsTraces(userID)

        val result = if (isSuccess) {
            getString(R.string.uninstall_success)
        } else {
            getString(R.string.uninstall_fail)
        }

        val bean = GmsInstallBean(userID, isSuccess, result, installedNow, hasTracesNow)

        mUpdateInstalledLiveData.postValue(bean)
    }

    fun wipeGms(
        target: CloneTarget,
        mUpdateInstalledLiveData: MutableLiveData<GmsInstallBean>
    ) {
        val userID = target.userId
        val isSuccess = resetCore(target)

        val installedNow = NexBoxCore.get().isInstallGms(userID)
        val hasTracesNow = NexBoxCore.get().hasGmsTraces(userID)

        val result = if (isSuccess) {
            getString(R.string.gms_reset_success)
        } else {
            getString(R.string.gms_reset_failed)
        }

        val bean = GmsInstallBean(userID, isSuccess, result, installedNow, hasTracesNow)
        mUpdateInstalledLiveData.postValue(bean)
    }

    fun getGmsInstalledListSync(): List<GmsBean> {
        val userList = UsersRepository.cloneGroups().map { user ->
            val userId = user.id
            GmsBean(userId, UsersRepository.displayName(user),
                NexBoxCore.get().isInstallGms(userId), NexBoxCore.get().hasGmsTraces(userId))
        }
        userList.forEach { NexLog.d("GMS", "action=readState userId=${it.userId} installed=${it.isInstalled} traces=${it.hasTraces}") }
        NexLog.d("GMS", "action=listProfiles count=${userList.size}")
        return userList
    }

    fun installGms(userID: Int): Boolean = installCore(userID).success

    fun uninstallGms(userID: Int): Boolean {
        return if (NexBoxCore.get().isInstallGms(userID)) {
            uninstallCore(userID)
        } else {
            NexLog.w("GMS", "action=uninstall userId=$userID skipped=not_installed")
            true
        }
    }

    fun resetGmsEnvironment(target: CloneTarget): Boolean = resetCore(target)

    private fun installCore(userId: Int) = NexLog.trace("GMS", "install", "userId=$userId") { operation ->
        NexBoxCore.get().installGms(userId).also {
            operation.finish(it.success, "reason=${it.msg}")
        }
    }
    private fun uninstallCore(userId: Int) = NexLog.trace("GMS", "uninstall", "userId=$userId") { operation ->
        NexBoxCore.get().uninstallGms(userId).also { operation.finish(it) }
    }
    private fun resetCore(target: CloneTarget) = NexLog.trace("GMS", "resetEnvironment",
        "userId=${target.userId} generation=${target.createTime}") { operation ->
        NexBoxCore.get().resetGmsEnvironmentIfMatches(target.userId, target.createTime).also { operation.finish(it) }
    }
}
