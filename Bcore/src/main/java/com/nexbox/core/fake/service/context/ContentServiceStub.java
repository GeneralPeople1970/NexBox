package com.nexbox.core.fake.service.context;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.Bundle;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import black.android.content.BRContentResolver;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Register, notify and unregister share one caller-authenticated core route. */
public final class ContentServiceStub extends BinderInvocationStub {
    private static final String SERVICE = "content";
    private static final String OBSERVER = "android.database.IContentObserver";
    private static volatile Field contentCache;

    public ContentServiceStub() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() { return getServiceInterface(SERVICE, "android.content.IContentService"); }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        try {
            BRContentResolver.getWithException()._set_sContentService(proxy);
            if (BRContentResolver.getWithException().sContentService() != proxy) throw new IllegalStateException("ContentResolver cache did not update");
        } catch (RuntimeException ordinaryFailure) {
            try {
                Field field = cacheField(); field.set(null, proxy);
                if (field.get(null) != proxy) throw new IllegalStateException("ContentResolver cache did not update");
            } catch (ReflectiveOperationException restrictedFailure) {
                restrictedFailure.addSuppressed(ordinaryFailure);
                throw new IllegalStateException("Cannot update ContentResolver service cache", restrictedFailure);
            }
        }
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(SERVICE)) return true;
        try { return cacheField().get(null) != getProxyInvocation(); }
        catch (ReflectiveOperationException | RuntimeException failure) { return true; }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (ContentServiceCallPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "ContentService", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest ContentService transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if ("asBinder".equals(name)) return this;
        boolean guestProcess = NexBoxCore.get().isGuestProcess();
        boolean appConfigBound = BActivityThread.getAppConfig() != null;
        if (ContentServiceCallPolicy.requiresBoundGuest(guestProcess, appConfigBound)) {
            ContentServiceCallPolicy.recordGuestRejection(name, true);
            throw new SecurityException("A bound guest ContentService identity is required");
        }
        if (guestProcess
                && ContentServiceCallPolicy.isGuestHostLogOperation(name)) {
            ContentServiceCallPolicy.recordGuestRejection(name, false);
            throw new SecurityException("Guest cannot report host database corruption");
        }
        if (guestProcess && ContentServiceCallPolicy.isGuestUnvirtualizedSyncMethod(method)) {
            if (ContentServiceCallPolicy.supportsGuestStatusListenerUnregister(method)) {
                ContentServiceCallPolicy.recordGuestSyncListenerOwnerRejection(name);
                throw new UnsupportedOperationException(
                        "Guest sync status listener ownership is unavailable");
            }
            if (!ContentServiceCallPolicy.isSupportedSyncDescriptor(method)) {
                ContentServiceCallPolicy.recordGuestSyncSignatureRejection(name);
                throw new UnsupportedOperationException(
                        "Unsupported guest ContentService sync signature");
            }
            ContentServiceCallPolicy.recordGuestSyncBackendRejection(name);
            throw new UnsupportedOperationException(
                    "Guest sync state and cache APIs require a virtual backend");
        }
        if (!guestProcess
                || !("registerContentObserver".equals(name) || "notifyChange".equals(name) || "unregisterContentObserver".equals(name))) {
            try { return method.invoke(getBase(), args); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        }
        Bundle request = new Bundle();
        String action;
        if ("unregisterContentObserver".equals(name) && matches(method, OBSERVER)) {
            if (args == null || args.length != 1 || !(args[0] instanceof IInterface)) throw new IllegalArgumentException("Invalid observer");
            action = "unregister"; request.putBinder("observer", ((IInterface) args[0]).asBinder());
        } else if ("registerContentObserver".equals(name)
                && matches(method, "android.net.Uri", "boolean", OBSERVER, "int", "int")) {
            requireUser((Integer) args[3]);
            if (!(args[0] instanceof Uri) || !(args[2] instanceof IInterface)) throw new IllegalArgumentException("Invalid observer registration");
            action = "register";
            request.putParcelableArray("uris", new Uri[]{(Uri) args[0]});
            request.putBoolean("descendants", (Boolean) args[1]);
            request.putBinder("observer", ((IInterface) args[2]).asBinder());
        } else if ("notifyChange".equals(name)
                && matches(method, "[Landroid.net.Uri;", OBSERVER, "boolean", "int", "int", "int", "java.lang.String")) {
            requireUser((Integer) args[4]);
            if (!(args[0] instanceof Uri[]) || args[1] != null && !(args[1] instanceof IInterface)) throw new IllegalArgumentException("Invalid observer notification");
            String packageName = (String) args[6];
            if (!BActivityThread.getAppPackageName().equals(packageName) && !NexBoxCore.getHostPkg().equals(packageName)) {
                throw new SecurityException("Content notification caller is not the bound guest");
            }
            action = "notify";
            request.putParcelableArray("uris", ((Uri[]) args[0]).clone());
            request.putBinder("observer", args[1] == null ? null : ((IInterface) args[1]).asBinder());
            request.putBoolean("selfNotifications", (Boolean) args[2]);
            request.putInt("flags", (Integer) args[3]);
        } else throw new UnsupportedOperationException("Unsupported content observer signature: " + name);
        IBActivityManagerService service = NexBoxCore.getBActivityManager().getService();
        if (service == null) throw new IllegalStateException("Virtual content observer service unavailable");
        service.contentObserverOperation(action, request);
        return null;
    }

    private static void requireUser(int requested) {
        // ContextImpl retains the host Android user; it aliases this live guest's virtual group.
        if (requested != BActivityThread.getUserId() && requested != NexBoxCore.getHostUserId() && requested != -2) {
            throw new SecurityException("Cross-group content observer request denied");
        }
    }

    private static boolean matches(Method method, String... expected) {
        if (method.getReturnType() != void.class) return false;
        Class<?>[] types = method.getParameterTypes(); String[] actual = new String[types.length];
        for (int i = 0; i < types.length; i++) actual[i] = types[i].getName();
        return Arrays.equals(actual, expected);
    }

    private static Field cacheField() throws ReflectiveOperationException {
        Field cached = contentCache; if (cached != null) return cached;
        Field field;
        try { field = ContentResolver.class.getDeclaredField("sContentService"); }
        catch (NoSuchFieldException | SecurityException ordinaryFailure) {
            field = null;
            for (Field candidate : HiddenApiBypass.getStaticFields(ContentResolver.class)) {
                if ("sContentService".equals(candidate.getName())) { field = candidate; break; }
            }
            if (field == null) throw new NoSuchFieldException("ContentResolver.sContentService");
        }
        if (field.getDeclaringClass() != ContentResolver.class || !java.lang.reflect.Modifier.isStatic(field.getModifiers())
                || !"android.content.IContentService".equals(field.getType().getName())) throw new IllegalStateException("Unexpected content service cache");
        field.setAccessible(true); contentCache = field; return field;
    }
}
