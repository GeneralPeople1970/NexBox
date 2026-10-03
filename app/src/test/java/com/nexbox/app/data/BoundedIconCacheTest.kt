package com.nexbox.app.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedIconCacheTest {
    private data class Icon(val name: String, val bytes: Long = 3)

    private fun cache(bytes: Long = 8) = BoundedIconCache<String, Icon>(bytes) { it.bytes }

    @Test fun budgetIsOneSixteenthOfHeapAndNeverAboveEightMiB() {
        val mib = 1024L * 1024
        assertEquals(8 * mib, appIconCacheBudget(512 * mib))
        assertEquals(4 * mib, appIconCacheBudget(64 * mib))
        assertEquals(0L, appIconCacheBudget(0))
        assertEquals(0L, appIconCacheBudget(-1))
    }

    @Test fun hitsRefreshLruOrderAndByteLimitIsAlwaysRespected() = runBlocking {
        val cache = cache()
        var bLoads = 0
        cache.getOrLoad("a") { Icon("a") }
        cache.getOrLoad("b") { bLoads++; Icon("b") }
        assertEquals(Icon("a"), cache.getOrLoad("a") { error("cache hit decoded again") })
        cache.getOrLoad("c") { Icon("c") }
        assertEquals(6L, cache.sizeBytes)
        assertEquals(2, cache.entryCount)
        assertEquals(Icon("a"), cache.getOrLoad("a") { error("recent entry was evicted") })
        cache.getOrLoad("b") { bLoads++; Icon("b") }
        assertEquals(2, bLoads)
        assertTrue(cache.sizeBytes <= cache.maxBytes)
    }

    @Test fun oversizedImagesAreDisplayableButNeitherCachedNorAllowedToFlushSmallImages() = runBlocking {
        val cache = cache()
        cache.getOrLoad("small") { Icon("small") }
        var decodes = 0
        repeat(2) {
            assertEquals(Icon("large", 9), cache.getOrLoad("large") { decodes++; Icon("large", 9) })
        }
        assertEquals(2, decodes)
        assertEquals(3L, cache.sizeBytes)
        assertEquals(Icon("small"), cache.getOrLoad("small") { error("oversized image evicted another image") })
    }

    @Test fun simultaneousRowsShareOneDecodeForTheSameIdentity() = runBlocking {
        val cache = cache()
        val finish = CompletableDeferred<Unit>()
        var decodes = 0
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { decodes++; finish.await(); Icon("same") }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { error("duplicate decode") }
        }
        assertEquals(1, decodes)
        finish.complete(Unit)
        assertEquals(listOf(Icon("same"), Icon("same")), awaitAll(first, second))
    }

    @Test fun atMostTwoDistinctIconsDecodeAtOnce() = runBlocking {
        val cache = cache(100)
        val finish = CompletableDeferred<Unit>()
        var running = 0
        var peak = 0
        val requests = (1..6).map { index ->
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.getOrLoad(index.toString()) {
                    running++
                    peak = maxOf(peak, running)
                    finish.await()
                    running--
                    Icon(index.toString())
                }
            }
        }
        assertEquals(2, running)
        finish.complete(Unit)
        assertEquals(6, requests.awaitAll().size)
        assertEquals(2, peak)
        assertEquals(0, running)
    }

    @Test fun trimPreventsAnOldDecodeFromRepopulatingOrReplacingTheNewGeneration() = runBlocking {
        val cache = cache()
        val finishOld = CompletableDeferred<Unit>()
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { finishOld.await(); Icon("old") }
        }
        cache.trimTo(0)
        assertEquals(0L, cache.sizeBytes)
        assertEquals(Icon("new"), cache.getOrLoad("same") { Icon("new") })
        finishOld.complete(Unit)
        assertNull(old.await())
        assertEquals(Icon("new"), cache.getOrLoad("same") { error("new entry was overwritten") })
        assertEquals(3L, cache.sizeBytes)
    }

    @Test fun aQueuedRowCancelledBeforeEnteringTheViewportDoesNotDecode() = runBlocking {
        val cache = cache(100)
        val finish = CompletableDeferred<Unit>()
        val active = (1..2).map { index -> async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad(index.toString()) { finish.await(); Icon(index.toString()) }
        } }
        var queuedDecodes = 0
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("queued") { queuedDecodes++; Icon("queued") }
        }
        queued.cancelAndJoin()
        finish.complete(Unit)
        active.awaitAll()
        assertEquals(0, queuedDecodes)
        assertEquals(Icon("retry"), cache.getOrLoad("queued") { Icon("retry") })
    }

    @Test fun cancellingOwnerLetsTheExistingWaiterTakeOverAndReceiveItsIcon() = runBlocking {
        val cache = cache()
        val finish = CompletableDeferred<Unit>()
        var replacementDecodes = 0
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { finish.await(); Icon("old") }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { replacementDecodes++; Icon("new") }
        }
        first.cancelAndJoin()
        assertEquals(Icon("new"), second.await())
        assertFalse(second.isCancelled)
        assertEquals(1, replacementDecodes)
        assertEquals(Icon("new"), cache.getOrLoad("same") { error("replacement was not cached") })
    }

    @Test fun multipleSurvivingWaitersShareOneReplacementAfterOwnerCancellation() = runBlocking {
        val cache = cache()
        val finishOwner = CompletableDeferred<Unit>()
        val finishReplacement = CompletableDeferred<Unit>()
        var replacementDecodes = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { finishOwner.await(); Icon("old") }
        }
        val waiters = (1..4).map {
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.getOrLoad("same") {
                    replacementDecodes++
                    finishReplacement.await()
                    Icon("new")
                }
            }
        }
        owner.cancelAndJoin()
        finishReplacement.complete(Unit)
        assertEquals(List(4) { Icon("new") }, waiters.awaitAll())
        assertEquals(1, replacementDecodes)
        assertEquals(3L, cache.sizeBytes)
    }

    @Test fun invalidatedWaiterDoesNotTakeOverWhenItsOwnerIsLaterCancelled() = runBlocking {
        val cache = cache()
        val finish = CompletableDeferred<Unit>()
        var replacementDecodes = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { finish.await(); Icon("old") }
        }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { replacementDecodes++; Icon("new") }
        }
        cache.trimTo(0)
        owner.cancelAndJoin()
        assertNull(waiter.await())
        assertEquals(0, replacementDecodes)
        assertEquals(0, cache.entryCount)
    }

    @Test fun aTrimBetweenOwnerCancellationAndWaiterResumptionPreventsTakeover() = runBlocking {
        val cache = cache()
        val finish = CompletableDeferred<Unit>()
        var replacementDecodes = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { finish.await(); Icon("old") }
        }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { replacementDecodes++; Icon("new") }
        }
        owner.invokeOnCompletion { cache.trimTo(0) }
        owner.cancelAndJoin()
        assertNull(waiter.await())
        assertEquals(0, replacementDecodes)
        assertEquals(0, cache.entryCount)
    }

    @Test fun missingIconsStayRetryableAndSuccessfulIconsAreNotDecodedAgain() = runBlocking {
        val cache = cache()
        var attempts = 0
        assertNull(cache.getOrLoad("deferred") { attempts++; null })
        assertEquals(0, cache.entryCount)
        assertEquals(Icon("recovered"), cache.getOrLoad("deferred") { attempts++; Icon("recovered") })
        assertEquals(Icon("recovered"), cache.getOrLoad("deferred") { error("cached icon was decoded again") })
        assertEquals(2, attempts)
    }

    @Test fun selectiveInvalidationKeepsUnrelatedCachedImages() = runBlocking {
        val cache = cache(100)
        cache.getOrLoad("host") { Icon("host") }
        cache.getOrLoad("old-user") { Icon("old-user") }
        cache.invalidate { it == "old-user" }
        assertEquals(1, cache.entryCount)
        assertEquals(Icon("host"), cache.getOrLoad("host") { error("unrelated entry was invalidated") })
        assertEquals(Icon("new-user"), cache.getOrLoad("old-user") { Icon("new-user") })
    }

    @Test fun selectiveInvalidationKeepsUnrelatedPendingDecodes() = runBlocking {
        val cache = cache(100)
        val release = CompletableDeferred<Unit>()
        val removed = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("removed") { release.await(); Icon("removed") }
        }
        val kept = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("kept") { release.await(); Icon("kept") }
        }
        cache.invalidate { it == "removed" }
        release.complete(Unit)
        assertNull(removed.await())
        assertEquals(Icon("kept"), kept.await())
    }

    @Test fun selectiveInvalidationBetweenCancellationAndWaiterResumptionPreventsTakeover() = runBlocking {
        val cache = cache()
        val finish = CompletableDeferred<Unit>()
        var replacementDecodes = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { finish.await(); Icon("old") }
        }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            cache.getOrLoad("same") { replacementDecodes++; Icon("new") }
        }
        owner.invokeOnCompletion { cache.invalidate { it == "same" } }
        owner.cancelAndJoin()
        assertNull(waiter.await())
        assertEquals(0, replacementDecodes)
        assertEquals(Icon("fresh"), cache.getOrLoad("same") { Icon("fresh") })
    }

    @Test fun partialTrimKeepsRecentEntriesAndHonorsItsSmallerBudget() = runBlocking {
        val cache = cache(12)
        (1..4).forEach { cache.getOrLoad(it.toString()) { Icon(it.toString()) } }
        cache.trimTo(6)
        assertEquals(6L, cache.sizeBytes)
        assertEquals(2, cache.entryCount)
        assertEquals(Icon("4"), cache.getOrLoad("4") { error("most recent entry was discarded") })
    }

    @Test fun zeroBudgetNeverRetainsImagesIncludingZeroSizedValues() = runBlocking {
        val cache = cache(0)
        cache.getOrLoad("zero") { Icon("zero", 0) }
        assertEquals(0L, cache.sizeBytes)
        assertEquals(0, cache.entryCount)
    }

    @Test fun identitiesSeparateVersionsSourcesUserGenerationsAndDisplayConfigurations() {
        val source = AppIconSource("base.apk", 1024, 10)
        val key = AppIconKey("test.app", listOf(source), 1, 20,
            CloneTarget(3, 30), 0, "zh-CN:480:night")
        assertEquals(key, key.copy())
        assertNotEquals(key, key.copy(versionCode = 2))
        assertNotEquals(key, key.copy(lastUpdateTime = 21))
        assertNotEquals(key, key.copy(sources = listOf(source.copy(path = "updated.apk"))))
        assertNotEquals(key, key.copy(sources = listOf(source.copy(modifiedAt = 11))))
        assertNotEquals(key, key.copy(sources = listOf(source.copy(sizeBytes = 2048))))
        assertNotEquals(key, key.copy(sources = listOf(source, AppIconSource("split.apk", 1024, 10))))
        assertNotEquals(key, key.copy(owner = CloneTarget(3, 31)))
        assertNotEquals(key, key.copy(owner = CloneTarget(4, 30)))
        assertNotEquals(key, key.copy(owner = null, accessGeneration = 1))
        assertNotEquals(key, key.copy(configuration = "en-US:480:night"))
        assertNotEquals(key, key.copy(configuration = "zh-CN:320:night"))
        assertNotEquals(key, key.copy(configuration = "zh-CN:480:day"))
    }
}
