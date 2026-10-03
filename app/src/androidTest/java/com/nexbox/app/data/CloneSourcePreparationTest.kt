package com.nexbox.app.data

import android.os.CancellationSignal
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.core.core.system.pm.IBCloneInstallSession
import com.nexbox.core.entity.pm.InstallResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Fake session handles only; no APK, real package service, user, or preference is changed. */
@RunWith(AndroidJUnit4::class)
class CloneSourcePreparationTest {
    @Test fun cancellationCanReachAPreparationThatHasNotReturned() = runBlocking {
        withTimeout(10_000) {
            val started = CompletableDeferred<Unit>()
            val cancelled = CountDownLatch(1)
            val cancellationOffMain = AtomicBoolean()
            val job = launch {
                prepareCloneSourceCancellable("fixture") { _, signal ->
                    signal.setOnCancelListener {
                        cancellationOffMain.set(Looper.myLooper() != Looper.getMainLooper())
                        cancelled.countDown()
                    }
                    started.complete(Unit)
                    check(cancelled.await(5, TimeUnit.SECONDS)) { "Cancellation did not reach the pending source" }
                    signal.throwIfCanceled()
                    error("A cancelled preparation must not return")
                }
                fail("Cancelled preparation was returned to the caller")
            }
            started.await()
            job.cancelAndJoin()
            assertTrue(cancellationOffMain.get())
        }
    }

    @Test fun normalCompletionKeepsTheSessionForUserConfirmation() = runBlocking {
        val session = FakeSession()
        var observedSignal: CancellationSignal? = null
        val source = prepareCloneSourceCancellable("fixture") { _, signal ->
            observedSignal = signal
            CloneInstallSource("fixture", "fixture.package", preparedSession = session)
        }
        assertFalse(checkNotNull(observedSignal).isCanceled)
        assertEquals(0, session.cancels.get())
        source.close()
        source.close()
        assertEquals(1, session.cancels.get())
    }

    @Test fun cancellationAcrossTheIoReturnClosesTheUndeliveredHandle() = runBlocking {
        withTimeout(10_000) {
            val session = FakeSession()
            val constructed = CompletableDeferred<Unit>()
            val returnGate = CountDownLatch(1)
            val job = launch {
                prepareCloneSourceCancellable("fixture") { _, _ ->
                    val ready = CloneInstallSource("fixture", "fixture.package", preparedSession = session)
                    constructed.complete(Unit)
                    check(returnGate.await(5, TimeUnit.SECONDS)) { "Source handoff did not resume" }
                    ready
                }
                fail("An undelivered handle escaped a cancelled request")
            }
            constructed.await()
            job.cancel()
            returnGate.countDown()
            job.join()
            assertEquals(1, session.cancels.get())
        }
    }

    @Test fun mainThreadCloseQueuesBinderCancellation() {
        val session = FakeSession()
        val source = CloneInstallSource("fixture", "fixture.package", preparedSession = session)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { source.close() }
        assertTrue(session.cancelled.await(5, TimeUnit.SECONDS))
        assertTrue(session.cancelOffMain.get())
    }

    private class FakeSession : IBCloneInstallSession.Stub() {
        val cancels = AtomicInteger()
        val cancelled = CountDownLatch(1)
        val cancelOffMain = AtomicBoolean()
        override fun getPackageName(): String = "fixture.package"
        override fun prepare(): String = "fixture.package"
        override fun commit(userId: Int, expectedUserCreateTime: Long): InstallResult = error("Not an installer fixture")
        override fun cancel() {
            cancels.incrementAndGet()
            cancelOffMain.set(Looper.myLooper() != Looper.getMainLooper())
            cancelled.countDown()
        }
    }
}
