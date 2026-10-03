package com.nexbox.core.core.system.location

import org.junit.Assert.*
import org.junit.Test

class LocationTargetCacheTest {
    @Test fun repeatedRuntimeSnapshotsReuseTheEligibilityScan() {
        val cache = LocationTargetCache()
        var scans = 0
        repeat(5) {
            assertEquals(mapOf("app" to true), cache.get(1, 10L) { scans++; mapOf("app" to true) })
        }
        assertEquals(1, scans)
    }

    @Test fun replacedPackageInvalidatesItsOtherUserCopiesButKeepsUnrelatedUsers() {
        val cache = LocationTargetCache()
        cache.get(1, 10L) { mapOf("shared" to true) }
        cache.get(2, 20L) { mapOf("shared" to true) }
        cache.get(3, 30L) { mapOf("other" to true) }
        cache.invalidatePackage("shared", 1)
        assertEquals(mapOf("shared" to false), cache.get(1, 10L) { mapOf("shared" to false) })
        assertEquals(mapOf("shared" to false), cache.get(2, 20L) { mapOf("shared" to false) })
        assertEquals(mapOf("other" to true), cache.get(3, 30L) { error("Unrelated user was invalidated") })
    }

    @Test fun aRecreatedUserCannotReuseItsPreviousTargets() {
        val cache = LocationTargetCache()
        cache.get(1, 10L) { mapOf("old" to true) }
        assertEquals(mapOf("new" to true), cache.get(1, 11L) { mapOf("new" to true) })
        cache.removeUser(1)
        assertEquals(emptyMap<String, Boolean>(), cache.get(1, 12L) { emptyMap() })
    }

    @Test fun packageVisibilityPolicyChangesRefreshCachedTargets() {
        val cache = LocationTargetCache()
        cache.get(1, 10L, false) { mapOf("root-manager" to true) }
        assertEquals(emptyMap<String, Boolean>(), cache.get(1, 10L, true) { emptyMap() })
    }
}
