package com.nexbox.app.app.rocker

import android.app.Activity
import android.app.Application
import android.database.ContentObserver
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.nexbox.app.R
import com.nexbox.app.data.LocationRockerSettings
import com.nexbox.app.data.RockerPreferences
import com.nexbox.app.util.NexLog
import com.nexbox.app.widget.EnFloatView
import com.nexbox.core.NexBoxCore
import com.nexbox.core.app.BActivityThread
import com.nexbox.core.utils.provider.ProviderCall
import com.nexbox.core.utils.compat.FrameworkMemberAccess
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

/** One foreground view, one ordered input pump; host capabilities fence every retired gesture. */
object RockerManager {
    private var application: Application? = null
    private var callbacks: Application.ActivityLifecycleCallbacks? = null
    private var view: EnFloatView? = null
    private var scope: CoroutineScope? = null
    private var pump: Job? = null
    private var attachJob: Job? = null
    private var refreshJob: Job? = null
    private var resumed: Activity? = null
    private var observer: ContentObserver? = null
    private var epoch = 0L
    @Volatile private var session: String? = null
    private var lifetime: Binder? = null
    @Volatile private var settingsVersion = ""
    private var settings = RockerPreferences()
    private var sequence = 0L
    private var angle = 0f
    private var strength = 0f
    private var locked = false
    private var basePosition: Pair<Float, Float>? = null
    private var positionRevision = -1L
    private var focusListener: android.view.ViewTreeObserver.OnWindowFocusChangeListener? = null
    private val inputLock = Mutex()
    @Volatile private var inputRevision = 0L

