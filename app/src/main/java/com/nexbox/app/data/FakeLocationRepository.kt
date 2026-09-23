package com.nexbox.app.data

import com.nexbox.app.util.NexLog

import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import top.niunaijun.blackbox.fake.frameworks.BPackageManager

/**
 * Applies one coordinate to this profile's packages using OWN_MODE. The service's GLOBAL_MODE is
 * process-wide and must not be used for per-profile UI choices. All calls belong on an IO thread.
 *
 * A batch succeeds only after every package write/read-back and preference commit succeeds.
 * Failure is explicit; touched packages are restored best-effort and preferences keep the old state.
 */
class FakeLocationRepository internal constructor(
    private val backend: FakeLocationBackend,
    private val preferences: FakeLocationStateStore
) {
    constructor() : this(BinderFakeLocationBackend(), FakeLocationPrefs.stateStore)

    /** Number of packages confirmed applied, or -1 when the operation could not be confirmed. */
    fun applyGlobalLocation(userId: Int, latitude: Double, longitude: Double): Int {
        val point = FakeLocationPoint(latitude, longitude)
        if (userId < 0 || !point.isValid) {
            NexLog.w("Location", "action=apply rejected=invalid_parameters userId=$userId")
            return -1
        }
        return updateUser(userId, point, enabled = true)
    }

    /** Retains the last selected point; false leaves the previous preference enabled state intact. */
    fun clearGlobalLocation(userId: Int): Boolean =
        userId >= 0 && updateUser(userId, point = null, enabled = false) >= 0

    /** Actual enabled package count, or -1 on an unavailable/incomplete service response. */
    fun enabledAppCount(userId: Int): Int = synchronized(userLock(userId)) {
        try {
            val identity = backend.userIdentity(userId)
            backend.checkAvailable()
            val count = backend.installedPackages(userId).distinct().count {
                backend.read(userId, it).pattern != BLocationManager.CLOSE_MODE
            }
            check(backend.userIdentity(userId) == identity) { "Location user changed" }
            count
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            NexLog.w("Location", "action=enabledAppCount userId=$userId serviceUnavailable=true", error)
            -1
        }
    }

    private fun updateUser(userId: Int, point: FakeLocationPoint?, enabled: Boolean): Int = synchronized(userLock(userId)) {
        val operation = NexLog.operation("Location", "applyProfile", "userId=$userId enabled=$enabled")
        var identity: Long? = null
        var previousPreference: SavedFakeLocation? = null
        var preferenceAttempted = false
        val snapshots = linkedMapOf<String, PackageFakeLocation>()
        val touched = mutableListOf<String>()
        try {
            identity = backend.userIdentity(userId)
            backend.checkAvailable()
            val packages = backend.installedPackages(userId).distinct()
            operation.step("enumerated", "generation=$identity packageCount=${packages.size}")
            previousPreference = preferences.read(userId, identity)
            // Complete the snapshot before touching any package: a failed enumeration/read is not
            // an empty, successfully disabled profile.
            packages.forEach { snapshots[it] = backend.read(userId, it) }
            for (pkg in packages) {
                val previous = snapshots.getValue(pkg)
                val desired = if (enabled) PackageFakeLocation(BLocationManager.OWN_MODE, point)
                    else previous.copy(pattern = BLocationManager.CLOSE_MODE)
                // Include the failing package: a remote call may apply its mutation before dying.
                touched += pkg
                backend.write(userId, identity, pkg, desired)
                check(backend.read(userId, pkg) == desired) { "Location write was not confirmed" }
                operation.step("packageConfirmed", "package=$pkg generation=$identity")
            }
            check(backend.userIdentity(userId) == identity) { "Location user changed" }
            preferenceAttempted = true
            val nextPreference = if (enabled) SavedFakeLocation(true, point)
                else previousPreference.copy(enabled = false)
            check(preferences.save(userId, identity, nextPreference)) { "Could not save location preferences" }
            check(backend.userIdentity(userId) == identity) { "Location user changed" }
            operation.finish(detail = "generation=$identity confirmedPackages=${packages.size}")
            packages.size
        } catch (failure: Exception) {
            var cancellation = failure as? CancellationException
            var rollbackFailures = 0
            operation.step("rollbackStart", "generation=$identity touchedPackages=${touched.size} reason=${failure.javaClass.simpleName}")
            if (identity != null) {
                for (pkg in touched.asReversed()) {
                    try {
                        // The service rejects this restore if the numeric id has been recycled.
                        backend.write(userId, identity, pkg, snapshots.getValue(pkg))
                    } catch (cancelled: CancellationException) {
                        if (cancellation == null) cancellation = cancelled
                    } catch (error: Exception) {
                        rollbackFailures++
                        NexLog.w("Location", "op=${operation.id} action=rollback package=$pkg userId=$userId generation=$identity", error)
                        // Still report failure; never claim all packages are back to the old state.
                    }
                }
                if (preferenceAttempted && previousPreference != null) {
                    try {
                        if (!preferences.save(userId, identity, previousPreference)) {
                            rollbackFailures++
                            NexLog.w("Location", "op=${operation.id} action=rollbackPreferences userId=$userId generation=$identity success=false")
                        }
                    } catch (cancelled: CancellationException) {
                        if (cancellation == null) cancellation = cancelled
                    } catch (error: Exception) {
                        rollbackFailures++
                        NexLog.w("Location", "op=${operation.id} action=rollbackPreferences userId=$userId generation=$identity", error)
                        // Generation-scoped keys cannot overwrite the new profile's preferences.
                    }
                }
            }
            operation.fail(failure, "generation=$identity touchedPackages=${touched.size} rollbackFailures=$rollbackFailures")
            cancellation?.let { throw it }
            -1
        }
    }

    companion object {
        private val userLocks = ConcurrentHashMap<Int, Any>()
        private fun userLock(userId: Int) = userLocks.getOrPut(userId) { Any() }
    }
}

