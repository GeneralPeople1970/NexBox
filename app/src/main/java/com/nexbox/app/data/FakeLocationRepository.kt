package com.nexbox.app.data

import com.nexbox.app.util.NexLog

import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import com.nexbox.core.entity.location.BLocation
import com.nexbox.core.fake.frameworks.BLocationManager
import com.nexbox.core.fake.frameworks.BPackageManager

/**
 * Applies group defaults and independent app locations to selected packages using OWN_MODE. The
 * service's GLOBAL_MODE is process-wide and must not be used for per-profile UI choices. All calls
 * belong on an IO thread. App edits only touch that package; group edits preserve app overrides.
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
    fun applyGlobalLocation(userId: Int, latitude: Double, longitude: Double, expectedCreateTime: Long? = null): Int {
        val point = FakeLocationPoint(latitude, longitude)
        if (userId < 0 || !point.isValid) {
            NexLog.w("Location", "action=apply rejected=invalid_parameters userId=$userId")
            return -1
        }
        return updateUser(userId, point, enabled = true, expectedIdentity = expectedCreateTime)
    }

    /** Retains the last selected point; false leaves the previous preference enabled state intact. */
    fun clearGlobalLocation(userId: Int, expectedCreateTime: Long? = null): Boolean =
        userId >= 0 && updateUser(userId, point = null, enabled = false, expectedIdentity = expectedCreateTime) >= 0

    /** Saving an editor draft must not implicitly enable a previously disabled group. */
    fun saveGlobalPoint(userId: Int, createTime: Long, latitude: Double, longitude: Double): Boolean {
        val point = FakeLocationPoint(latitude, longitude)
        return userId >= 0 && createTime > 0L && point.isValid &&
            updateUser(userId, point, enabled = null, expectedIdentity = createTime) >= 0
    }

    /** Restores both inherited and independent saved locations without changing either setting. */
    fun reconcileLocations(userId: Int, createTime: Long): Boolean =
        userId >= 0 && createTime > 0L && updateUser(userId, point = null, enabled = null,
            expectedIdentity = createTime) >= 0

    /** A snapshot is tied to the actual user generation, not just its recyclable numeric id. */
    fun loadScope(userId: Int): FakeLocationScopeSnapshot = synchronized(userLock(userId)) {
        require(userId >= 0)
        val identity = backend.userIdentity(userId)
        backend.checkAvailable()
        val apps = backend.scopeApps(userId)
        val saved = preferences.read(userId, identity)
        val available = apps.mapTo(linkedSetOf()) { it.packageName }
        check(backend.userIdentity(userId) == identity) { "Location user changed" }
        FakeLocationScopeSnapshot(
            createTime = identity,
            apps = apps,
            selectedPackages = (saved.scopePackages ?: available).intersect(available),
            enabled = saved.enabled,
            point = saved.point?.let { it.latitude to it.longitude },
            independentPackages = saved.appLocations.keys.intersect(available)
        )
    }

    fun loadAppLocation(userId: Int, packageName: String, createTime: Long): FakeLocationAppSnapshot =
        synchronized(userLock(userId)) {
            require(userId >= 0 && packageName.isNotBlank() && createTime > 0L)
            val identity = backend.userIdentity(userId)
            check(identity == createTime) { "Location user changed" }
            backend.checkAvailable()
            val app = checkNotNull(backend.scopeApps(userId).firstOrNull { it.packageName == packageName }) {
                "Location app is no longer available"
            }
            val saved = preferences.read(userId, identity)
            val location = saved.appLocations[packageName] ?: SavedAppFakeLocation(saved.enabled, saved.point)
            check(backend.userIdentity(userId) == identity) { "Location user changed" }
            FakeLocationAppSnapshot(
                createTime = identity,
                app = app,
                selected = saved.scopePackages?.contains(packageName) != false,
                independent = packageName in saved.appLocations,
                enabled = location.enabled,
                point = location.point?.let { it.latitude to it.longitude }
            )
        }

    /** Saving an app never silently changes its scope selection, matching device-profile editing. */
    fun applyAppLocation(userId: Int, packageName: String, createTime: Long,
                         latitude: Double, longitude: Double): Boolean {
        val point = FakeLocationPoint(latitude, longitude)
        if (userId < 0 || packageName.isBlank() || createTime <= 0L || !point.isValid) return false
        return updateUser(userId, point = null, enabled = null, expectedIdentity = createTime,
            appUpdate = AppLocationUpdate(packageName, point, enabled = true)) >= 0
    }

    /** An edited app point becomes independent while retaining its current enable/scope state. */
    fun saveAppPoint(userId: Int, packageName: String, createTime: Long,
                     latitude: Double, longitude: Double): Boolean {
        val point = FakeLocationPoint(latitude, longitude)
        return userId >= 0 && packageName.isNotBlank() && createTime > 0L && point.isValid &&
            updateUser(userId, point = null, enabled = null, expectedIdentity = createTime,
                appUpdate = AppLocationUpdate(packageName, point)) >= 0
    }

    /** Keep the coordinate and an explicit disabled override instead of falling back to the group. */
    fun clearAppLocation(userId: Int, packageName: String, createTime: Long): Boolean =
        userId >= 0 && packageName.isNotBlank() && createTime > 0L &&
            updateUser(userId, point = null, enabled = null, expectedIdentity = createTime,
                appUpdate = AppLocationUpdate(packageName, enabled = false)) >= 0

    fun resetAppLocation(userId: Int, packageName: String, createTime: Long): Boolean =
        userId >= 0 && packageName.isNotBlank() && createTime > 0L &&
            updateUser(userId, point = null, enabled = null, expectedIdentity = createTime,
                appUpdate = AppLocationUpdate(packageName, inherit = true)) >= 0

    /** Scope changes also reconcile running simulation; a removed target receives CLOSE_MODE. */
    fun saveScope(userId: Int, createTime: Long, selectedPackages: Set<String>): Boolean =
        userId >= 0 && createTime > 0L && updateUser(userId, point = null, enabled = null,
            scopePackages = selectedPackages, expectedIdentity = createTime) >= 0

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

    private fun updateUser(
        userId: Int,
        point: FakeLocationPoint?,
        enabled: Boolean?,
        scopePackages: Set<String>? = null,
        expectedIdentity: Long? = null,
        appUpdate: AppLocationUpdate? = null
    ): Int = synchronized(userLock(userId)) {
        val operation = NexLog.operation("Location", "applyProfile", "userId=$userId enabled=$enabled")
        var identity: Long? = null
        var previousPreference: SavedFakeLocation? = null
        var preferenceAttempted = false
        val snapshots = linkedMapOf<String, PackageFakeLocation>()
        val touched = mutableListOf<String>()
        try {
            identity = backend.userIdentity(userId)
            check(expectedIdentity == null || expectedIdentity == identity) { "Location user changed" }
            backend.checkAvailable()
            val packages = backend.installedPackages(userId).distinct()
            val eligible = backend.eligiblePackages(userId).intersect(packages.toSet())
            operation.step("enumerated", "generation=$identity packageCount=${packages.size}")
            val previous = preferences.read(userId, identity)
            previousPreference = previous
            // Preserve existing selections on upgrades. Once first applied/saved, the explicit
            // whitelist does not silently opt newly cloned apps into location simulation.
            val selected = (scopePackages ?: previous.scopePackages ?: eligible).intersect(eligible)
            // Scope only gates application. Deselecting the final app must not erase the saved
            // group switch, so reselecting an app restores its inherited setting as well.
            val nextEnabled = enabled ?: previous.enabled
            val nextPoint = point ?: previous.point
            check(!nextEnabled || nextPoint?.isValid == true) { "No valid simulation location" }
            val appLocations = previous.appLocations.toMutableMap()
            if (appUpdate != null) {
                check(appUpdate.packageName in eligible) { "Location app is no longer available" }
                if (appUpdate.inherit) {
                    appLocations.remove(appUpdate.packageName)
                } else {
                    val previousApp = appLocations[appUpdate.packageName] ?:
                        SavedAppFakeLocation(previous.enabled, previous.point)
                    appLocations[appUpdate.packageName] = previousApp.copy(
                        enabled = appUpdate.enabled ?: previousApp.enabled,
                        point = appUpdate.point ?: previousApp.point
                    ).also { check(it.isValid) { "No valid app simulation location" } }
                }
            }
            val nextPreference = previous.copy(enabled = nextEnabled, point = nextPoint,
                scopePackages = selected, appLocations = appLocations.toMap())
            // Complete the snapshot before touching any package: a failed enumeration/read is not
            // an empty, successfully disabled profile.
            val affectedPackages = appUpdate?.let { listOf(it.packageName) } ?: packages
            affectedPackages.forEach { snapshots[it] = backend.read(userId, it) }
            for (pkg in affectedPackages) {
                val previous = snapshots.getValue(pkg)
                val location = appLocations[pkg] ?: SavedAppFakeLocation(nextEnabled, nextPoint)
                val desired = if (pkg in selected && location.enabled) {
                    check(location.point?.isValid == true) { "No valid simulation location" }
                    PackageFakeLocation(BLocationManager.OWN_MODE, location.point)
                } else previous.copy(pattern = BLocationManager.CLOSE_MODE)
                if (desired == previous) continue
                // Include the failing package: a remote call may apply its mutation before dying.
                touched += pkg
                backend.write(userId, identity, pkg, desired)
                check(backend.read(userId, pkg) == desired) { "Location write was not confirmed" }
                operation.step("packageConfirmed", "package=$pkg generation=$identity")
            }
            check(backend.userIdentity(userId) == identity) { "Location user changed" }
            if (appUpdate != null) {
                check(appUpdate.packageName in backend.eligiblePackages(userId)) { "Location app is no longer available" }
            }
            preferenceAttempted = true
            check(preferences.save(userId, identity, nextPreference)) { "Could not save location preferences" }
            check(backend.userIdentity(userId) == identity) { "Location user changed" }
            val applied = selected.count { pkg -> appLocations[pkg]?.enabled ?: nextEnabled }
            operation.finish(detail = "generation=$identity confirmedPackages=${affectedPackages.size} appliedPackages=$applied")
            applied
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

    private data class AppLocationUpdate(
        val packageName: String,
        val point: FakeLocationPoint? = null,
        val enabled: Boolean? = null,
        val inherit: Boolean = false
    )

    companion object {
        private val userLocks = ConcurrentHashMap<Int, Any>()
        private fun userLock(userId: Int) = userLocks.getOrPut(userId) { Any() }
    }
}

data class FakeLocationScopeSnapshot(
    val createTime: Long,
    val apps: List<ScopeApp>,
    val selectedPackages: Set<String>,
    val enabled: Boolean,
    val point: Pair<Double, Double>?,
    val independentPackages: Set<String> = emptySet()
)

data class FakeLocationAppSnapshot(
    val createTime: Long,
    val app: ScopeApp,
    val selected: Boolean,
    val independent: Boolean,
    val enabled: Boolean,
    val point: Pair<Double, Double>?
)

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
    fun eligiblePackages(userId: Int): Set<String> = installedPackages(userId).toSet()
    fun scopeApps(userId: Int): List<ScopeApp> = eligiblePackages(userId).map { ScopeApp(it, it) }
    fun read(userId: Int, packageName: String): PackageFakeLocation
    fun write(userId: Int, createTime: Long, packageName: String, state: PackageFakeLocation)
}

/** Use Binder interfaces directly: the legacy BLocationManager convenience methods swallow errors. */
private class BinderFakeLocationBackend : FakeLocationBackend {
    private val scopeRepository = ScopeAppRepository()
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

    override fun eligiblePackages(userId: Int): Set<String> = scopeRepository.packageNames(userId)

    override fun scopeApps(userId: Int): List<ScopeApp> = scopeRepository.load(userId)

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
