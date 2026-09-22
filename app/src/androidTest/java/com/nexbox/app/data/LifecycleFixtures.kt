package com.nexbox.app.data

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.system.user.BUserInfo
import top.niunaijun.blackbox.fake.frameworks.BUserManager

/** Owns fresh fixture-only generations, using reserved high IDs or explicit install receipts. */
internal class LifecycleFixtures : AutoCloseable {
    val packageName = "com.nexbox.fixture.lifecycle"
    private val baseline = UsersRepository.users().associate { it.id to it.createTime }
    val ids = (9001..9999).filter { it !in baseline }.take(3).also {
        check(it.size == 3) { "No unused lifecycle fixture IDs" }
    }
    private val owned = linkedMapOf<Int, BUserInfo>()
    val apk: File = File.createTempFile("lifecycle-fixture-", ".apk",
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir).also { file ->
        InstrumentationRegistry.getInstrumentation().context.assets.open("lifecycle-fixture.apk").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }

    fun create(id: Int): BUserInfo {
        check(id in ids && id !in baseline)
        prepareCloneSource(apk.path).use { source ->
            val receipt = CloneInstallCoordinator.install(source, CloneTarget(id, 0L))
            val user = requireNotNull(BUserManager.get().service.getUserInfo(id))
            check(user.createTime == receipt.createTime)
            owned[id] = user
            return user
        }
    }

    fun deleted(user: BUserInfo) {
        if (owned[user.id]?.createTime == user.createTime) owned.remove(user.id)
    }

    /** A real create-clone action chooses a low ID; its successful receipt proves ownership. */
    fun adoptCreated(target: CloneTarget): BUserInfo = synchronized(UsersRepository.mutationLock) {
        check(target.userId !in baseline && target.createTime > 0L) {
            "Cannot adopt a pre-existing user or an absent generation"
        }
        val current = requireNotNull(BUserManager.get().service.getUserInfo(target.userId))
        check(current.createTime == target.createTime) { "Created fixture generation changed" }
        check(owned[target.userId]?.createTime?.let { it == target.createTime } != false) {
            "Cannot replace an already owned fixture generation"
        }
        check(packageNames(target.userId) == setOf(packageName)) {
            "Only the distinct lifecycle package may belong to an adopted fixture"
        }
        owned[target.userId] = current
        current
    }

    override fun close() {
        try {
            for (user in owned.values.toList()) {
                synchronized(UsersRepository.mutationLock) {
                    val current = BUserManager.get().service.getUserInfo(user.id)
                    // A different generation or a profile with non-fixture apps is not ours.
                    if (current?.createTime == user.createTime) {
                        check(user.id !in baseline)
                        check(packageNames(user.id).all { it == packageName }) {
                            "Refusing to delete a fixture profile containing another package"
                        }
                        UsersRepository.delete(current)
                    }
                }
            }
            val after = UsersRepository.users().associate { it.id to it.createTime }
            check(baseline.all { (id, created) -> after[id] == created }) {
                "An existing non-fixture user changed during lifecycle testing"
            }
        } finally { apk.delete() }
    }

    private fun packageNames(userId: Int): Set<String> = checkNotNull(
        checkNotNull(BlackBoxCore.getBPackageManager().service).getInstalledPackagesAsUser(userId)
    ) { "Fixture package list unavailable" }.map { checkNotNull(it.packageName) }.toSet()
}
