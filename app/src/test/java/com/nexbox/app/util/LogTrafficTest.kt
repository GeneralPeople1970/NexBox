package com.nexbox.app.util

import org.junit.Assert.*
import org.junit.Test

class LogTrafficTest {
    @Test fun unicodeLogcatChunksPreserveAllTextWithinByteLimits() {
        val message = "诊断日志 🐈 error=".repeat(1200)
        val chunks = logcatChunks(message)
        assertEquals(message, chunks.joinToString(""))
        assertTrue(chunks.all { it.toByteArray(Charsets.UTF_8).size <= 3000 })
        assertTrue(chunks.none { Character.isHighSurrogate(it.last()) })
    }

    @Test fun actionableEventsEvictDebugTrafficButNeverTheLeasedPrefix() {
        val queue = LogRelayQueue(3)
        fun event(level: NexLog.Level, message: String) = PendingLog(level, "Test", message, LogOrigin(1, "host", 1, "main", "s"), 0)
        queue.offer(event(NexLog.Level.DEBUG, "leased"))
        queue.offer(event(NexLog.Level.DEBUG, "evicted"))
        queue.offer(event(NexLog.Level.INFO, "kept"))
        assertEquals("leased", queue.peek(1).single().message)
        queue.offer(event(NexLog.Level.ERROR, "failure"))
        queue.acknowledge(1)
        assertEquals(listOf("kept", "failure"), queue.peek(3).map { it.message })
        assertEquals(1L, queue.dropped)
    }
    @Test fun lowPriorityTrafficIsBoundedAndSuppressionIsReported() {
        var now = 0L
        val limiter = LogRateLimiter(2) { now }
        repeat(2) { assertEquals(0, limiter.acquire("Hook", NexLog.Level.DEBUG)) }
        repeat(3) { assertEquals(-1, limiter.acquire("Hook", NexLog.Level.DEBUG)) }
        repeat(20) { assertEquals(0, limiter.acquire("Hook", NexLog.Level.ERROR)) }
        now = 1_000_000_000L
        assertEquals(3, limiter.acquire("Hook", NexLog.Level.DEBUG))
    }
    @Test fun relayRetriesRetainTheSamePrefixAndQueueHasAHardBound() {
        val queue = LogRelayQueue(2)
        fun event(text: String) = PendingLog(NexLog.Level.INFO, "Test", text, LogOrigin(1, "host", 2, "main", "s"), 7)
        queue.offer(event("first")); queue.offer(event("second")); queue.offer(event("dropped"))
        assertEquals(1L, queue.dropped)
        val batch = queue.peek(1)
        assertEquals(batch, queue.peek(1))
        queue.acknowledge(1)
        assertEquals("second", queue.peek(1).single().message)
        queue.acknowledge(1); assertTrue(queue.isEmpty())
    }
}
