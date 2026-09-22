package com.nexbox.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UserIdAllocationTest {
    @Test fun reusesHolesWithoutCollidingWithExistingUsers() {
        assertEquals(0, firstAvailableUserId(emptyList()))
        assertEquals(2, firstAvailableUserId(listOf(0, 1, 3, 7)))
        assertEquals(1, firstAvailableUserId(listOf(4, 0, 2, -1)))
        assertEquals(3, firstAvailableUserId(listOf(0, 1, 2)))
    }
}
