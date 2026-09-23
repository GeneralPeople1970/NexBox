package com.nexbox.app.data

import android.os.DeadObjectException
import com.nexbox.app.app.AppManager
import com.nexbox.app.app.AppFreezeManager
import com.nexbox.app.util.NexLog
import top.niunaijun.blackbox.fake.frameworks.BUserManager
import top.niunaijun.blackbox.core.system.user.BUserInfo

/** Host mutations share one boundary; the core validates generation and emptiness atomically. */
object UsersRepository {
    // BlackManager throttles service creation for 50 ms. After Binder death, allow
    // that window and asynchronous death notifications to settle before one retry.
    private const val RECONNECT_DELAY_MS = 100L
    val mutationLock = Any()
    private fun service() = checkNotNull(BUserManager.get().service) { "User service unavailable" }

    fun users(): List<BUserInfo> = readUserServiceWithSingleReconnect(
        read = { checkNotNull(service().users) { "User list unavailable" } },
        invalidate = {
            NexLog.w("Users", "action=listUsers stage=binderReconnect retry=1 delayMs=$RECONNECT_DELAY_MS")
            BUserManager.get().clearServiceCache()
            Thread.sleep(RECONNECT_DELAY_MS)
        }
    ).filterNotNull().sortedBy { it.id }.also { NexLog.d("Users", "action=listUsers count=${it.size}") }

    fun nextId(): Int = firstAvailableUserId(users().map { it.id })

    fun rename(user: BUserInfo, name: String) = synchronized(mutationLock) {
      NexLog.trace("Users", "rename", "userId=${user.id} generation=${user.createTime} nameLength=${name.length}") {
        check(service().renameUser(user.id, user.createTime, name)) { "User changed or rename failed" }
      }
    }

    fun delete(user: BUserInfo) = synchronized(mutationLock) {
      NexLog.trace("Users", "delete", "userId=${user.id} generation=${user.createTime}") { operation ->
        check(service().deleteUserIfMatches(user.id, user.createTime, false)) { "User changed or deletion failed" }
        operation.step("coreDeleted")
        clearHostState(user.id, user.createTime)
      }
    }

    fun pruneEmptyUsers(candidates: List<BUserInfo>? = null) = synchronized(mutationLock) {
      NexLog.trace("Users", "pruneEmptyUsers") { operation ->
        for (user in candidates ?: users()) {
            val removed = service().deleteUserIfMatches(user.id, user.createTime, true)
            operation.step("candidate", "userId=${user.id} generation=${user.createTime} removed=$removed")
            if (removed) clearHostState(user.id, user.createTime)
        }
      }
    }

    fun pruneEmptyUser(target: CloneTarget) = synchronized(mutationLock) {
      NexLog.trace("Users", "pruneEmptyUser", "userId=${target.userId} generation=${target.createTime}") { operation ->
        if (target.createTime > 0 && service().deleteUserIfMatches(target.userId, target.createTime, true)) {
            operation.step("removed")
            clearHostState(target.userId, target.createTime)
        } else operation.step("retained", "reason=nonempty_or_generation_changed")
      }
    }

    fun prepareInstall(userId: Int) {
        if (service().getUserInfo(userId) == null) clearHostState(userId)
    }

    private fun clearHostState(userId: Int, createTime: Long? = null) = NexLog.trace("Users", "clearHostState", "userId=$userId generation=$createTime") { operation ->
        check(FakeLocationPrefs.clearUser(userId, createTime)) { "Could not clear location preferences" }
        operation.step("locationPreferencesCleared")
        // Legacy host keys have no generation. Do not erase metadata already written
        // for a concurrently recreated profile after the guarded core deletion.
        val current = service().getUserInfo(userId)
        if (createTime != null && current != null && current.createTime != createTime) {
            operation.step("retainedNewGeneration", "actualGeneration=${current.createTime}")
            return@trace
        }
        check(AppManager.mRemarkSharedPreferences.edit()
            .remove("Remark$userId").remove("AppList$userId").commit()) { "Could not clear user preferences" }
        AppFreezeManager.clearUser(userId)
        operation.step("hostPreferencesCleared")
    }
}

/** Only retry reads: a dead Binder can leave a mutation's outcome unknown. */
internal fun <T> readUserServiceWithSingleReconnect(read: () -> T, invalidate: () -> Unit): T =
    try {
        read()
    } catch (_: DeadObjectException) {
        invalidate()
        // The caller obtains the service again; a second failure must remain visible.
        read()
    }

internal fun firstAvailableUserId(ids: List<Int>): Int {
    val used = ids.toHashSet()
    var candidate = 0
    while (candidate in used) candidate++
    return candidate
}
