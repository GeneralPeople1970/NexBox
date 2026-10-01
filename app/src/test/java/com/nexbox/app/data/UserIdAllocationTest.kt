package com.nexbox.app.data

import com.nexbox.core.core.system.user.UserIdAllocator
import org.junit.Assert.assertEquals
import org.junit.Test

class UserIdAllocationTest {
    @Test fun reusesHolesWithoutCollidingWithExistingUsers() {
        assertEquals(0, UserIdAllocator.nextAvailable(emptyList()) { false })
        assertEquals(2, UserIdAllocator.nextAvailable(listOf(0, 1, 3, 7)) { false })
        assertEquals(1, UserIdAllocator.nextAvailable(listOf(4, 0, 2, -1)) { false })
        assertEquals(3, UserIdAllocator.nextAvailable(listOf(0, 1, 2)) { false })
    }
}
