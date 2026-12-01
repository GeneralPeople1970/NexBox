package com.nexbox.app.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.nexbox.app.R
import com.nexbox.app.data.RockerPreferences
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** Input-only state machine; monotonic countdown runs even while the finger is motionless. */
class EnFloatView(context: Context) : View(context) {
    private val strings = com.nexbox.core.NexBoxCore.getContext()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pointer = -1
    private var dx = 0f
    private var dy = 0f
    private var strength = 0f
    private var direction = 0f
    private var locked = false
    private var countdownAt = 0L
    private var countdownDirection = 0f
    private var options = RockerPreferences()
    private var actualSpeed = 0f
    private var draggingBase = false
    private var baseX = 0f
    private var baseY = 0f
    private var downX = 0f
    private var downY = 0f
    private var listener: ((Float, Float, Boolean) -> Unit)? = null
    private var speedAction: (() -> Unit)? = null
    private var baseAction: ((Float, Float, Boolean) -> Unit)? = null
    private var colors = intArrayOf(0xff303030.toInt(), 0xfff4f4f4.toInt(), 0xff64b5f6.toInt())
    private val countdown = object : Runnable {
        override fun run() {
            if (pointer < 0 || countdownAt == 0L || !hasWindowFocus()) return
            if (SystemClock.elapsedRealtime() - countdownAt >= options.lockSeconds * 1000L) {
                locked = true; countdownAt = 0; strength = 1f
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                emit(); invalidate()
            } else { invalidate(); postDelayed(this, 50) }
        }
    }
    init { isClickable = true; contentDescription = strings.getString(R.string.location_joystick) }
    internal fun configure(value: RockerPreferences, palette: IntArray) { options = value; colors = palette; alpha = value.opacity; invalidate() }
    fun setListener(value: (Float, Float, Boolean) -> Unit) { listener = value }
    fun setSpeedAction(action: () -> Unit) { speedAction = action }
    fun setBaseAction(action: (Float, Float, Boolean) -> Unit) { baseAction = action }
    fun showActualSpeed(speedKmh: Float) { actualSpeed = speedKmh; invalidate() }
    fun isLocked() = locked
    private fun resetCountdown() { countdownAt = 0; removeCallbacks(countdown) }
    fun cancelInput() {
        resetCountdown(); pointer = -1; locked = false; draggingBase = false
        dx = 0f; dy = 0f; strength = 0f; actualSpeed = 0f; emit(); invalidate()
    }
    private fun emit() { listener?.invoke((direction + 360f) % 360f, strength, locked) }
    private fun spToPixels(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)
    override fun onDraw(canvas: Canvas) {
        val radius = min(width.toFloat(), height * .70f) * .43f
        val cx = width / 2f; val cy = height * .45f
        paint.style = Paint.Style.FILL; paint.color = colors[0]
        canvas.drawCircle(cx, cy, radius, paint)
        paint.color = colors[1]; paint.textAlign = Paint.Align.CENTER; paint.textSize = spToPixels(11f)
        canvas.drawText(strings.getString(R.string.rocker_drag_base), cx, height * .12f, paint)
        canvas.drawCircle(cx + dx * radius * .65f, cy + dy * radius * .65f, radius * .25f, paint)
        if (countdownAt != 0L) {
            paint.color = colors[2]; paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f * resources.displayMetrics.density
            val progress = ((SystemClock.elapsedRealtime() - countdownAt) / (options.lockSeconds * 1000f)).coerceIn(0f, 1f)
            canvas.drawArc(RectF(cx - radius, cy - radius, cx + radius, cy + radius), -90f, progress * 360f, false, paint)
        }
        if (locked) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f * resources.displayMetrics.density; paint.color = colors[2]
            val unit = radius * .16f
            canvas.drawRoundRect(cx - unit, cy - unit * .2f, cx + unit, cy + unit * 1.2f, unit * .15f, unit * .15f, paint)
            canvas.drawArc(RectF(cx - unit * .65f, cy - unit * 1.2f, cx + unit * .65f, cy + unit * .5f), 180f, 180f, false, paint)
        }
        paint.style = Paint.Style.FILL; paint.color = colors[1]; paint.textSize = spToPixels(12f)
        canvas.drawText(strings.getString(R.string.rocker_speed_value, actualSpeed), cx, height * .78f, paint)
        paint.textSize = spToPixels(11f)
        canvas.drawText(strings.getString(if (locked || strength > 0f) R.string.rocker_stop else R.string.rocker_idle), width * .27f, height * .95f, paint)
        canvas.drawText(strings.getString(R.string.rocker_adjust_speed), width * .77f, height * .95f, paint)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.y > height * .83f) {
                    if (event.x < width * .55f) cancelInput() else speedAction?.invoke()
                    performClick(); return true
                }
                pointer = event.getPointerId(0); parent?.requestDisallowInterceptTouchEvent(true)
                if (event.y < height * .20f) {
                    cancelInput(); pointer = event.getPointerId(0); draggingBase = true
                    baseX = x; baseY = y; downX = event.rawX; downY = event.rawY
                    return true
                }
                // A fresh gesture always takes over from lock without a jump to the down point.
                val wasLocked = locked; resetCountdown(); locked = false
                if (wasLocked) { strength = 0f; dx = 0f; dy = 0f; emit(); invalidate(); return true }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                cancelInput(); parent?.requestDisallowInterceptTouchEvent(false); return true
            }
            MotionEvent.ACTION_UP -> {
                if (draggingBase) { baseAction?.invoke(x, y, true); draggingBase = false; pointer = -1 }
                else if (locked) { pointer = -1; resetCountdown(); emit(); invalidate() }
                else cancelInput()
                parent?.requestDisallowInterceptTouchEvent(false); performClick(); return true
            }
        }
        if (pointer < 0 || locked) return true
        val index = event.findPointerIndex(pointer)
        if (index < 0 || event.pointerCount != 1) { cancelInput(); return true }
        if (draggingBase) { baseAction?.invoke(baseX + event.rawX - downX, baseY + event.rawY - downY, false); return true }
        val radius = (min(width.toFloat(), height * .70f) * .3f).coerceAtLeast(1f)
        val px = (event.getX(index) - width / 2f) / radius
        val py = (event.getY(index) - height * .45f) / radius
        val magnitude = hypot(px, py)
        dx = px / magnitude.coerceAtLeast(1f); dy = py / magnitude.coerceAtLeast(1f)
        direction = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
        strength = ((magnitude.coerceAtMost(1f) - .12f) / .88f).coerceAtLeast(0f)
        val delta = abs(((direction - countdownDirection + 540f) % 360f) - 180f)
        if (countdownAt != 0L && delta > 10f) resetCountdown()
        if (options.autoLock && magnitude >= .95f && !locked) {
            if (countdownAt == 0L) {
                resetCountdown(); countdownDirection = direction; countdownAt = SystemClock.elapsedRealtime(); post(countdown)
            }
        } else if (magnitude < .90f || !options.autoLock) resetCountdown()
        emit(); invalidate(); return true
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) { super.onWindowFocusChanged(hasWindowFocus); if (!hasWindowFocus) cancelInput() }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onDetachedFromWindow() { cancelInput(); super.onDetachedFromWindow() }
}
