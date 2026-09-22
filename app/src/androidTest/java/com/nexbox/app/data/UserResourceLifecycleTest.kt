package com.nexbox.app.data

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.os.PersistableBundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.system.am.BJobManagerService
import top.niunaijun.blackbox.core.system.user.BUserInfo
import top.niunaijun.blackbox.core.system.user.UserResourceNamespace
import top.niunaijun.blackbox.proxy.ProxyManifest

/** OS-owned fixtures bypass the backend's in-memory maps; no real notifications are posted. */
@RunWith(AndroidJUnit4::class)
class UserResourceLifecycleTest {
    @Test fun notificationCleanupFindsUncachedLegacyAndGenerationResourcesWithoutTouchingNeighbor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val notifications = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val channelIds = linkedSetOf<String>()
        val groupIds = linkedSetOf<String>()
        val prefix = "nexbox-resource-fixture-${UUID.randomUUID()}"
        LifecycleFixtures().use { fixture ->
            try {
                val original = fixture.create(fixture.ids[0])
                val neighbor = fixture.create(fixture.ids[1])
                val originalResources = createResources(notifications, original, prefix, true, channelIds, groupIds)
                val neighborResources = createResources(notifications, neighbor, prefix, true, channelIds, groupIds)
                assertResources(notifications, originalResources, true)
                assertResources(notifications, neighborResources, true)

                // No BNotificationManager calls registered these resources in its map.
                UsersRepository.delete(original)
                fixture.deleted(original)
                assertResources(notifications, originalResources, false)
                assertResources(notifications, neighborResources, true)

                val replacement = fixture.create(original.id)
                assertTrue(replacement.createTime > original.createTime)
                val replacementResources = createResources(notifications, replacement, prefix, false, channelIds, groupIds)
                assertNotEquals(originalResources.channels.first(), replacementResources.channels.first())
                assertNotEquals(originalResources.groups.first(), replacementResources.groups.first())
                assertResources(notifications, originalResources, false)
                assertResources(notifications, replacementResources, true)
                assertResources(notifications, neighborResources, true)
            } finally {
                // Exact UUID-prefixed IDs reserved by this test only, never all channels.
                channelIds.forEach(notifications::deleteNotificationChannel)
                groupIds.forEach(notifications::deleteNotificationChannelGroup)
            }
        }
    }

    @Test fun jobCleanupFindsUncachedOwnedJobsAndPreservesTheNeighborJob() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scheduler = requireNotNull(context.getSystemService(JobScheduler::class.java))
        val host = BlackBoxCore.getHostPkg()
        val proxy = ComponentName(host, ProxyManifest.getProxyJobService(0))
        assertEquals(host, context.packageName)
        assertEquals("android.permission.BIND_JOB_SERVICE", context.packageManager.getServiceInfo(proxy, 0).permission)
        val nonce = UUID.randomUUID().toString()
        val ownedJobs = linkedMapOf<Int, Pair<Int, Long>>()
        LifecycleFixtures().use { fixture ->
            try {
                val original = fixture.create(fixture.ids[0])
                val neighbor = fixture.create(fixture.ids[1])
                val occupied = scheduler.allPendingJobs.map { it.id }.toSet()
                val ids = generateSequence { Random.nextInt(1_600_000_000, 2_000_000_000) }
                    .distinct().filter { it !in occupied }.take(2).toList()
                listOf(original, neighbor).zip(ids).forEach { (user, jobId) ->
                    assertNull("Never overwrite an existing OS job", scheduler.getPendingJob(jobId))
                    val extras = PersistableBundle().apply {
                        putString(BJobManagerService.EXTRA_JOB_OWNER, host)
                        putInt(BJobManagerService.EXTRA_JOB_USER_ID, user.id)
                        putLong(BJobManagerService.EXTRA_JOB_USER_GENERATION, user.createTime)
                        putString(FIXTURE_NONCE, nonce)
                    }
                    val job = JobInfo.Builder(jobId, proxy)
                        .setExtras(extras)
                        .setMinimumLatency(TimeUnit.DAYS.toMillis(7))
                        .setPersisted(false)
                        .build()
                    ownedJobs[jobId] = user.id to user.createTime
                    // Direct host scheduling deliberately leaves BJobManager's map empty.
                    assumeTrue("OS JobScheduler declined the isolated fixture job",
                        scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS)
                    val pending = requireNotNull(scheduler.getPendingJob(jobId))
                    assertTrue("Fixture job must not execute during testing", pending.minLatencyMillis >= TimeUnit.DAYS.toMillis(1))
                    assertEquals(nonce, pending.extras.getString(FIXTURE_NONCE))
                }

                UsersRepository.delete(original)
                fixture.deleted(original)
                assertNull(scheduler.getPendingJob(ids[0]))
                val remaining = requireNotNull(scheduler.getPendingJob(ids[1]))
                assertEquals(neighbor.id, remaining.extras.getInt(BJobManagerService.EXTRA_JOB_USER_ID))
                assertEquals(neighbor.createTime, remaining.extras.getLong(BJobManagerService.EXTRA_JOB_USER_GENERATION))
                assertEquals(nonce, remaining.extras.getString(FIXTURE_NONCE))
            } catch (unsupported: SecurityException) {
                assumeNoException("OS policy does not permit this host JobScheduler fixture", unsupported)
            } finally {
                // Recheck ownership before cancelling: a reused numeric jobId is not ours.
                ownedJobs.forEach { (jobId, owner) ->
                    val pending = scheduler.getPendingJob(jobId)
                    if (pending?.service == proxy && pending.extras.getString(FIXTURE_NONCE) == nonce &&
                        pending.extras.getString(BJobManagerService.EXTRA_JOB_OWNER) == host &&
                        pending.extras.getInt(BJobManagerService.EXTRA_JOB_USER_ID, -1) == owner.first &&
                        pending.extras.getLong(BJobManagerService.EXTRA_JOB_USER_GENERATION, 0L) == owner.second) {
                        scheduler.cancel(jobId)
                    }
                }
            }
        }
    }

    private fun createResources(
        manager: NotificationManager,
        user: BUserInfo,
        prefix: String,
        includeLegacy: Boolean,
        ownedChannels: MutableSet<String>,
        ownedGroups: MutableSet<String>
    ): Resources {
        val groups = mutableListOf(UserResourceNamespace.scopedId("$prefix.group", UserResourceNamespace.GROUP_MARKER,
            user.id, user.createTime))
        val channels = mutableListOf(UserResourceNamespace.scopedId("$prefix.channel", UserResourceNamespace.CHANNEL_MARKER,
            user.id, user.createTime))
        if (includeLegacy) {
            groups += "$prefix.legacy-group${UserResourceNamespace.GROUP_MARKER}${user.id}"
            channels += "$prefix.legacy-channel${UserResourceNamespace.CHANNEL_MARKER}${user.id}"
        }
        groups.zip(channels).forEach { (groupId, channelId) ->
            assertNull("Fixture group ID must be unused", manager.getNotificationChannelGroup(groupId))
            assertNull("Fixture channel ID must be unused", manager.getNotificationChannel(channelId))
            ownedGroups += groupId
            manager.createNotificationChannelGroup(NotificationChannelGroup(groupId, "Lifecycle fixture"))
            ownedChannels += channelId
            manager.createNotificationChannel(NotificationChannel(channelId, "Lifecycle fixture", NotificationManager.IMPORTANCE_LOW)
                .apply { group = groupId })
        }
        return Resources(channels, groups)
    }

    private fun assertResources(manager: NotificationManager, resources: Resources, present: Boolean) {
        resources.channels.forEach { id ->
            assertEquals("Channel ownership: $id", present, manager.getNotificationChannel(id) != null)
        }
        resources.groups.forEach { id ->
            assertEquals("Group ownership: $id", present, manager.getNotificationChannelGroup(id) != null)
        }
    }

    private data class Resources(val channels: List<String>, val groups: List<String>)

    private companion object {
        const val FIXTURE_NONCE = "com.nexbox.test.userResourceLifecycle.nonce"
    }
}
