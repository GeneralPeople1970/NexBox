package com.nexbox.core.core.system.am;

import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.accounts.IAccountAuthenticatorResponse;
import android.content.Intent;
import android.os.Bundle;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** Uses isolated framework Parcels and callbacks; no accounts, apps or registry files are changed. */
@RunWith(AndroidJUnit4.class)
public class PendingIntentPayloadTest {
    @Test
    public void loginCallbackSurvivesNestedIntentSnapshots() {
        AtomicInteger callbacks = new AtomicInteger();
        IAccountAuthenticatorResponse.Stub callback = new IAccountAuthenticatorResponse.Stub() {
            @Override public void onResult(Bundle result) { callbacks.addAndGet(10); }
            @Override public void onRequestContinued() { callbacks.incrementAndGet(); }
            @Override public void onError(int code, String message) { callbacks.addAndGet(100); }
        };
        Parcel responseParcel = Parcel.obtain();
        AccountAuthenticatorResponse response;
        try {
            responseParcel.writeStrongBinder(callback);
            responseParcel.setDataPosition(0);
            response = AccountAuthenticatorResponse.CREATOR.createFromParcel(responseParcel);
        } finally {
            responseParcel.recycle();
        }
        Intent login = new Intent("fixture.LOGIN");
        login.putExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE, response);
        Bundle request = request(login);

        PendingIntentPayload payload = PendingIntentPayload.capture(request);
        assertNull(payload.encoded);
        assertNotNull(payload.runtimeId);
        // Mutating either the caller's Intent or one dispatch must not alter later dispatches.
        login.removeExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE);
        Intent first = intent(payload.copy());
        AccountAuthenticatorResponse restored = first.getParcelableExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE);
        assertNotNull(restored);
        restored.onRequestContinued();
        first.removeExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE);
        AccountAuthenticatorResponse again = intent(payload.copy()).getParcelableExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE);
        assertNotNull(again);
        again.onResult(new Bundle());
        assertEquals(11, callbacks.get());
    }

    @Test
    public void ordinaryPayloadRetainsItsPersistentRepresentation() {
        Intent original = new Intent("fixture.PLAIN").putExtra("value", "original");
        Bundle request = request(original);
        PendingIntentPayload payload = PendingIntentPayload.capture(request);
        assertNotNull(payload.encoded);
        assertNull(payload.runtimeId);

        original.putExtra("value", "changed");
        request.putInt("requestCode", 99);
        Bundle decoded = PendingIntentPayload.decode(payload.encoded);
        assertEquals(7, decoded.getInt("requestCode"));
        assertEquals("original", intent(decoded).getStringExtra("value"));
        intent(decoded).putExtra("value", "dispatched");
        assertEquals("original", intent(payload.copy()).getStringExtra("value"));
    }

    @Test
    public void fileDescriptorsAreRejectedWithoutClosingTheCallersDescriptor() throws Exception {
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        try (ParcelFileDescriptor input = pipe[0]; ParcelFileDescriptor output = pipe[1]) {
            Bundle request = request(new Intent("fixture.FD").putExtra("descriptor", input));
            try {
                PendingIntentPayload.capture(request);
                fail("A file descriptor must not enter the PendingIntent registry");
            } catch (IllegalArgumentException expected) {
                assertTrue(input.getFileDescriptor().valid());
                assertTrue(output.getFileDescriptor().valid());
            }
        }
    }

    @Test
    public void oversizedPayloadIsRejected() {
        Bundle request = request(new Intent("fixture.LARGE").putExtra("bytes", new byte[512 * 1024]));
        try {
            PendingIntentPayload.capture(request);
            fail("Payload size includes the whole request and its nested extras");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    private static Bundle request(Intent intent) {
        Bundle request = new Bundle();
        request.putInt("type", 2);
        request.putInt("requestCode", 7);
        request.putParcelableArray("intents", new Intent[]{intent});
        return request;
    }

    private static Intent intent(Bundle request) {
        Parcelable[] intents = request.getParcelableArray("intents");
        assertNotNull(intents);
        assertEquals(1, intents.length);
        return (Intent) intents[0];
    }
}
