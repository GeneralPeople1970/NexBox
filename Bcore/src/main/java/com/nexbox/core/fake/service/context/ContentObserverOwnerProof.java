package com.nexbox.core.fake.service.context;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;

/** A private Binder round trip, tied to one actual local Transport and process lifetime. */
final class ContentObserverOwnerProof extends Binder {
    private final IBinder observer;
    private final IBinder processToken;
    private final long generation;

    private ContentObserverOwnerProof(IBinder observer, IBinder processToken, long generation) {
        if (!VirtualContentClient.isLocalObserver(observer) || processToken == null
                || !processToken.isBinderAlive() || generation <= 0) {
            throw new SecurityException("Content observer proof requires a live local Transport");
        }
        this.observer = observer;
        this.processToken = processToken;
        this.generation = generation;
    }

    static IBinder create(IBinder observer, IBinder processToken, long generation) {
        return new ContentObserverOwnerProof(observer, processToken, generation);
    }

    static Bundle confirmationRequest(IBinder observer, long challenge, IBinder capability,
            IBinder currentToken, long currentGeneration, int hostUid) {
        // Oneway has no usable caller PID. UID alone is insufficient for shared-UID guests:
        // only our private Binder object can return from the core as this exact local type.
        if (Binder.getCallingUid() != hostUid || !(capability instanceof ContentObserverOwnerProof)) {
            throw new SecurityException("Content observer verification lacks its private proof");
        }
        ContentObserverOwnerProof proof = (ContentObserverOwnerProof) capability;
        // Locality/interface were checked when this private object was created. Identity
        // cannot change; re-querying a guest Binder here could enter application code/locks.
        if (observer != proof.observer || currentToken == null
                || currentToken != proof.processToken || !currentToken.isBinderAlive()
                || currentGeneration != proof.generation) {
            throw new SecurityException("Content observer verification does not own this Transport lifetime");
        }
        Bundle request = new Bundle();
        request.putBinder("processToken", proof.processToken);
        request.putLong("generation", proof.generation);
        request.putBinder("observer", observer);
        request.putLong("challenge", challenge);
        request.putBinder("callbackToken", capability);
        return request;
    }
}
