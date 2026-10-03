package com.nexbox.app.data

import com.nexbox.core.NexBoxCore
import com.nexbox.app.bean.GmsBean
import com.nexbox.app.util.NexLog


class GmsRepository {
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
