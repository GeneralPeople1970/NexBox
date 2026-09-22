package com.nexbox.app.data

import android.os.DeadObjectException
import android.os.RemoteException
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** In-memory read fixtures only; never access Binder services or real virtual users. */
@RunWith(AndroidJUnit4::class)
class UserServiceRecoveryTest {
    @Test
    fun aHealthyReadRunsOnceWithoutInvalidating() {
        val expected = listOf(0, 3, 7)
        var reads = 0
        var invalidations = 0

        val actual = readUserServiceWithSingleReconnect(
            read = { reads++; expected },
            invalidate = { invalidations++ }
        )

        assertSame(expected, actual)
        assertEquals(1, reads)
        assertEquals(0, invalidations)
    }

    @Test
    fun aDeadReadInvalidatesBeforeReadingTheReplacementService() {
        val expected = listOf(0, 3, 7)
        val events = mutableListOf<String>()
        var currentServiceRead: () -> List<Int> = { throw DeadObjectException() }

        val actual = readUserServiceWithSingleReconnect(
            read = {
                events += "read"
                currentServiceRead()
            },
            invalidate = {
                events += "invalidate"
                currentServiceRead = { expected }
            }
        )

        assertSame(expected, actual)
        assertEquals(listOf("read", "invalidate", "read"), events)
    }

    @Test
    fun aSecondDeadReadPropagatesWithoutAnotherRetry() {
        val firstFailure = DeadObjectException()
        val secondFailure = DeadObjectException()
        var reads = 0
        var invalidations = 0

        val thrown = assertThrows(DeadObjectException::class.java) {
            readUserServiceWithSingleReconnect<List<Int>>(
                read = {
                    reads++
                    throw if (reads == 1) firstFailure else secondFailure
                },
                invalidate = { invalidations++ }
            )
        }

        assertSame(secondFailure, thrown)
        assertEquals(2, reads)
        assertEquals(1, invalidations)
    }

    @Test
    fun otherFailuresPropagateWithoutInvalidatingOrRetrying() {
        listOf(RemoteException("not a dead Binder"), IllegalStateException("unavailable"))
            .forEach { expected ->
                var reads = 0
                var invalidations = 0

                val thrown = assertThrows(Exception::class.java) {
                    readUserServiceWithSingleReconnect<List<Int>>(
                        read = { reads++; throw expected },
                        invalidate = { invalidations++ }
                    )
                }

                assertSame(expected, thrown)
                assertEquals(1, reads)
                assertEquals(0, invalidations)
            }
    }

    @Test
    fun aNullListRemainsAFailureBeforeOrAfterReconnecting() {
        listOf(false, true).forEach { startsDead ->
            val unavailable: List<Int>? = null
            var reads = 0
            var invalidations = 0

            val thrown = assertThrows(IllegalStateException::class.java) {
                readUserServiceWithSingleReconnect(
                    read = {
                        reads++
                        if (startsDead && reads == 1) throw DeadObjectException()
                        checkNotNull(unavailable) { "User list unavailable" }
                    },
                    invalidate = { invalidations++ }
                )
            }

            assertEquals("User list unavailable", thrown.message)
            assertEquals(if (startsDead) 2 else 1, reads)
            assertEquals(if (startsDead) 1 else 0, invalidations)
        }
    }
}
