package com.nexbox.app.util

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class LogOperationTest {
    @Test fun correlatesStagesTimesAndExactlyOneOutcome() {
        val events = mutableListOf<Pair<NexLog.Level, String>>()
        var nanos = 0L
        val operation = LogOperation("fixture-1", "install", "userId=2", { level, text, _ -> events += level to text }, { nanos })
        operation.step("receipt", "generation=123")
        nanos += 7_000_000
        operation.finish(false, "reason=rejected")
        operation.finish(); operation.fail(IllegalStateException()); operation.step("tooLate")
        assertEquals(3, events.size)
        assertTrue(events.all { it.second.contains("op=fixture-1") })
        assertEquals(NexLog.Level.WARN, events.last().first)
        assertTrue(events.last().second.contains("durationMs=7"))
    }
    @Test fun cancellationIsNotAnErrorAndFailureKeepsTheOriginalThrowable() {
        val errors = mutableListOf<Throwable?>()
        val levels = mutableListOf<NexLog.Level>()
        val emit: (NexLog.Level, String, Throwable?) -> Unit = { level, _, error -> levels += level; errors += error }
        LogOperation("a", "read", "", emit).fail(CancellationException())
        assertEquals(NexLog.Level.INFO, levels.last()); assertNull(errors.last())
        val cause = IllegalArgumentException("broken")
        LogOperation("b", "write", "", emit).fail(cause)
        assertEquals(NexLog.Level.ERROR, levels.last()); assertSame(cause, errors.last())
    }

    @Test fun diagnosticCallbacksCannotReplaceTheBusinessFailure() {
        var attempts = 0
        val operation = LogOperation("fixture", "save", "", { _, _, _ ->
            attempts++
            throw IllegalStateException("diagnostic sink failed")
        })
        operation.step("beforeWrite")
        val original = IOException("business persistence failed")
        val caught = try {
            throw original
        } catch (error: IOException) {
            operation.fail(error)
            error
        }
        assertSame(original, caught)
        operation.finish()
        assertEquals(3, attempts)
    }

    @Test fun brokenEnablementAndClockStayInsideTheDiagnosticBoundary() {
        val disabled = LogOperation("disabled", "read", "", { _, _, _ -> fail("must not emit") },
            enabled = { throw LinkageError("configuration unavailable") })
        disabled.step("read")
        disabled.finish()
        val messages = mutableListOf<String>()
        val missingClock = LogOperation("clock", "read", "", { _, message, _ -> messages += message },
            clock = { throw IllegalStateException("clock unavailable") })
        missingClock.finish()
        assertTrue(messages.last().contains("durationMs=0"))
    }
}
