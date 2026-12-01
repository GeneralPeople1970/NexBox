package com.nexbox.app.data

import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import com.nexbox.app.util.NexLog
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Host process only. Every input/stop/settings transition shares the preference lock. */
internal object LocationRockerSessions {
    private const val UNCONFIRMED_STOP_UNKNOWN_MS = 2_000L
    private data class Session(val id: String, val pid: Int, val user: Int, val generation: Long,
        val pkg: String, val owner: IBinder, val activity: IBinder, val life: IBinder, val target: String,
        var version: String, val death: IBinder.DeathRecipient,
        var sequence: Long = -1, var lastTick: Long = SystemClock.elapsedRealtime(),
        var lastInput: Long = SystemClock.elapsedRealtime(), var speed: Float = 0f,
        var angle: Float = 0f, var locked: Boolean = false)
    private val sessions = linkedMapOf<String, Session>()
    private val unconfirmedStops = UnconfirmedRockerStops()
    private val watchdog = Executors.newSingleThreadScheduledExecutor { Thread(it, "rocker-expiry").apply { isDaemon = true } }
    init { watchdog.scheduleWithFixedDelay({
        synchronized(LocationRockerSettings.lock) {
            val now = SystemClock.elapsedRealtime()
            sessions.values.toList().filter {
                now - it.lastInput > 900 || !it.life.isBinderAlive || !it.owner.isBinderAlive || !it.activity.isBinderAlive
            }
                .forEach { retire(it, "lease_expired") }
        }
    }, 500, 500, TimeUnit.MILLISECONDS) }

