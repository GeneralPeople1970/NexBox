package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Method;
import java.util.Map;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;

/** Real audio service results and requests; focus diagnostics share the existing bounded helper. */
public class IAudioServiceProxy extends BinderInvocationStub {
    public static final String TAG = "AudioServiceProxy";
    private static final Object RECOVERY_LOCK = new Object();

    public IAudioServiceProxy() { super(BRServiceManager.get().getService(Context.AUDIO_SERVICE)); }

    @Override protected Object getWho() {
        return getServiceInterface(Context.AUDIO_SERVICE, "android.media.IAudioService");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(Context.AUDIO_SERVICE);
        AudioServiceCallIdentity.installCache(proxy);
    }

    @Override public boolean isBadEnv() {
        return AudioServiceRecoveryPolicy.needsRebind(isBaseBinderAlive(),
                BRServiceManager.get().getService(Context.AUDIO_SERVICE) == this,
                AudioServiceCallIdentity.hasCache(getProxyInvocation()));
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        if (NexBoxCore.get().isGuestProcess()) {
            AudioServiceGuestApiPolicy.Decision decision =
                    AudioServiceGuestApiPolicy.classify(method);
            if (decision == AudioServiceGuestApiPolicy.Decision.LOCAL_EMPTY
                    || decision == AudioServiceGuestApiPolicy.Decision.LOCAL_DEFAULT) {
                ServiceContractDiagnostics.record("Audio", method.getName(), "defaulted",
                        AudioServiceGuestApiPolicy.reason(method.getName(), decision));
                return AudioServiceGuestApiPolicy.localResult(method);
            }
            if (decision == AudioServiceGuestApiPolicy.Decision.LOCAL_NOOP) {
                ServiceContractDiagnostics.record("Audio", method.getName(), "handled",
                        AudioServiceGuestApiPolicy.reason(method.getName(), decision));
                return null;
            }
            if (decision == AudioServiceGuestApiPolicy.Decision.REJECT
                    || decision == AudioServiceGuestApiPolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
                ServiceContractDiagnostics.record("Audio", method.getName(), "rejected",
                        AudioServiceGuestApiPolicy.reason(method.getName(), decision));
                throw new SecurityException("Audio state is unavailable to this guest");
            }
        }
        if (isBadEnv()) {
            recoverProxy();
            throw new RemoteException("Audio service proxy recovered; operation was not retried");
        }
        try {
            return super.invoke(proxy, method, AudioServiceCallIdentity.map(method, args));
        } catch (RemoteException failure) {
            if (isBadEnv()) {
                try {
                    recoverProxy();
                } catch (RemoteException recoveryFailure) {
                    failure.addSuppressed(recoveryFailure);
                }
            }
            throw failure;
        }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (AudioServiceRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "Audio", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest audio service transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    private boolean isBaseBinderAlive() {
        Object base = getBase();
        if (!(base instanceof IInterface)) return false;
        IBinder binder = ((IInterface) base).asBinder();
        return binder != null && binder.isBinderAlive();
    }

    private void recoverProxy() throws RemoteException {
        synchronized (RECOVERY_LOCK) {
            if (!isBadEnv()) return;
            Map<String, IBinder> cache = BRServiceManager.get().sCache();
            if (cache == null) throw new RemoteException("Audio service cache is unavailable");
            synchronized (cache) {
                if (cache.get(Context.AUDIO_SERVICE) == this && !isBaseBinderAlive()) {
                    cache.remove(Context.AUDIO_SERVICE);
                }
            }
            IBinder current = BRServiceManager.get().getService(Context.AUDIO_SERVICE);
            if (current == null || !current.isBinderAlive()
                    || current == this && !isBaseBinderAlive()) {
                throw new RemoteException("Audio service is not available for proxy recovery");
            }
            try {
                injectHook();
            } catch (RuntimeException failure) {
                RemoteException recoveryFailure = new RemoteException("Could not rebuild audio service proxy");
                recoveryFailure.initCause(failure);
                throw recoveryFailure;
            }
            if (isBadEnv()) throw new RemoteException("Audio service proxy recovery did not restore all caches");
        }
    }

    @ProxyMethod("requestAudioFocus")
    public static class RequestAudioFocus extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return AudioFocusDiagnostics.invoke(who, method, args, TAG);
        }
    }

    @ProxyMethod("abandonAudioFocus")
    public static class AbandonAudioFocus extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return AudioFocusDiagnostics.abandon(who, method, args);
        }
    }
}
