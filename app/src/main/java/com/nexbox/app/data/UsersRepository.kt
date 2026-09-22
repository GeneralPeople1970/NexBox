package com.nexbox.app.data

import android.os.DeadObjectException
import com.nexbox.app.app.AppManager
import com.nexbox.app.app.AppFreezeManager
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
            BUserManager.get().clearServiceCache()
            Thread.sleep(RECONNECT_DELAY_MS)
        }
    ).filterNotNull().sortedBy { it.id }

    fun nextId(): Int = firstAvailableUserId(users().map { it.id })

    fun rename(user: BUserInfo, name: String) = synchronized(mutationLock) {
        check(service().renameUser(user.id, user.createTime, name)) { "User changed or rename failed" }
    }

    fun delete(user: BUserInfo) = synchronized(mutationLock) {
        check(service().deleteUserIfMatches(user.id, user.createTime, false)) { "User changed or deletion failed" }
        clearHostState(user.id, user.createTime)
    }

    fun pruneEmptyUsers(candidates: List<BUserInfo>? = null) = synchronized(mutationLock) {
        for (user in candidates ?: users()) {
            if (service().deleteUserIfMatches(user.id, user.createTime, true)) clearHostState(user.id, user.createTime)
        }
    }

    fun pruneEmptyUser(target: CloneTarget) = synchronized(mutationLock) {
        if (target.createTime > 0 && service().deleteUserIfMatches(target.userId, target.createTime, true)) {
            clearHostState(target.userId, target.createTime)
        }
    }

    fun prepareInstall(userId: Int) {
        if (service().getUserInfo(userId) == null) clearHostState(userId)
    }

    private fun clearHostState(userId: Int, createTime: Long? = null) {
        check(FakeLocationPrefs.clearUser(userId, createTime)) { "Could not clear location preferences" }
        // Legacy host keys have no generation. Do not erase metadata already written
        // for a concurrently recreated profile after the guarded core deletion.
        val current = service().getUserInfo(userId)
        if (createTime != null && current != null && current.createTime != createTime) return
        check(AppManager.mRemarkSharedPreferences.edit()
            .remove("Remark$userId").remove("AppList$userId").commit()) { "Could not clear user preferences" }
        AppFreezeManager.clearUser(userId)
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
