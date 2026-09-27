package com.nexbox.app.util

import android.content.AttributionSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.core.utils.AttributionSourceUtils
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Uses real framework parcel codecs, but never calls or mutates a system provider. */
@RunWith(AndroidJUnit4::class)
class ProviderAttributionCopyTest {
    @Test fun outboundCopyPreservesTheOriginalAndUnrelatedTailIdentity() {
        val tail = AttributionSource.Builder(23001)
            .setPackageName("com.example.downstream")
            .setAttributionTag("downstream-tag")
            .build()
        val original = AttributionSource.Builder(20001)
            .setPackageName("com.android.vending")
            .setAttributionTag("guest-tag")
            .setNext(tail)
            .build()
        val originalState = state(original)
        val stateType = originalState.javaClass
        val revoked = arrayOf("android.permission.CAMERA")
        stateType.getField("renouncedPermissions").set(originalState, revoked)
        val deviceId = runCatching { stateType.getField("deviceId") }.getOrNull()
        deviceId?.setInt(originalState, 42)

        val copied = AttributionSourceUtils.copyForProviderCaller(original, "com.nexbox.app", 10420) as AttributionSource
        val copiedState = state(copied)
        assertNotSame(original, copied)
        assertNotSame(originalState, copiedState)
        assertEquals("com.nexbox.app", copied.packageName)
        assertEquals(10420, copied.uid)
        assertNull(copied.attributionTag)
        assertEquals("com.android.vending", original.packageName)
        assertEquals(20001, original.uid)
        assertEquals("guest-tag", original.attributionTag)
        assertEquals("com.example.downstream", copied.next?.packageName)
        assertEquals(23001, copied.next?.uid)
        assertEquals("downstream-tag", copied.next?.attributionTag)
        assertNotSame(original.next, copied.next)
        assertEquals("com.example.downstream", original.next?.packageName)
        val pid = runCatching { stateType.getField("pid") }.getOrNull()
        if (pid != null) assertEquals(pid.get(originalState), pid.get(copiedState))
        assertEquals(stateType.getField("token").get(originalState), stateType.getField("token").get(copiedState))
        assertNotSame(revoked, stateType.getField("renouncedPermissions").get(copiedState))
        assertArrayEquals(revoked, stateType.getField("renouncedPermissions").get(copiedState) as Array<*>)
        if (deviceId != null) assertEquals(42, deviceId.getInt(copiedState))
    }

    @Test fun arbitraryPayloadIsNotAcceptedAsACallingIdentity() {
        try {
            AttributionSourceUtils.copyForProviderCaller(Any(), "com.nexbox.app", 10420)
            fail("Only a platform AttributionSource can be copied")
        } catch (_: IllegalArgumentException) {
            // Expected: never search an arbitrary payload or Bundle for identity-looking fields.
        }
    }

    private fun state(source: AttributionSource): Any =
        source.javaClass.getDeclaredField("mAttributionSourceState").apply { isAccessible = true }.get(source)
}
