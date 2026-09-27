package com.nexbox.app.util

import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.IInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.core.fake.service.context.providers.ContentProviderStub
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProviderExceptionContractTest {
    interface Provider : IInterface {
        fun call(callerPackage: String, method: String, arg: String?, extras: Bundle?): Bundle?
    }

    class RejectingProvider(private val failure: RuntimeException) : Provider {
        var invocations = 0
        private val binder = Binder()
        override fun asBinder(): IBinder = binder
        override fun call(callerPackage: String, method: String, arg: String?, extras: Bundle?): Bundle? {
            invocations++
            throw failure
        }
    }

    @Test fun providerPermissionFailureIsUnwrappedAndNeverTurnedIntoAnEmptyBundle() {
        val expected = SecurityException("caller permission denied")
        val base = RejectingProvider(expected)
        val provider = ContentProviderStub().wrapperGuest(base, "com.android.vending", "example.provider") as Provider
        try {
            provider.call("com.android.vending", "queryConfig", null, null)
            fail("Permission failure must propagate")
        } catch (actual: SecurityException) {
            assertSame(expected, actual)
        }
        assertEquals(1, base.invocations)
    }

    @Test fun uidMismatchIsNotRetriedOrReportedAsSuccess() {
        val expected = IllegalArgumentException("Package com.android.vending does not belong to 10420")
        val base = RejectingProvider(expected)
        val provider = ContentProviderStub().wrapperGuest(base, "com.android.vending", "example.provider") as Provider
        try {
            provider.call("com.android.vending", "queryConfig", null, null)
            fail("UID mismatch must propagate")
        } catch (actual: IllegalArgumentException) {
            assertSame(expected, actual)
        }
        assertEquals(1, base.invocations)
    }
}