internal data class FakeLocationPoint(val latitude: Double, val longitude: Double) {
    val isValid: Boolean
        get() = latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0
}

internal data class PackageFakeLocation(val pattern: Int, val point: FakeLocationPoint?)

internal interface FakeLocationBackend {
    fun userIdentity(userId: Int): Long
    fun checkAvailable()
    fun installedPackages(userId: Int): List<String>
    fun read(userId: Int, packageName: String): PackageFakeLocation
    fun write(userId: Int, createTime: Long, packageName: String, state: PackageFakeLocation)
}

/** Use Binder interfaces directly: the legacy BLocationManager convenience methods swallow errors. */
private class BinderFakeLocationBackend : FakeLocationBackend {
    private fun locationService() = checkNotNull(BLocationManager.get().service) { "Location service unavailable" }

    override fun userIdentity(userId: Int): Long =
        checkNotNull(FakeLocationPrefs.userIdentity(userId)) { "Location user unavailable" }

    override fun checkAvailable() {
        check(locationService().asBinder().pingBinder()) { "Location service unavailable" }
    }

    override fun installedPackages(userId: Int): List<String> {
        val service = checkNotNull(BPackageManager.get().service) { "Package service unavailable" }
        val apps = checkNotNull(service.getInstalledApplications(0, userId)) { "Package list unavailable" }
        return apps.map { app ->
            checkNotNull(app?.packageName?.takeIf { it.isNotBlank() }) { "Incomplete package list" }
        }
    }

    override fun read(userId: Int, packageName: String): PackageFakeLocation {
        val service = locationService()
        val pattern = service.getPattern(userId, packageName)
        check(pattern in BLocationManager.CLOSE_MODE..BLocationManager.OWN_MODE) { "Unknown location mode" }
        val own = service.getOwnLocation(userId, packageName)
        return PackageFakeLocation(pattern, own?.let { FakeLocationPoint(it.latitude, it.longitude) })
    }

    override fun write(userId: Int, createTime: Long, packageName: String, state: PackageFakeLocation) {
        val location = state.point?.let { BLocation(it.latitude, it.longitude) }
        locationService().setLocationAndPattern(userId, createTime, packageName, location, state.pattern)
    }
}
