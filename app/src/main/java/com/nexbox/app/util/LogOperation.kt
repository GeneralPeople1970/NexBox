package com.nexbox.app.util

import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit scope survives coroutine dispatcher changes; logging never changes operation results. */
class LogOperation internal constructor(
    val id: String,
    private val name: String,
    private val fields: String,
    private val emit: (NexLog.Level, String, Throwable?) -> Unit,
    private val clock: () -> Long = System::nanoTime
) {
    private val started = clock()
    private val finished = AtomicBoolean()
    init { emit(NexLog.Level.INFO, "op=$id action=$name stage=start $fields", null) }

    fun step(stage: String, detail: String = "") {
        if (!finished.get()) emit(NexLog.Level.DEBUG, "op=$id action=$name stage=$stage $fields $detail", null)
    }
    fun finish(success: Boolean = true, detail: String = "") {
        if (finished.compareAndSet(false, true)) emit(
            if (success) NexLog.Level.INFO else NexLog.Level.WARN,
            "op=$id action=$name stage=finish success=$success durationMs=${elapsed()} $fields $detail", null)
    }
    fun fail(error: Throwable, detail: String = "") {
        if (finished.compareAndSet(false, true)) {
            val cancelled = error is CancellationException
            emit(if (cancelled) NexLog.Level.INFO else NexLog.Level.ERROR,
                "op=$id action=$name stage=${if (cancelled) "cancelled" else "failed"} durationMs=${elapsed()} $fields $detail",
                if (cancelled) null else error)
        }
    }
    private fun elapsed() = (clock() - started).coerceAtLeast(0L) / 1_000_000
}
