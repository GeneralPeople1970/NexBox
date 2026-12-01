package com.nexbox.core.fake.service;

import android.content.Context;

import java.lang.reflect.Method;
import java.util.Collections;

import black.android.media.session.BRISessionManagerStub;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;


public class IMediaSessionManagerProxy extends BinderInvocationStub {

    public IMediaSessionManagerProxy() {
        super(BRServiceManager.get().getService(Context.MEDIA_SESSION_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRISessionManagerStub.get().asInterface(BRServiceManager.get().getService(Context.MEDIA_SESSION_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.MEDIA_SESSION_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("createSession")
    public static class CreateSession extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length > 0 && args[0] instanceof String) {
                args[0] = NexBoxCore.getHostPkg();
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethods({"getSessions", "getMediaKeyEventSession",
            "getMediaKeyEventSessionPackageName", "addSessionsListener",
            "removeSessionsListener", "removeSessionsListenerForPackage",
            "addOnMediaKeyEventSessionChangedListener",
            "removeOnMediaKeyEventSessionChangedListener",
            "addOnMediaKeyEventDispatchedListener",
            "removeOnMediaKeyEventDispatchedListener",
            "addSession2TokensListener", "removeSession2TokensListener"})
    public static class GuestSessionReads extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MediaSessionGuestReadPolicy.Decision decision =
                    MediaSessionGuestReadPolicy.classify(method);
            switch (decision) {
                case EMPTY_LIST:
                    ServiceContractDiagnostics.record("MediaSession", method.getName(),
                            "filtered", "guest_session_namespace_unavailable");
                    return Collections.emptyList();
                case NULL_VALUE:
                    ServiceContractDiagnostics.record("MediaSession", method.getName(),
                            "filtered", "guest_session_namespace_unavailable");
                    return null;
                case EMPTY_STRING:
                    ServiceContractDiagnostics.record("MediaSession", method.getName(),
                            "filtered", "guest_session_namespace_unavailable");
                    return "";
                case LISTENER_UNAVAILABLE:
                    ServiceContractDiagnostics.record("MediaSession", method.getName(),
                            "rejected", isRemoval(method.getName())
                                    ? "guest_session_listener_owner_unavailable"
                                    : "guest_session_listener_backend_unavailable");
                    throw new UnsupportedOperationException(
                            "Guest media session listener backend is unavailable");
                case LISTENER_SIGNATURE_UNSUPPORTED:
                    ServiceContractDiagnostics.record("MediaSession", method.getName(),
                            "rejected", "guest_session_signature_unsupported");
                    throw new UnsupportedOperationException(
                            "Unsupported guest media session listener signature");
                case UNSUPPORTED:
                    ServiceContractDiagnostics.record("MediaSession", method.getName(),
                            "rejected", "guest_session_signature_unsupported");
                    throw new UnsupportedOperationException(
                            "Unsupported guest media session interface");
                default:
                    if (MediaSessionGuestReadPolicy.isHandledName(method.getName())) {
                        ServiceContractDiagnostics.record("MediaSession", method.getName(),
                                "rejected", "guest_session_signature_unsupported");
                        throw new UnsupportedOperationException(
                                "Unsupported guest media session interface");
                    }
                    return method.invoke(who, args);
            }
        }

        private static boolean isRemoval(String methodName) {
            return methodName.startsWith("remove");
        }
    }
}