    fun open(repository: FakeLocationRepository, pid: Int, user: Int, generation: Long, pkg: String,
        owner: IBinder, activity: IBinder, life: IBinder): Bundle = synchronized(LocationRockerSettings.lock) {
        require(pid > 0 && user >= 0 && generation > 0L && pkg.isNotBlank()) { "Invalid rocker owner" }
        check(owner.isBinderAlive) { "Rocker process expired" }
        val state = LocationRockerSettings.loadState(repository, user, pkg, generation)
        check(state.effectiveEnabled) { "Rocker is outside enabled simulation scope" }
        val target = "$user:$generation:" + if (state.independent) pkg else "group"
        sessions.values.toList().filter { it.pid == pid || it.target == target }.forEach { retire(it, "control_replaced") }
        check(sessions.size < 64) { "Too many rocker controls" }
        val id = UUID.randomUUID().toString()
        val death = IBinder.DeathRecipient { synchronized(LocationRockerSettings.lock) { sessions[id]?.let { retire(it, "owner_died") } } }
        life.linkToDeath(death, 0)
        try { activity.linkToDeath(death, 0) } catch (failure: Exception) {
            life.unlinkToDeath(death, 0)
            throw failure
        }
        val session = Session(id, pid, user, generation, pkg, owner, activity, life, target, LocationRockerSettings.versionLocked(), death)
        sessions[id] = session
        bundle(session).putStringValue("session", id)
    }
    private fun Bundle.putStringValue(key: String, value: String): Bundle { putString(key, value); return this }
    fun refresh(id: String, pid: Int): Bundle = synchronized(LocationRockerSettings.lock) { bundle(requireSession(id, pid)) }
    fun heartbeat(id: String, pid: Int, version: String): Bundle = synchronized(LocationRockerSettings.lock) {
        val session = requireSession(id, pid)
        check(version == session.version && version == LocationRockerSettings.versionLocked()) { "Rocker settings changed" }
        session.lastInput = SystemClock.elapsedRealtime()
        bundle(session)
    }
    fun tick(repository: FakeLocationRepository, id: String, pid: Int, version: String, sequence: Long,
        angle: Float, strength: Float, locked: Boolean): Bundle = synchronized(LocationRockerSettings.lock) {
        val session = requireSession(id, pid)
        require(sequence > session.sequence && angle.isFinite() && angle in 0f..360f && strength.isFinite() && strength in 0f..1f)
        check(version == session.version && version == LocationRockerSettings.versionLocked()) { "Rocker settings changed" }
        session.sequence = sequence
        val state = LocationRockerSettings.loadState(repository, session.user, session.pkg, session.generation)
        val target = "${session.user}:${session.generation}:" + if (state.independent) session.pkg else "group"
        if (!state.effectiveEnabled || target != session.target) { retire(session, "scope_changed"); error("Rocker scope changed") }
        val now = SystemClock.elapsedRealtime()
        val elapsed = (now - session.lastTick).coerceIn(0L, 250L)
        session.lastInput = now
        if (now - session.lastTick < 100 && strength > 0f) return@synchronized bundle(session)
        session.lastTick = now
        val settings = LocationRockerSettings.readLocked()
        val speed = settings.speedKmh / 3.6f * strength
        val distance = (speed * elapsed / 1000f).coerceAtMost(4f)
        try {
            check(repository.moveRockerMotion(session.user, session.generation, session.pkg, angle, distance, speed,
                session.pid, session.owner, session.activity)) {
                "Rocker motion was not confirmed"
            }
            unconfirmedStops.clear(session.target)
            if (session.speed == 0f && speed > 0f) event(session, "started")
            if (session.speed > 0f && speed == 0f) event(session, "stopped")
            if (session.locked != locked) event(session, if (locked) "locked" else "unlocked")
            session.speed = speed; session.angle = angle; session.locked = locked
            bundle(session)
        } catch (failure: Exception) { retire(session, "motion_failed"); throw failure }
    }
    fun close(id: String, pid: Int): Boolean = synchronized(LocationRockerSettings.lock) {
        sessions[id]?.let { check(it.pid == pid); retire(it, "control_closed") } ?: false
    }
    fun runtime(user: Int, generation: Long, pkg: String): Bundle = synchronized(LocationRockerSettings.lock) {
        val repository = FakeLocationRepository()
        sessions.values.toList().filter {
            SystemClock.elapsedRealtime() - it.lastInput > 900 || !it.life.isBinderAlive || !it.owner.isBinderAlive || !it.activity.isBinderAlive
        }
            .forEach { retire(it, "lease_expired") }
        val state = repository.loadRockerState(user, pkg, generation)
        val target = "$user:$generation:" + if (state.independent) pkg else "group"
        if (unconfirmedStops.isUnknown(target, SystemClock.elapsedRealtime())) {
            return@synchronized Bundle().apply { putBoolean("known", false) }
        }
        if (!state.effectiveEnabled) return@synchronized idleRuntime()
        val own = sessions.values.firstOrNull { it.target == target }
        if (own != null) {
            val ownerState = repository.loadRockerState(own.user, own.pkg, own.generation)
            val ownerTarget = "${own.user}:${own.generation}:" + if (ownerState.independent) own.pkg else "group"
            if (!ownerState.effectiveEnabled || ownerTarget != own.target) retire(own, "runtime_scope_changed")
        }
        val active = sessions.values.firstOrNull { it.target == target }
        active?.let { runtimeBundle(it, pkg) } ?: idleRuntime()
    }
    fun singleMove(repository: FakeLocationRepository, user: Int, generation: Long, pkg: String, angle: Float, distance: Float): Boolean {
        require(distance.isFinite() && distance in 0f..2.5f)
        val state = repository.loadRockerState(user, pkg, generation)
        val target = "$user:$generation:" + if (state.independent) pkg else "group"
        check(sessions.values.none { it.target == target }) { "A foreground rocker owns this location target" }
        val moved = repository.moveRockerMotion(user, generation, pkg, angle, distance, 0f, 0, null, null)
        if (moved) unconfirmedStops.clear(target)
        return moved
    }
    fun settingsChanged(previous: RockerPreferences, next: RockerPreferences) {
        if (LocationRockerSettingsChangePolicy.canRefreshSession(previous, next)) {
            sessions.values.forEach { it.version = LocationRockerSettings.versionLocked(); it.lastTick = SystemClock.elapsedRealtime() }
        } else sessions.values.toList().forEach { retire(it, "settings_changed") }
    }
    private fun requireSession(id: String, pid: Int) = checkNotNull(sessions[id]) { "Rocker control expired" }.also {
        check(it.pid == pid && it.life.isBinderAlive && it.owner.isBinderAlive && it.activity.isBinderAlive) { "Rocker owner expired" }
    }
    private fun bundle(session: Session) = LocationRockerSettings.readLocked().bundle().apply {
        putBoolean("success", true); putString("session", session.id); putString("settingsVersion", session.version)
        putBoolean("known", true); putBoolean("moving", session.speed > 0f); putBoolean("locked", session.locked)
        putFloat("actualSpeedKmh", session.speed * 3.6f)
    }
    private fun runtimeBundle(session: Session, packageName: String) = Bundle().apply {
        putBoolean("known", true); putBoolean("moving", session.speed > 0f); putBoolean("locked", session.locked)
        putFloat("actualSpeedKmh", session.speed * 3.6f); putBoolean("controlledByThisApp", session.pkg == packageName)
    }
    private fun idleRuntime() = Bundle().apply {
        putBoolean("known", true); putBoolean("moving", false); putBoolean("locked", false)
        putFloat("actualSpeedKmh", 0f); putBoolean("controlledByThisApp", false)
    }
    private fun retire(session: Session, reason: String): Boolean {
        if (sessions.remove(session.id) !== session) return true
        runCatching { session.life.unlinkToDeath(session.death, 0) }
        runCatching { session.activity.unlinkToDeath(session.death, 0) }
        // Removal is the stop fence. Even an older queued tick can never recreate this capability.
        val confirmed = try {
            FakeLocationRepository().moveRockerMotion(session.user, session.generation, session.pkg,
                session.angle, 0f, 0f, session.pid, session.owner, session.activity)
        } catch (failure: Exception) {
            NexLog.w("LocationRocker", "action=stop stage=unconfirmed reason=$reason", failure); false
        }
        if (!confirmed) {
            // The kernel's monotonic 1.5-second motion overlay expiry is the fallback, not a
            // claimed completed IPC. Until then the runtime query must say unknown.
            unconfirmedStops.markUnknown(
                session.target,
                SystemClock.elapsedRealtime(),
                UNCONFIRMED_STOP_UNKNOWN_MS
            )
        } else unconfirmedStops.clear(session.target)
        event(session, "retired reason=$reason stopConfirmed=$confirmed")
        return confirmed
    }
    private fun event(session: Session, stage: String) = NexLog.i("LocationRocker",
        "action=control stage=$stage userId=${session.user} generation=${session.generation} package=${session.pkg} pid=${session.pid}")
}
