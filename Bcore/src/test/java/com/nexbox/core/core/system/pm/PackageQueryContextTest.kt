package com.nexbox.core.core.system.pm

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.nexbox.core.core.system.user.BUserInfo
import org.junit.Assert.*
import org.junit.Test

class PackageQueryContextTest {
    @Test fun metadataOnlyQueriesNeverRequestHostSignatures() {
        val host = Host()
        val request = PackageQueryContext(PackageManager.GET_META_DATA or PackageManager.GET_ACTIVITIES, 7, 70L, host)
        repeat(3) { assertNull(request.hostSignatures("fixture.app")) }
        assertTrue(host.packageFlags.isEmpty())
    }

    @Test fun requestedSignaturesReuseOneReadAndPreserveMatchingFlags() {
        val host = Host()
        val flags = PackageManager.GET_SIGNATURES or PackageManager.MATCH_UNINSTALLED_PACKAGES
        val request = PackageQueryContext(flags, 7, 70L, host)
        repeat(3) { assertNull(request.hostSignatures("fixture.app")) }
        assertEquals(listOf(flags), host.packageFlags)
        request.hostSignatures("fixture.other")
        assertEquals(listOf(flags, flags), host.packageFlags)
    }

    @Test fun missingHostMetadataAndSuccessfulPermissionReadsAreAlsoReused() {
        val host = Host()
        val request = PackageQueryContext(0, 7, 70L, host)
        repeat(5) {
            assertNull(request.hostApplication())
            assertNull(request.installedApplication("fixture.app"))
            assertEquals(PackageManager.PERMISSION_GRANTED, request.permission("fixture.permission"))
            assertEquals("fixture.jar", request.sharedLibraryFile())
        }
        assertEquals(1, host.appReads)
        assertEquals(1, host.splitReads)
        assertEquals(1, host.permissionReads)
        assertEquals(1, host.libraryReads)
    }

    @Test fun requestsDoNotShareCachesAcrossFlagsUsersOrGenerations() {
        val host = Host()
        val first = PackageQueryContext(PackageManager.GET_SIGNATURES, 7, 70L, host)
        val next = PackageQueryContext(PackageManager.GET_SIGNING_CERTIFICATES, 7, 71L, host)
        val other = PackageQueryContext(PackageManager.GET_SIGNATURES, 8, 80L, host)
        for (request in listOf(first, next, other)) request.hostSignatures("fixture.app")
        assertEquals(listOf(PackageManager.GET_SIGNATURES, PackageManager.GET_SIGNING_CERTIFICATES,
            PackageManager.GET_SIGNATURES), host.packageFlags)
        assertEquals(70L, first.userCreateTime)
        assertEquals(71L, next.userCreateTime)
        assertEquals(8, other.userId)
    }

    @Test fun aDeletedOrRecreatedUserInvalidatesTheCapturedRequest() {
        val current = BUserInfo().apply { id = 7; createTime = 70L }
        assertTrue(PackageQueryContext.matchesUser(7, 70L, current))
        assertFalse(PackageQueryContext.matchesUser(7, 70L, null))
        current.createTime = 71L
        assertFalse(PackageQueryContext.matchesUser(7, 70L, current))
        assertFalse(PackageQueryContext.matchesUser(8, 71L, current))
    }

    private class Host : PackageQueryContext.HostQueries {
        var appReads = 0
        var splitReads = 0
        var permissionReads = 0
        var libraryReads = 0
        val packageFlags = mutableListOf<Int>()
        override fun hostApplication(flags: Int): ApplicationInfo? { appReads++; return null }
        override fun installedApplication(packageName: String): ApplicationInfo? { splitReads++; return null }
        override fun installedPackage(packageName: String, flags: Int): PackageInfo? { packageFlags += flags; return null }
        override fun permission(permission: String): Int { permissionReads++; return PackageManager.PERMISSION_GRANTED }
        override fun sharedLibraryFile(): String { libraryReads++; return "fixture.jar" }
    }
}
