package com.nexbox.app.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class NexBoxSearchStateTest {
    @Test fun blankTapPreservesTheSessionAndBothBackStagesAreDistinct() {
        val search = NexBoxSearchState("微信", true)
        var hidden = 0
        search.dismissInput = { hidden++ }
        search.focused = true
        search.clearFocus()
        assertEquals("微信", search.query)
        assertTrue(search.active)
        assertFalse(search.focused)
        search.focused = true
        assertTrue(search.handleBack())
        assertEquals("微信", search.query)
        assertTrue(search.active)
        assertFalse(search.focused)
        assertTrue(search.handleBack())
        assertEquals("", search.query)
        assertFalse(search.active)
        assertFalse(search.handleBack())
        assertEquals(3, hidden)
    }

    @Test fun closeAlwaysClearsEvenAnUnfocusedQuery() {
        val search = NexBoxSearchState("com.example", true)
        search.close()
        assertEquals("", search.query)
        assertFalse(search.active)
    }

    @Test fun themeAccentAndHintColorsMeetSmallTextContrastWithoutChangingReadablePairs() {
        listOf(Color(0xFF3482FF), Color(0xFF5D9BFF), Color(0xFF277AF7), Color(0xFF338FE4)).forEach { blue ->
            assertTrue(controlContrast(Color.White, readableContainer(blue, Color.White)) >= 4.5)
        }
        listOf(Color(0xFFE8E8E8), Color(0xFF242424)).forEach { background ->
            assertTrue(controlContrast(readableContent(Color.Gray, background), background) >= 4.5)
        }
        assertEquals(Color.Black, readableContent(Color.Black, Color.White))
        assertEquals(Color.White, readableContainer(Color.White, Color.Black))
    }
}
