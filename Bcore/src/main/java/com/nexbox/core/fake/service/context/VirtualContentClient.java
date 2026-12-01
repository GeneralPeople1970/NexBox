package com.nexbox.core.fake.service.context;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;

/** One process-lifetime contract for framework settings reads and content observers. */
public final class VirtualContentClient {
    private static final String OBSERVER = "android.database.IContentObserver";

    private VirtualContentClient() { }

    public static Bundle request() {
        AppConfig owner = BActivityThread.getAppConfig();
        if (owner == null || owner.token == null || owner.userGeneration <= 0) {
            throw new SecurityException("Content operation requires a bound process lifetime");
        }
        Bundle request = new Bundle();
        request.putBinder("processToken", owner.token);
        request.putLong("generation", owner.userGeneration);
        return request;
    }

    public static Bundle call(String action, Bundle request) throws RemoteException {
        if ("register".equals(action)) {
            request.putBinder("callbackToken", ContentObserverOwnerProof.create(
                    request.getBinder("observer"), request.getBinder("processToken"), request.getLong("generation")));
        }
        IBActivityManagerService service = NexBoxCore.getBActivityManager().getService();
        if (service == null) throw new IllegalStateException("Virtual content service unavailable");
        return service.contentObserverOperation(action, request);
    }

    public static void confirmObserverOwner(IBinder observer, long challenge, IBinder callbackToken,
            AppConfig owner) throws RemoteException {
        if (owner == null) throw new SecurityException("Content observer owner is not attached");
        Bundle request;
        try {
            request = ContentObserverOwnerProof.confirmationRequest(observer, challenge, callbackToken,
                    owner.token, owner.userGeneration, NexBoxCore.getHostUid());
        } catch (SecurityException rejected) {
            ServiceContractDiagnostics.record("ContentObserver", "verifyOwner", "rejected",
                    "guest_observer_callback_proof_rejected");
            throw rejected;
        }
        long identity = Binder.clearCallingIdentity();
        try { call("confirmOwner", request); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    public static boolean isLocalObserver(IBinder observer) {
        if (!(observer instanceof Binder) || !observer.isBinderAlive()) return false;
        IInterface local = observer.queryLocalInterface(OBSERVER);
        if (local == null || local.asBinder() != observer) return false;
        try {
            return Class.forName(OBSERVER, false, IBinder.class.getClassLoader()).isInstance(local);
        } catch (ClassNotFoundException failure) {
            throw new IllegalStateException("Content observer interface unavailable", failure);
        }
    }
}
