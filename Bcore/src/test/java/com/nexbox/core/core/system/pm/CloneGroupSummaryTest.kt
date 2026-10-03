package com.nexbox.core.core.system.pm

import org.junit.Assert.*
import org.junit.Test

class CloneGroupSummaryTest {
    @Test fun flagsAreAggregatedWithoutConstructingApplicationMetadata() {
        val first = BPackageSettings().apply { setInstalled(true, 1); setInstalled(true, 2) }
        val second = BPackageSettings().apply { setInstalled(true, 2); setInstalled(true, 3); setHidden(true, 3) }
        val removed = BPackageSettings().apply { setInstalled(false, 4) }
        assertEquals(setOf(1, 2), CloneGroupSummary.populatedUsers(mapOf(
            "first" to first, "second" to second, "removed" to removed
        )) { true })
        // Reading a summary must not create/default user states or alter flags.
        assertEquals(setOf(1, 2), first.userState.keys)
        assertFalse(removed.getInstalled(4))
    }

    @Test fun infrastructureAndPolicyHiddenPackagesDoNotCreateDisplayedGroups() {
        fun installed(user: Int) = BPackageSettings().apply { setInstalled(true, user) }
        val packages = mapOf("host" to installed(1), "com.nexbox.gallery" to installed(2),
            "hidden-by-policy" to installed(3), "module" to installed(4))
        assertEquals(setOf(4), CloneGroupSummary.populatedUsers(packages) {
            it !in setOf("host", "com.nexbox.gallery", "hidden-by-policy")
        })
    }

    @Test fun absentAndSpecialUserIdsDoNotInventGroups() {
        val states = BPackageSettings().apply { setInstalled(true, -1); setInstalled(true, 12) }
        assertEquals(setOf(12), CloneGroupSummary.populatedUsers(mapOf("app" to states)) { true })
        assertEquals(emptySet<Int>(), CloneGroupSummary.populatedUsers(emptyMap()) { true })
    }
}
