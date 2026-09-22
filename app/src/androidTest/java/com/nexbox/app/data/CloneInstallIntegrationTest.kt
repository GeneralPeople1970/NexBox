package com.nexbox.app.data

import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import top.niunaijun.blackbox.entity.pm.InstallOption
import top.niunaijun.blackbox.entity.pm.InstallResult
import top.niunaijun.blackbox.fake.frameworks.BUserManager

@RunWith(AndroidJUnit4::class)
class CloneInstallIntegrationTest {
    @Test fun duplicateChecksAndStrictCommitNeverReplaceTheCurrentCopy() {
        LifecycleFixtures().use { fixture ->
            val user = fixture.create(fixture.ids[0])
            val target = CloneTarget(user.id, user.createTime)
            val marker = File(BEnvironment.getUserDir(user.id), "fixture-copy-marker").apply { writeText("keep") }
            val before = UsersRepository.users().map { it.id to it.createTime }
            prepareCloneSource(fixture.apk.path).use { source ->
                repeat(2) { assertTrue(CloneInstallCoordinator.requiresNewUser(source, target)) }
                // Checking and cancelling a duplicate is read-only: no new profile or writes.
                assertEquals(before, UsersRepository.users().map { it.id to it.createTime })
                assertThrows(IllegalStateException::class.java) { CloneInstallCoordinator.install(source, target) }
            }
            assertEquals("keep", marker.readText())
            assertEquals(user.createTime, BUserManager.get().service.getUserInfo(user.id).createTime)
        }
    }

    @Test fun oldGenerationCannotInstallClearOrUninstallTheReplacementUser() {
        LifecycleFixtures().use { fixture ->
            val original = fixture.create(fixture.ids[0])
            val old = CloneTarget(original.id, original.createTime)
            UsersRepository.delete(original)
            fixture.deleted(original)
            val fresh = fixture.create(original.id)
            val marker = File(BEnvironment.getUserDir(fresh.id), "fresh-marker").apply { writeText("new") }
            val packages = BlackBoxCore.getBPackageManager().service
            val result = packages.installPackageAsUserIfMatches(fixture.apk.path, InstallOption.installByStorage(),
                fresh.id, old.createTime, fixture.packageName)
            assertFalse(result.success)
            assertEquals(-1, result.userId)
            assertEquals(0L, result.userCreateTime)
            assertFalse(packages.uninstallPackageAsUserIfMatches(fixture.packageName, fresh.id, old.createTime))
            assertFalse(packages.clearPackageIfMatches(fixture.packageName, fresh.id, old.createTime))
            assertEquals("new", marker.readText())
            assertTrue(packages.isInstalled(fixture.packageName, fresh.id))
        }
    }

    @Test fun emptyOnlyPruningKeepsInstalledUsersAndDeletesOnlyTheScopedEmptyUser() {
        LifecycleFixtures().use { fixture ->
            val lower = fixture.create(fixture.ids[0])
            val higher = fixture.create(fixture.ids[1])
            UsersRepository.pruneEmptyUsers(listOf(lower, higher))
            assertNotNull(BUserManager.get().service.getUserInfo(lower.id))
            CloneInstallCoordinator.uninstall(fixture.packageName, CloneTarget(lower.id, lower.createTime))
            fixture.deleted(lower)
            assertNull(BUserManager.get().service.getUserInfo(lower.id))
            assertEquals(higher.createTime, BUserManager.get().service.getUserInfo(higher.id).createTime)
        }
    }

    @Test fun aSingleApkBundleStagesAsApksAndRejectsTheWrongExpectedPackage() {
        LifecycleFixtures().use { fixture ->
            val bundle = File.createTempFile("fixture-bundle-", ".zip", fixture.apk.parentFile)
            try {
                ZipOutputStream(bundle.outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry("nested/universal.apk"))
                    fixture.apk.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                prepareCloneSource(bundle.path).use { source ->
                    assertTrue(source.source.endsWith(".apks"))
                    assertEquals(fixture.packageName, source.packageName)
                    val result = BlackBoxCore.getBPackageManager().service.installPackageAsUserIfMatches(
                        source.source, InstallOption.installByStorage(), fixture.ids[2], 0L, "com.nexbox.fixture.wrong")
                    assertFalse(result.success)
                    assertNull(BUserManager.get().service.getUserInfo(fixture.ids[2]))
                }
            } finally { bundle.delete() }
        }
    }

    @Test fun strictInstallationReceiptsRoundTripAndFailureClearsTheirIdentity() {
        val result = InstallResult().installSuccess("com.nexbox.fixture.lifecycle", 9001, 123456L)
        val parcel = Parcel.obtain()
        try {
            result.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restored = InstallResult.CREATOR.createFromParcel(parcel)
            assertTrue(restored.success)
            assertEquals(result.packageName, restored.packageName)
            assertEquals(9001, restored.userId)
            assertEquals(123456L, restored.userCreateTime)
            restored.installError("failed")
            assertFalse(restored.success)
            assertEquals(-1, restored.userId)
            assertEquals(0L, restored.userCreateTime)
        } finally { parcel.recycle() }
    }
}
