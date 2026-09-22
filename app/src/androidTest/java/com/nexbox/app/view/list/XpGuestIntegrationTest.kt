package com.nexbox.app.view.list

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.data.*
import com.nexbox.app.view.main.MainActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import top.niunaijun.blackbox.core.system.user.BUserInfo
import top.niunaijun.blackbox.xposed.XposedRuntime
import java.io.File
import java.util.UUID

/** End-to-end through real import/config Binder services and isolated guest processes. */
@RunWith(AndroidJUnit4::class)
class XpGuestIntegrationTest {
    // Exercise the same foreground launch path as a user. MIUI rejects an otherwise valid
    // startActivity from a bare instrumentation process with no visible host activity.
    @get:Rule val activity: RuleChain = RuleChain.outerRule(XpForegroundHostRule())
        .around(ActivityScenarioRule(MainActivity::class.java))

    private val module = "com.nexbox.fixture.xposed"
    private val target = "com.nexbox.fixture.xposedtarget"
    private val outside = "$target.outside"
    private val packages get() = setOf(module, target, outside)

    private fun packageNames(id: Int) = requireNotNull(BlackBoxCore.getBPackageManager().service)
        .getInstalledPackagesAsUser(id).map { it.packageName }.toSet()

    private fun launchAndRead(pkg: String, user: BUserInfo): String {
        val token = UUID.randomUUID().toString().replace("-", "")
        val output = File(BEnvironment.getDataDir(pkg, user.id), "files/xposed-probe-$token.txt")
        assertFalse(output.exists())
        val intent = Intent().setClassName(pkg, "$target.ProbeActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("probe_token", token)
        BlackBoxCore.get().startActivity(intent, user.id)
        val deadline = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (output.isFile && output.length() > 0) return output.readText().also {
                Log.i("XpGuestIntegration", "$pkg u${user.id}: $it")
            }
            Thread.sleep(100)
        }
        val reports = BlackBoxCore.getBXposedManager().getModuleStates(user.id)
            .joinToString { "${it.targetPackage}: ${it.loaded} ${it.detail}" }
        error("Guest probe timed out: $pkg u${user.id}; $reports")
    }

    @Test fun api102RespectsProfilesScopesLifecycleAndDisableAfterRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repo = XpModuleRepository(context)
        val baseline = UsersRepository.users().associateBy { it.id }
        // Fixture package code is shared across virtual users: never replace a pre-existing copy.
        check(baseline.keys.none { id -> packageNames(id).any { it in packages } }) {
            "A probe package already exists in a user profile; refusing to overwrite it"
        }
        val ids = (9001..9999).filter { it !in baseline }.take(2)
        check(ids.size == 2)
        val owned = mutableListOf<BUserInfo>()
        val files = mutableListOf<File>()
        fun asset(name: String): File = File.createTempFile("xp-fixture-", ".apk", context.cacheDir).also { file ->
            files += file
            instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        try {
            val targetApk = asset("xposed-target.apk")
            val outsideApk = asset("xposed-outside.apk")
            val moduleApk = asset("xposed-module.apk")
            for (id in ids) {
                prepareCloneSource(targetApk.path).use { source ->
                    val receipt = CloneInstallCoordinator.install(source, CloneTarget(id, 0))
                    val user = UsersRepository.users().single { it.id == id && it.createTime == receipt.createTime }
                    owned += user
                }
            }
            val first = owned[0]
            val second = owned[1]
            prepareCloneSource(outsideApk.path).use { source ->
                CloneInstallCoordinator.install(source, CloneTarget(first.id, first.createTime))
            }
            assertEquals(module, repo.importApk(Uri.fromFile(moduleApk), first.id))
            repo.installExisting(module, second.id)
            val imported = repo.load(first.id).modules.single { it.packageName == module }
            assertTrue(imported.modern)
            assertTrue(imported.error, imported.supported)
            assertEquals(102, imported.minXposedVersion)
            assertFalse(imported.isEnabled)
            assertTrue(imported.targets.isEmpty())
            repo.save(first.id, module, true, setOf(target))
            assertEquals("api102:original,factory=true,loader=true", launchAndRead(target, first))
            assertTrue(repo.load(first.id).reports.any { it.modulePackage == module && it.targetPackage == target && it.loaded && it.processAlive })
            assertEquals("original,factory=false,loader=false", launchAndRead(outside, first))
            assertEquals("original,factory=false,loader=false", launchAndRead(target, second))
            assertNull("Host process must not initialize guest Xposed state", XposedRuntime.currentPackageName())
            repo.save(first.id, module, false, setOf(target))
            assertTrue(repo.load(first.id).reports.any { it.modulePackage == module && it.restartRequired })
            repo.restartTargets(first.id, setOf(target))
            assertEquals("original,factory=false,loader=false", launchAndRead(target, first))
        } finally {
            for (user in owned) synchronized(UsersRepository.mutationLock) {
                val current = UsersRepository.users().firstOrNull { it.id == user.id }
                if (current?.createTime == user.createTime) {
                    check(user.id !in baseline && packageNames(user.id).all { it in packages }) {
                        "Fixture ownership changed; refusing to delete profile ${user.id}"
                    }
                    UsersRepository.delete(current)
                }
            }
            files.forEach { it.delete() }
            val after = UsersRepository.users().associate { it.id to it.createTime }
            check(baseline.all { (id, user) -> after[id] == user.createTime }) { "A non-fixture profile changed" }
            Log.i("XpGuestIntegration", "Baseline profiles preserved after fixture cleanup")
        }
    }
}
