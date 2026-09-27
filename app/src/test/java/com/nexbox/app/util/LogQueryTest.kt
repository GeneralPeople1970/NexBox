package com.nexbox.app.util

import org.junit.Assert.*
import org.junit.Test

class LogQueryTest {
    @Test fun sourceTimesDetermineDisplayOrderAndSearchCombinesOriginAndMessage() {
        val host = NexLog.Entry(300, NexLog.Level.INFO, "Install", "op=host complete", 1,
            LogOrigin(300, "host", 10, "main", "s1"))
        val delayed = NexLog.Entry(100, NexLog.Level.ERROR, "Core", "op=core failed package=org.example", 2,
            LogOrigin(100, "host:nexbox_core", 20, "Binder", "s2", "userId=2"))
        val input = listOf(host, delayed)
        assertEquals(listOf(host, delayed), input.newestLogsFirst(null))
        assertEquals(listOf(delayed), input.searchLogs("USERID=2 op=core failed"))
        assertTrue(input.searchLogs("userId=2 complete").isEmpty())
        assertEquals(input, input.searchLogs(" "))
        assertEquals(listOf(host, delayed), input) // Filtering never mutates the export source.
    }
}