    fun init(app: Application?, userId: Int) {
        if (app == null || application != null) return
        application = app
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refreshSettings() }
        }
        try { NexBoxCore.getContext().contentResolver.registerContentObserver(LocationRockerSettings.uri(), false, checkNotNull(observer)) }
        catch (failure: Exception) { NexLog.w("RockerManager", "action=observe stage=failed userId=$userId", failure) }
        callbacks = object : BaseActivityLifecycleCallback() {
            override fun onActivityResumed(activity: Activity) { resumed = activity; attach(activity) }
            override fun onActivityPaused(activity: Activity) { if (resumed === activity) { resumed = null; detach() } }
            override fun onActivityDestroyed(activity: Activity) { if (resumed === activity) resumed = null; if (view?.context === activity) detach() }
        }
        app.registerActivityLifecycleCallbacks(callbacks)
    }
    private fun attach(activity: Activity) {
        detach()
        val captured = epoch
        attachJob = scope?.launch {
            var unpublished: String? = null
            try {
                val life = Binder()
                val activityToken = checkNotNull(FrameworkMemberAccess.Member.ACTIVITY_TOKEN.read(activity) as? IBinder) {
                    "Rocker Activity token is unavailable"
                }
                val ownerToken = checkNotNull(BActivityThread.getAppConfig()).token
                val state = withContext(Dispatchers.IO) { request("state") }
                if (state?.getBoolean("success") != true || captured != epoch || resumed !== activity) return@launch
                val opened = withContext(Dispatchers.IO + NonCancellable) {
                    request("open", Bundle().apply {
                        putBinder("lifetime", life); putBinder("ownerToken", ownerToken); putBinder("activityToken", activityToken)
                    }).also { unpublished = it?.getString("session") }
                }
                val id = opened?.getString("session") ?: error("Rocker control was not confirmed")
                unpublished = id
                if (captured != epoch || resumed !== activity || activity.isFinishing || activity.isDestroyed) {
                    withContext(Dispatchers.IO + NonCancellable) { request("close", Bundle().apply { putString("session", id) }) }
                    unpublished = null
                    return@launch
                }
                session = id; lifetime = life; unpublished = null; adopt(checkNotNull(opened))
                val root = activity.window.decorView as? ViewGroup ?: error("Rocker window unavailable")
                val joystick = EnFloatView(activity)
                view = joystick
                applyAppearance(joystick)
                joystick.setListener { direction, amount, isLocked ->
                    val wasMoving = strength > 0f || locked
                    val isMoving = amount > 0f || isLocked
                    angle = direction; strength = amount; locked = isLocked
                    if (wasMoving != isMoving) inputRevision++
                    if (wasMoving && !isMoving) sendStop(captured)
                }
                joystick.setSpeedAction { quickSpeed(activity) }
                joystick.setBaseAction { x, y, save ->
                    joystick.x = x.coerceIn(0f, (root.width - joystick.width).coerceAtLeast(0).toFloat())
                    joystick.y = y.coerceIn(0f, (root.height - joystick.height).coerceAtLeast(0).toFloat())
                    if (save) {
                        val normalizedPosition = joystick.x / root.width.coerceAtLeast(1) to joystick.y / root.height.coerceAtLeast(1)
                        scope?.launch {
                            val saved = withContext(Dispatchers.IO) { request("position", Bundle().apply {
                                putString("session", id); putFloat("baseX", normalizedPosition.first); putFloat("baseY", normalizedPosition.second)
                            }) }
                            if (view === joystick && session == id) {
                                if (saved?.getBoolean("success") == true) basePosition = normalizedPosition
                                else {
                                    NexLog.w("RockerManager", "action=position stage=saveFailed")
                                    basePosition = null
                                    position(root, joystick)
                                }
                            }
                        }
                    }
                }
                val size = size(activity)
                root.addView(joystick, FrameLayout.LayoutParams(size, (size * 1.30f).roundToInt(), Gravity.TOP or Gravity.START))
                joystick.post { position(root, joystick) }
                val focus = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                    if (!focused) joystick.cancelInput()
                }
                focusListener = focus; root.viewTreeObserver.addOnWindowFocusChangeListener(focus)
                pump = scope?.launch {
                    while (isActive && epoch == captured) {
                        delay(200)
                        val revision = inputRevision
                        val direction = angle; val amount = strength; val held = locked
                        var submittedVersion = ""
                        try {
                            val response = withContext(Dispatchers.IO) {
                                inputLock.withLock {
                                    if (revision != inputRevision) null
                                    else {
                                        submittedVersion = settingsVersion
                                        if (amount == 0f && !held) request("heartbeat", Bundle().apply {
                                            putString("session", id); putString("settingsVersion", submittedVersion)
                                        }) else tick(id, ++sequence, submittedVersion, direction, amount, held)
                                    }
                                }
                            }
                            if (captured == epoch && revision == inputRevision && response != null) {
                                joystick.showActualSpeed(response.getFloat("actualSpeedKmh"))
                            } else if (captured == epoch && revision == inputRevision) {
                                error("Rocker input was not confirmed")
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) {
                            // A settings version may change while this tick is in flight. Only a
                            // confirmed refresh of the same capability may resume its direction.
                            val fresh = withContext(Dispatchers.IO) { request("refresh", Bundle().apply { putString("session", id) }) }
                            if (fresh != null && captured == epoch && fresh.getString("settingsVersion") != submittedVersion) adopt(fresh)
                            else if (fresh == null && captured == epoch && resumed === activity) attach(activity)
                            else { fail(failure); break }
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { fail(failure) }
            finally {
                unpublished?.let { id -> withContext(Dispatchers.IO + NonCancellable) {
                    request("close", Bundle().apply { putString("session", id) })
                } }
            }
        }
    }
    private fun tick(id: String, seq: Long, version: String, direction: Float, amount: Float, held: Boolean) = request("tick", Bundle().apply {
        putString("session", id); putString("settingsVersion", version); putLong("sequence", seq)
        putFloat("angle", direction); putFloat("strength", amount); putBoolean("locked", held)
    })
    private fun sendStop(captured: Long) {
        val id = session ?: return
        val revision = inputRevision
        val direction = angle
        scope?.launch {
            val result = withContext(Dispatchers.IO + NonCancellable) {
                inputLock.withLock {
                    if (revision != inputRevision) null else tick(id, ++sequence, settingsVersion, direction, 0f, false)
                }
            }
            if (captured == epoch && revision == inputRevision) {
                if (result?.getBoolean("success") == true) view?.showActualSpeed(0f)
                else fail(IllegalStateException("Rocker stop was not confirmed"))
            }
        }
    }
    private fun refreshSettings() {
        refreshJob?.cancel()
        val activity = resumed ?: return
        val captured = epoch; val id = session
        refreshJob = scope?.launch {
            val result = withContext(Dispatchers.IO) { if (id == null) null else request("refresh", Bundle().apply { putString("session", id) }) }
            if (captured != epoch) return@launch
            if (result == null) attach(activity) else {
                adopt(result)
                view?.let { applyAppearance(it); it.layoutParams = it.layoutParams.apply { width = size(activity); height = (width * 1.30f).roundToInt() } }
            }
        }
    }
    private fun adopt(bundle: Bundle) { settings = RockerPreferences.fromBundle(bundle); settingsVersion = checkNotNull(bundle.getString("settingsVersion")) }
    private fun size(activity: Activity) = (settings.sizeDp * activity.resources.displayMetrics.density).roundToInt()
    private fun applyAppearance(joystick: EnFloatView) {
        val night = joystick.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        joystick.configure(settings, if (night) intArrayOf(0xff292929.toInt(), 0xfff6f6f6.toInt(), 0xff90caf9.toInt())
            else intArrayOf(0xffeeeeee.toInt(), 0xff303030.toInt(), 0xff1565c0.toInt()))
        if (positionRevision != settings.positionRevision) { positionRevision = settings.positionRevision; basePosition = null
            (joystick.parent as? ViewGroup)?.let { root -> joystick.post { position(root, joystick) } } }
    }
    private fun position(root: ViewGroup, joystick: View) {
        joystick.x = ((basePosition?.first ?: settings.baseX) * root.width).coerceIn(0f, (root.width - joystick.width).coerceAtLeast(0).toFloat())
        joystick.y = ((basePosition?.second ?: settings.baseY) * root.height).coerceIn(0f, (root.height - joystick.height).coerceAtLeast(0).toFloat())
    }
    private fun quickSpeed(@Suppress("UNUSED_PARAMETER") activity: Activity) {
        val id = session ?: return
        val speeds = floatArrayOf(5f, 10f, 20f)
        val next = speeds.firstOrNull { it > settings.speedKmh + .1f } ?: speeds.first()
        scope?.launch {
            val response = withContext(Dispatchers.IO) {
                inputLock.withLock {
                    request("speed", Bundle().apply { putString("session", id); putFloat("speedKmh", next) })
                        ?.takeIf { it.getBoolean("success") && session == id }
                        ?.also { settingsVersion = checkNotNull(it.getString("settingsVersion")) }
                }
            }
            if (response != null && session == id) adopt(response)
            else if (session == id) view?.cancelInput()
        }
    }
    private fun request(method: String, extras: Bundle = Bundle()): Bundle? = try {
        ProviderCall.call(NexBoxCore.getHostPkg() + ".rocker", NexBoxCore.getContext(), method, null, extras, 0)
    } catch (failure: Exception) { NexLog.w("RockerManager", "action=$method stage=failed reason=${failure.javaClass.simpleName}"); null }
    private fun fail(failure: Exception) { NexLog.w("RockerManager", "action=control stage=stopped reason=${failure.javaClass.simpleName}"); detach() }
    private fun detach() {
        ++epoch
        attachJob?.cancel(); attachJob = null; refreshJob?.cancel(); refreshJob = null
        pump?.cancel(); pump = null
        val old = session; session = null; lifetime = null
        val joystick = view; view = null
        joystick?.let {
            focusListener?.let { listener -> if (it.viewTreeObserver.isAlive) it.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
            it.setListener { _, _, _ -> }; it.cancelInput(); (it.parent as? ViewGroup)?.removeView(it)
        }
        focusListener = null; strength = 0f; locked = false
        if (old != null) scope?.launch(Dispatchers.IO + NonCancellable) { request("close", Bundle().apply { putString("session", old) }) }
    }
    fun isActive() = view != null
    fun cleanup() {
        resumed = null; detach()
        observer?.let { runCatching { NexBoxCore.getContext().contentResolver.unregisterContentObserver(it) }
            .onFailure { failure -> NexLog.w("RockerManager", "action=unobserve stage=failed", failure) } }
        observer = null; callbacks?.let { application?.unregisterActivityLifecycleCallbacks(it) }
        callbacks = null; application = null; scope?.cancel(); scope = null
    }
}
