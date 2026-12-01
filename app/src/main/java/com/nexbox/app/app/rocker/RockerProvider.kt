package com.nexbox.app.app.rocker

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.nexbox.app.data.FakeLocationRepository
import com.nexbox.app.data.LocationRockerSettings
import com.nexbox.app.data.LocationRockerSessions
import com.nexbox.core.utils.compat.BundleCompat
import com.nexbox.core.NexBoxCore
import com.nexbox.core.fake.frameworks.BActivityManager
import com.nexbox.core.media.NexBoxMediaContract

/** The host main process alone owns the location preference cache. */
class RockerProvider : ContentProvider() {
    private val repository by lazy { FakeLocationRepository() }
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        check(Binder.getCallingUid() == NexBoxCore.getHostUid())
        val callerPid = Binder.getCallingPid()
        val identity = Binder.clearCallingIdentity()
        try {
            val owner = checkNotNull(BActivityManager.get().service?.resolveMediaCreationOwner(callerPid))
            val user = owner.getInt(NexBoxMediaContract.COL_OWNER_USER_ID, -1)
            val generation = owner.getLong(NexBoxMediaContract.COL_OWNER_USER_GENERATION, 0)
            val pkg = checkNotNull(owner.getString(NexBoxMediaContract.COL_OWNER_PACKAGE_NAME))
            if (method == "state") {
                val state = LocationRockerSettings.loadState(repository, user, pkg, generation)
                return Bundle().apply {
                    putBoolean("success", state.effectiveEnabled)
                    putString("settingsVersion", state.rockerVersion)
                    putAll(LocationRockerSettings.read().bundle())
                }
            }
            val request = extras ?: Bundle()
            val session = request.getString("session").orEmpty()
            return when (method) {
                "open" -> LocationRockerSessions.open(repository, callerPid, user, generation, pkg,
                    checkNotNull(BundleCompat.getBinder(request, "ownerToken")),
                    checkNotNull(BundleCompat.getBinder(request, "activityToken")),
                    checkNotNull(BundleCompat.getBinder(request, "lifetime")))
                "refresh" -> LocationRockerSessions.refresh(session, callerPid)
                "heartbeat" -> LocationRockerSessions.heartbeat(session, callerPid,
                    request.getString("settingsVersion").orEmpty())
                "tick" -> LocationRockerSessions.tick(repository, session, callerPid, request.getString("settingsVersion").orEmpty(),
                    request.getLong("sequence", -1), request.getFloat("angle", Float.NaN), request.getFloat("strength", Float.NaN), request.getBoolean("locked"))
                "close" -> { val stopped = LocationRockerSessions.close(session, callerPid)
                    Bundle().apply { putBoolean("success", stopped); putBoolean("retired", true); putBoolean("stopConfirmed", stopped) } }
                "position" -> {
                    LocationRockerSessions.refresh(session, callerPid)
                    val baseX = request.getFloat("baseX", Float.NaN)
                    val baseY = request.getFloat("baseY", Float.NaN)
                    val saved = LocationRockerSettings.update {
                        it.copy(
                            baseX = baseX,
                            baseY = baseY,
                            positionRevision = com.nexbox.app.data.LocationRockerPositionPolicy.nextRevision(
                                it.baseX, it.baseY, baseX, baseY, it.positionRevision
                            )
                        )
                    }
                    check(saved.saved) { "Rocker base position was not saved" }
                    Bundle().apply { putBoolean("success", true) }
                }
                "speed" -> {
                    LocationRockerSessions.refresh(session, callerPid)
                    val result = LocationRockerSettings.update { it.copy(speedKmh = request.getFloat("speedKmh", Float.NaN)) }
                    check(result.saved) { "Rocker speed was not saved" }
                    LocationRockerSessions.refresh(session, callerPid)
                }
                else -> throw IllegalArgumentException("Unknown rocker operation")
            }
        } finally { Binder.restoreCallingIdentity(identity) }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
}
