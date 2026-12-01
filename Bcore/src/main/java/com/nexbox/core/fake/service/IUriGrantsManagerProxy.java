package com.nexbox.core.fake.service;

import android.content.UriPermission;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.media.PrivateDocuments;
import com.nexbox.core.utils.Reflector;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.BundleCompat;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;

public final class IUriGrantsManagerProxy extends BinderInvocationStub {
    private static long nextResultLog;
    public IUriGrantsManagerProxy() { super(BRServiceManager.get().getService("uri_grants")); }
    @Override protected Object getWho() {
        return getServiceInterface("uri_grants", "android.app.IUriGrantsManager");
    }
    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService("uri_grants");
        try {
            Object singleton = singleton();
            synchronized (singleton) {
                Reflector.with(singleton).field("mInstance").set(proxy);
                if (Reflector.with(singleton).field("mInstance").get() != proxy) throw new IllegalStateException("URI grant manager cache did not update");
            }
        } catch (Exception e) { throw new IllegalStateException("Cannot install URI grant adapter", e); }
    }
    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced("uri_grants")) return true;
        try {
            Object singleton = singleton();
            synchronized (singleton) { return Reflector.with(singleton).field("mInstance").get() != getProxyInvocation(); }
        } catch (Exception unavailable) { return true; }
    }

    private static Object singleton() throws Exception {
        Object singleton = Reflector.on("android.app.UriGrantsManager").field("IUriGrantsManagerSingleton").get();
        if (singleton == null) throw new IllegalStateException("URI grant manager singleton unavailable");
        return singleton;
    }

    public static boolean handles(String name) {
        return "takePersistableUriPermission".equals(name) || "releasePersistableUriPermission".equals(name) || "getUriPermissions".equals(name);
    }
    public static Object handle(Method method, Object[] args) throws Exception {
        String name = method.getName();
        AppConfig config = BActivityThread.getAppConfig();
        if (config == null) throw new IllegalStateException("URI grant caller is not bound");
        VirtualUserQueries.current();
        com.nexbox.core.core.system.am.IBActivityManagerService activities = NexBoxCore.getBActivityManager().getService();
        if (activities == null) throw new IllegalStateException("Virtual URI grant service unavailable");
        Bundle request = new Bundle();
        if ("getUriPermissions".equals(name)) {
            if (!signature(method, "android.content.pm.ParceledListSlice", String.class, boolean.class, boolean.class)
                    || args == null || args.length != 3 || !(args[1] instanceof Boolean) || !(args[2] instanceof Boolean)) {
                throw unsupported(method, "unknown_list_signature");
            }
            if (!config.packageName.equals(args[0])) throw rejected(method, "query_package_not_current_guest");
            if (!((Boolean) args[1])) throw unsupported(method, "guest_outgoing_grant_registry_unavailable");
            request.putBoolean("incoming", true);
            request.putBoolean("persistedOnly", (Boolean) args[2]);
            Bundle result = activities.documentOperation("listGrants", request);
            if (result == null || !result.containsKey("grants")) throw new IllegalStateException("Virtual URI grants unavailable");
            ArrayList<?> saved = BundleCompat.getParcelableArrayList(result, "grants");
            if (saved == null) throw new IllegalStateException("Virtual URI grant list unavailable");
            ArrayList<UriPermission> permissions = new ArrayList<>();
            // The public parcel format is stable and avoids a hidden constructor dependency.
            for (Object item : saved) {
                if (!(item instanceof Bundle)) throw new IllegalStateException("Invalid virtual URI grant entry");
                Bundle entry = (Bundle) item;
                Parcel parcel = Parcel.obtain();
                try {
                    parcel.writeParcelable(Uri.parse(entry.getString("uri")), 0); parcel.writeInt(entry.getInt("flags")); parcel.writeLong(entry.getLong("time")); parcel.setDataPosition(0);
                    permissions.add(UriPermission.CREATOR.createFromParcel(parcel));
                } finally { parcel.recycle(); }
            }
            Object resultList = ParceledListSliceCompat.create(method, permissions);
            logResult(name, "queried");
            return resultList;
        }
        if (!("takePersistableUriPermission".equals(name) || "releasePersistableUriPermission".equals(name))
                || !signature(method, "void", Uri.class, int.class, String.class, int.class)
                || args == null || args.length != 4 || !(args[0] instanceof Uri)
                || !(args[1] instanceof Integer) || !(args[3] instanceof Integer)) {
            throw unsupported(method, "unknown_persist_signature");
        }
        if (args[2] != null) {
            if (!config.packageName.equals(args[2])) throw rejected(method, "target_package_not_current_guest");
            // Naming even the current package selects the platform's privileged management
            // overload. The ordinary self operation is represented exclusively by null.
            throw unsupported(method, "named_target_requires_privileged_grant_management");
        }
        int user = (Integer) args[3];
        if (user != config.userId && user != NexBoxCore.getHostUserId()) throw rejected(method, "cross_group_user");
        Uri uri = (Uri) args[0];
        // ContentResolver removes any embedded userId before this AIDL call. Do not silently
        // discard a raw caller's different URI user while aliasing the separate Context user.
        String authority = uri.getAuthority();
        if (!"content".equals(uri.getScheme()) || authority == null || authority.indexOf('@') >= 0
                || uri.getFragment() != null) throw rejected(method, "noncanonical_document_uri");
        if (!PrivateDocuments.authority().equals(authority)) throw unsupported(method, "system_or_guest_persistable_grant_backend_unavailable");
        request.putParcelable("uri", uri);
        request.putInt("flags", (Integer) args[1]);
        Bundle result = activities.documentOperation("takePersistableUriPermission".equals(name) ? "take" : "release", request);
        if (result == null) throw new IllegalStateException("Virtual URI grant operation unavailable");
        logResult(name, "registryReturned");
        return null;
    }

    private static boolean signature(Method method, String result, Class<?>... parameters) {
        return result.equals(method.getReturnType().getName()) && Arrays.equals(method.getParameterTypes(), parameters);
    }

    private static UnsupportedOperationException unsupported(Method method, String reason) {
        ServiceContractDiagnostics.record("UriGrants", method.getName(), "unsupported", reason);
        return new UnsupportedOperationException("Unsupported virtual URI grant operation: " + method.getName());
    }

    private static SecurityException rejected(Method method, String reason) {
        ServiceContractDiagnostics.record("UriGrants", method.getName(), "rejected", reason);
        return new SecurityException("URI grant request does not belong to the bound guest");
    }

    private static void logResult(String method, String stage) {
        try {
            if (!Slog.isLoggable("UriGrants", android.util.Log.DEBUG)) return;
            synchronized (IUriGrantsManagerProxy.class) {
                long now = SystemClock.elapsedRealtime();
                if (now < nextResultLog) return;
                nextResultLog = now + 5000;
            }
            Slog.d("UriGrants", "method=" + method + " stage=" + stage + " backend=current_guest_documents");
        } catch (Throwable ignored) { /* Diagnostics cannot replace the registry result. */ }
    }
    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName())) return this;
        if (NexBoxCore.get().isGuestProcess() && handles(method.getName())) return handle(method, args);
        if (NexBoxCore.get().isGuestProcess()) throw new SecurityException("Guest cannot manage host URI grants");
        try { return method.invoke(getBase(), args); } catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
    }
    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
        if (NexBoxCore.get().isGuestProcess()) throw new SecurityException("Raw URI grant IPC denied");
        return super.transact(code, data, reply, flags);
    }
}
