package com.nexbox.app.util

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.Callable
import java.util.concurrent.Delayed
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class LogRelayPumpTest {
    @Test fun idleUsesOneMinuteReconciliationAndOffersCoalesce() {
        val clock = ManualExecutor()
        var calls = 0
        val pump = LogRelayPump(clock, { calls++; LogRelayPump.Result.IDLE }, { clock.now })
        pump.request(immediate = true)
        clock.advance(0)
        assertEquals(1, calls)
        assertEquals(60_000L, clock.nextAt)
        repeat(100) { pump.request() }
        assertEquals(1, clock.pendingCount)
        clock.advance(49)
        assertEquals(1, calls)
        clock.advance(1)
        assertEquals(2, calls)
        assertEquals(60_050L, clock.nextAt)
    }

    @Test fun producerFloodCannotBypassFailureBackoffAndSuccessResetsIt() {
        val clock = ManualExecutor()
        var failed = true
        val pump = LogRelayPump(clock, { if (failed) LogRelayPump.Result.FAILED else LogRelayPump.Result.IDLE }, { clock.now })
        pump.request(immediate = true)
        clock.advance(0)
        assertEquals(1_000L, clock.nextAt)
        repeat(100) { pump.request(immediate = true) }
        assertEquals(1_000L, clock.nextAt)
        clock.advance(1_000)
        assertEquals(3_000L, clock.nextAt)
        failed = false
        clock.advance(2_000)
        pump.request()
        assertEquals(3_050L, clock.nextAt)
        assertEquals(60_000L, LogRelayPump.retryDelay(100))
    }

    @Test fun requestDuringFlushIsNotLost() {
        val clock = ManualExecutor()
        lateinit var pump: LogRelayPump
        pump = LogRelayPump(clock, { pump.request(); LogRelayPump.Result.IDLE }, { clock.now })
        pump.request(immediate = true)
        clock.advance(0)
        assertEquals(50L, clock.nextAt)
        assertEquals(1, clock.pendingCount)
    }

    @Test fun closeCancelsTimerAndRejectsFutureRequests() {
        val clock = ManualExecutor()
        var calls = 0
        val pump = LogRelayPump(clock, { calls++; LogRelayPump.Result.MORE }, { clock.now })
        pump.request()
        pump.close()
        pump.request(immediate = true)
        clock.advance(120_000)
        assertEquals(0, calls)
        assertEquals(0, clock.pendingCount)
    }

    @Test fun backlogUsesBatchedFollowupInsteadOfMinuteTimer() {
        val clock = ManualExecutor()
        val pump = LogRelayPump(clock, { LogRelayPump.Result.MORE }, { clock.now })
        pump.request(immediate = true)
        clock.advance(0)
        assertEquals(50L, clock.nextAt)
    }

    @Test fun configurationNotificationWakesAnIdleDisabledRelay() {
        val clock = ManualExecutor()
        var hostEnabled = false
        var guestEnabled = false
        val pump = LogRelayPump(clock, {
            guestEnabled = hostEnabled
            LogRelayPump.Result.IDLE
        }, { clock.now })
        pump.request(immediate = true)
        clock.advance(0)
        assertFalse(guestEnabled)
        hostEnabled = true
        pump.request()
        clock.advance(LogRelayPump.BATCH_MS)
        assertTrue(guestEnabled)
    }

    @Test fun failedObserverRegistrationDoesNotBlockConfigAndBatchWork() {
        val clock = ManualExecutor()
        var registrations = 0
        var unregistrations = 0
        var calls = 0
        val observer = LogObserverRegistration(
            register = { if (++registrations == 1) throw SecurityException("observer denied") },
            unregister = { unregistrations++ }
        )
        val pump = LogRelayPump(clock, {
            observer.ensureRegistered()
            calls++
            LogRelayPump.Result.IDLE
        }, { clock.now })
        pump.request(immediate = true)
        clock.advance(0)
        assertEquals(1, calls)
        assertEquals(LogRelayPump.RECONCILE_MS, clock.nextAt)
        clock.advance(LogRelayPump.RECONCILE_MS)
        assertEquals(2, calls)
        assertEquals(2, registrations)
        observer.ensureRegistered()
        assertEquals(2, registrations)
        observer.close()
        observer.close()
        assertEquals(1, unregistrations)
        pump.close()
    }

    private class ManualExecutor : AbstractExecutorService(), ScheduledExecutorService {
        var now = 0L
        private var stopped = false
        private val tasks = mutableListOf<Task>()
        val pendingCount get() = tasks.count { !it.isDone }
        val nextAt get() = tasks.filter { !it.isDone }.minOf { it.at }
        fun advance(millis: Long) {
            val end = now + millis
            while (true) {
                val task = tasks.filter { !it.isDone && it.at <= end }.minByOrNull { it.at } ?: break
                now = task.at
                task.done = true
                task.action.run()
            }
            now = end
        }
        override fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> =
            Task(now + unit.toMillis(delay), command).also(tasks::add)
        override fun execute(command: Runnable) { schedule(command, 0, TimeUnit.MILLISECONDS) }
        override fun shutdown() { stopped = true }
        override fun shutdownNow(): MutableList<Runnable> { stopped = true; return mutableListOf() }
        override fun isShutdown() = stopped
        override fun isTerminated() = stopped
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = stopped
        override fun <V> schedule(callable: Callable<V>, delay: Long, unit: TimeUnit): ScheduledFuture<V> = error("unused")
        override fun scheduleAtFixedRate(command: Runnable, initialDelay: Long, period: Long, unit: TimeUnit): ScheduledFuture<*> = error("unused")
        override fun scheduleWithFixedDelay(command: Runnable, initialDelay: Long, delay: Long, unit: TimeUnit): ScheduledFuture<*> = error("unused")
        private inner class Task(val at: Long, val action: Runnable) : ScheduledFuture<Unit> {
            var done = false
            private var cancelled = false
            override fun cancel(mayInterruptIfRunning: Boolean): Boolean { cancelled = true; return true }
            override fun isCancelled() = cancelled
            override fun isDone() = done || cancelled
            override fun get() = Unit
            override fun get(timeout: Long, unit: TimeUnit) = Unit
            override fun getDelay(unit: TimeUnit) = unit.convert(at - now, TimeUnit.MILLISECONDS)
            override fun compareTo(other: Delayed) = getDelay(TimeUnit.MILLISECONDS).compareTo(other.getDelay(TimeUnit.MILLISECONDS))
        }
    }
}
