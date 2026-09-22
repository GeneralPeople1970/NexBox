package com.nexbox.app.data

import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import top.niunaijun.blackbox.entity.pm.InstallResult

/** Android Parcelable contract; does not install an APK or create a virtual user. */
@RunWith(AndroidJUnit4::class)
class InstallReceiptParcelTest {
    @Test fun strictInstallationReceiptsRoundTripAndFailureClearsTheirIdentity() {
        val result = InstallResult().installSuccess("com.example.receipt", 9001, 123456L)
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
