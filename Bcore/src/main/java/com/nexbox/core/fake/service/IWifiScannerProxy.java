package com.nexbox.core.fake.service;

import android.content.AttributionSource;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.utils.AttributionSourceUtils;
import com.nexbox.core.utils.SystemCallIdentity;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

public final class IWifiScannerProxy extends BinderInvocationStub {
    private static final String SERVICE = "wifiscanner";

    private Object cachedManager;

    public IWifiScannerProxy() { super(BRServiceManager.get().getService(SERVICE)); }

    @Override protected Object getWho() { return getServiceInterface(SERVICE, "android.net.wifi.IWifiScanner"); }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(SERVICE);
        cachedManager = NexBoxCore.getContext().getSystemService(SERVICE);
        if (cachedManager != null) {
            try {
                FrameworkMemberAccess.Member.WIFI_SCANNER_SERVICE.write(cachedManager, proxy);
                if (FrameworkMemberAccess.Member.WIFI_SCANNER_SERVICE.read(cachedManager) != proxy)
                    throw new IllegalStateException("WifiScanner cache read-back failed");
            }
            catch (ReflectiveOperationException failure) { throw new IllegalStateException("Cannot update WifiScanner service cache", failure); }
        }
    }

    @Override public boolean isBadEnv() {
        if (!isServiceCacheReplaced(SERVICE)) return true;
        try {
            return cachedManager != null && FrameworkMemberAccess.Member.WIFI_SCANNER_SERVICE.read(cachedManager) != getProxyInvocation();
        } catch (ReflectiveOperationException failure) { return true; }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (WifiScannerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "WifiScanner", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Wi-Fi scanner transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && NexBoxCore.get().isGuestProcess()) return this;
        if (method.getDeclaringClass() == Object.class) {
            return super.invoke(proxy, method, args);
        }
        Object[] request = args;
        if (NexBoxCore.get().isGuestProcess()) {
            if (BActivityThread.getAppConfig() == null) {
                throw new SecurityException("A bound guest Wi-Fi scanner caller is required");
            }
            boolean cleanup = "unregisterScanListener".equals(method.getName());
            if (!cleanup) VirtualUserQueries.current();
            WifiScannerCallPolicy.Permission permission = WifiScannerCallPolicy.permission(method);
            if (permission == null) {
                ServiceContractDiagnostics.record("WifiScanner", method.getName(), "unsupported",
                        "privileged_or_unknown_signature");
                throw new UnsupportedOperationException("Unsupported guest Wi-Fi scanner call: "
                        + method.getName());
            }
            if (cleanup && !WifiScannerCallPolicy.isLocalUnregisterCallback(method, args)) {
                ServiceContractDiagnostics.record("WifiScanner", method.getName(), "rejected",
                        "callback_not_local");
                throw new SecurityException(
                        "Wi-Fi scanner callback must belong to the current guest process");
            }
            if (!WifiScannerCallPolicy.matchesOwnPackage(args, method,
                    BActivityThread.getAppPackageName(), NexBoxCore.getHostPkg())) {
                ServiceContractDiagnostics.record("WifiScanner", method.getName(), "rejected",
                        "caller_package_mismatch");
                throw new SecurityException("Wi-Fi scanner caller package does not match the current guest");
            }
            if (cleanup) {
                ServiceContractDiagnostics.record("WifiScanner", method.getName(), "defaulted",
                        "guest_callback_owner_not_tracked");
                return null;
            }
            switch (permission) {
                case NEARBY_WIFI:
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        WifiCallIdentity.requireHostPermission("android.permission.NEARBY_WIFI_DEVICES");
                    } else {
                        WifiCallIdentity.requireLocationAccess();
                    }
                    break;
                case NONE:
                default:
                    break;
            }
            if (WifiScannerCallPolicy.hasPackageIdentity(method)) {
                int packageIndex = WifiScannerCallPolicy.packageIndex(method);
                int attributionIndex = WifiScannerCallPolicy.attributionIndex(method);
                request = SystemCallIdentity.packageArguments(args, packageIndex, attributionIndex,
                        "wifiScanner." + method.getName());
            }
            request = mapAvailableChannelsAttribution(method, request);
        }
        // Retain the platform result and denial for the allowed channel query and cleanup calls.
        try { return method.invoke(getBase(), request); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }

    private static Object[] mapAvailableChannelsAttribution(Method method, Object[] args) {
        if (!"getAvailableChannels".equals(method.getName()) || args == null || args.length != 4
                || !(args[3] instanceof Bundle)) return args;
        Bundle extras = new Bundle((Bundle) args[3]);
        Parcelable value = extras.getParcelable("EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE");
        if (value == null) {
            args[3] = extras;
            return args;
        }
        if (!(value instanceof AttributionSource)) {
            ServiceContractDiagnostics.record("WifiScanner", method.getName(), "rejected",
                    "unsupported_attribution_type");
            throw new SecurityException("Wi-Fi channels attribution source has an unsupported type");
        }
        AttributionSource source = (AttributionSource) value;
        if (!WifiScannerCallPolicy.isGuestAttributionHead(source.getPackageName(), source.getUid(),
                source.getNext() != null, BActivityThread.getAppPackageName(), NexBoxCore.getHostUid())) {
            ServiceContractDiagnostics.record("WifiScanner", method.getName(), "rejected",
                    "attribution_owner_mismatch");
            throw new SecurityException("Wi-Fi channels attribution is not owned by the current guest");
        }
        extras.putParcelable("EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE",
                AttributionSourceUtils.copyForNativeTransport(source,
                        NexBoxCore.getHostPkg(), NexBoxCore.getHostUid()));
        args[3] = extras;
        return args;
    }
}
