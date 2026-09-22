package com.nexbox.app.data

import android.accounts.Account
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.app.AppFreezeManager
import com.nexbox.app.app.AppManager
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager
import top.niunaijun.blackbox.fake.frameworks.BAccountManager
import top.niunaijun.blackbox.fake.frameworks.BUserManager
import top.niunaijun.blackbox.media.BlackBoxMediaStore

/** Reserved fixture IDs only; never deletes an existing user's populated profile. */
@RunWith(AndroidJUnit4::class)
class UserLifecycleTest {
    @Test fun deletingAndRecreatingTheSameIdDoesNotReuseItsEnvironment() {
        LifecycleFixtures().use { fixture ->
            val users = requireNotNull(BUserManager.get().service)
            val packages = requireNotNull(BlackBoxCore.getBPackageManager().service)
            val accounts = requireNotNull(BAccountManager.get().service)
            val id = fixture.ids[0]
            val neighborId = fixture.ids[1]
            val pkg = fixture.packageName
            val original = fixture.create(id)
            val neighbor = fixture.create(neighborId)
            val defaultId = DeviceSpoofManager.getProfile(id).androidId
            val neighborAndroidId = DeviceSpoofManager.getProfile(neighborId).androidId
            DeviceSpoofManager.saveUserProfile(id, "OldMaker", "OldModel", "1234567890abcdef")
            DeviceSpoofManager.saveAppProfile(pkg, id, DeviceSpoofManager.generateRandomProfile())
            assertEquals("OldMaker", DeviceSpoofManager.getProfile(id).manufacturer)
            assertTrue(users.renameUser(id, original.createTime, "Old user"))
            val account = Account("fixture", "nexbox.test")
            assertTrue(accounts.addAccountExplicitly(account, "secret", Bundle(), id))
            assertEquals("secret", accounts.getPassword(account, id))
            assertTrue(FakeLocationPrefs.setPoint(id, 31.2, 121.5))
            assertTrue(FakeLocationPrefs.setEnabled(id, true))
            AppFreezeManager.setExcludedFromAutoFreeze(pkg, id, true)
            AppManager.mRemarkSharedPreferences.edit().putString("AppList$id", "old-order").commit()
            val paths = listOf(BEnvironment.getUserDir(id), BEnvironment.getDeUserDir(id), BEnvironment.getExternalUserDir(id))
            paths.forEach { File(it, "fixture-marker").apply { parentFile!!.mkdirs(); writeText("old") } }
            val neighborMarker = File(BEnvironment.getUserDir(neighborId), "fixture-marker")
            neighborMarker.parentFile!!.mkdirs(); neighborMarker.writeText("keep")
            UsersRepository.delete(original)
            fixture.deleted(original)
            assertNull(users.getUserInfo(id))
            assertNull("Deletion must remove the old ordering before the ID is reused",
                AppManager.mRemarkSharedPreferences.getString("AppList$id", null))
            paths.forEach { assertFalse(it.exists()) }
            assertFalse(packages.isInstalled(pkg, id))
            assertEquals(neighbor.createTime, users.getUserInfo(neighborId).createTime)
            assertEquals("keep", neighborMarker.readText())
            assertTrue(packages.isInstalled(pkg, neighborId))
            assertEquals(neighborAndroidId, DeviceSpoofManager.getProfile(neighborId).androidId)
            val fresh = fixture.create(id)
            assertTrue(fresh.createTime > original.createTime)
            assertNull(fresh.name)
            assertNotEquals(defaultId, DeviceSpoofManager.getProfile(id).androidId)
            assertNotEquals("OldMaker", DeviceSpoofManager.getProfile(id).manufacturer)
            assertEquals(DeviceSpoofManager.getProfile(id).androidId, DeviceSpoofManager.getAppProfile(pkg, id).androidId)
            assertNull(accounts.getPassword(account, id))
            assertFalse(FakeLocationPrefs.isEnabled(id))
            assertNull(FakeLocationPrefs.point(id))
            assertFalse(AppFreezeManager.isExcludedFromAutoFreeze(pkg, id))
            assertEquals("Reinstalling records only the new copy, never the old ordering", pkg,
                AppManager.mRemarkSharedPreferences.getString("AppList$id", null))
            assertTrue(BlackBoxMediaStore.listMediaEntries(id).isEmpty())
            assertFalse(users.deleteUserIfMatches(id, original.createTime, false))
            assertFalse(users.renameUser(id, original.createTime, "stale"))
            assertNotNull(users.getUserInfo(id))
            // Empty lower IDs must be pruned even when a higher populated user remains.
            packages.uninstallPackageAsUser(pkg, id)
            UsersRepository.pruneEmptyUsers(listOf(fresh))
            assertNull(users.getUserInfo(id))
            fixture.deleted(fresh)
            assertNotNull(users.getUserInfo(neighborId))
        }
    }
}
