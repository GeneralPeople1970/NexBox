package com.nexbox.app.view.apps

import com.nexbox.app.data.CloneTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedAppListTest {
    private val original = CloneTarget(0, 100L)
    private val snapshot = OwnedAppList(original, listOf("com.example.shared"))

    @Test fun readyListReturnsItsCapturedOwnerWithoutRebindingIt() {
        assertSame(original, snapshot.actionTarget(selectedUserId = 0, loading = false))
        assertTrue(snapshot.accepts(original, selectedUserId = 0, loading = false))
    }

    @Test fun switchingSelectionDisablesTheOldListBeforeLoadingStarts() {
        assertNull(snapshot.actionTarget(selectedUserId = 1, loading = false))
        assertFalse(snapshot.accepts(CloneTarget(1, 200L), selectedUserId = 1, loading = false))
        assertEquals(original, snapshot.owner)
        assertEquals(listOf("com.example.shared"), snapshot.apps)
    }

    @Test fun loadingDisablesActionsEvenWhenTheNumericSelectionMatches() {
        assertNull(snapshot.actionTarget(selectedUserId = 0, loading = true))
        assertFalse(snapshot.accepts(original, selectedUserId = 0, loading = true))
    }

    @Test fun aReplacementListRejectsAnOldMenuForTheSameNumericUser() {
        val replacementOwner = CloneTarget(0, 300L)
        val replacement = OwnedAppList(replacementOwner, snapshot.apps)

        assertFalse(replacement.accepts(original, selectedUserId = 0, loading = false))
        assertSame(replacementOwner, replacement.actionTarget(selectedUserId = 0, loading = false))
        assertTrue(replacement.accepts(replacementOwner, selectedUserId = 0, loading = false))
    }

    @Test fun aNewUsersListCannotAcceptAPendingActionFromThePreviousUser() {
        val otherOwner = CloneTarget(1, 200L)
        val other = OwnedAppList(otherOwner, snapshot.apps)

        assertFalse(other.accepts(original, selectedUserId = 1, loading = false))
        assertTrue(other.accepts(otherOwner, selectedUserId = 1, loading = false))
    }

    @Test fun anAbsentUserIsNeverAnActionTarget() {
        val empty = OwnedAppList(CloneTarget(0, 0L), emptyList<String>())
        assertNull(empty.actionTarget(selectedUserId = 0, loading = false))
    }
}
