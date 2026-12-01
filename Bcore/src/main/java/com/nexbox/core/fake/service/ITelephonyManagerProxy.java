package com.nexbox.core.fake.service;

import android.content.Context;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

import black.android.os.BRServiceManager;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.frameworks.BLocationManager;
import com.nexbox.core.fake.device.DeviceSpoofManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.fake.hook.ScanClass;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

@ScanClass(TelephonyIdentifierHooks.class)
public class ITelephonyManagerProxy extends BinderInvocationStub {
    public static final String TAG = "ITelephonyManagerProxy";

    public ITelephonyManagerProxy() {
        super(BRServiceManager.get().getService(Context.TELEPHONY_SERVICE));
    }

    @Override protected Object getWho() {
        return getServiceInterface(Context.TELEPHONY_SERVICE, "com.android.internal.telephony.ITelephony");
    }

    @Override protected void inject(Object base, Object proxy) {
        replaceSystemService(Context.TELEPHONY_SERVICE);
        TelephonyCallIdentity.installFrameworkCache(proxy, ((IInterface) base).asBinder());
    }

    @Override public boolean isBadEnv() {
        return !isServiceCacheReplaced(Context.TELEPHONY_SERVICE)
                || !TelephonyCallIdentity.isFrameworkCacheInstalled(getProxyInvocation());
    }

    IBinder getPlatformServiceBinder() {
        Object base = getBase();
        return base instanceof IInterface ? ((IInterface) base).asBinder() : null;
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && TelephonyRawIpcPolicy.exposeWrapperBinder(NexBoxCore.get().isGuestProcess())) {
            return this;
        }
        if (NexBoxCore.get().isGuestProcess()) {
            TelephonyCallbackBackendPolicy.Decision callbackDecision =
                    TelephonyCallbackBackendPolicy.classify(
                            method.getDeclaringClass().getName(), method.getName(),
                            method.getReturnType().getName(),
                            parameterTypeNames(method));
            if (callbackDecision
                    == TelephonyCallbackBackendPolicy.Decision.REMOVAL_LOCAL) {
                ServiceContractDiagnostics.record("Telephony", method.getName(), "cleaned",
                        "guest_satellite_callback_local_only");
                return null;
            }
            if (callbackDecision
                    == TelephonyCallbackBackendPolicy.Decision.REGISTRATION_UNAVAILABLE
                    || callbackDecision
                    == TelephonyCallbackBackendPolicy.Decision.SIGNATURE_UNSUPPORTED) {
                String reason = callbackDecision
                        == TelephonyCallbackBackendPolicy.Decision.REGISTRATION_UNAVAILABLE
                        ? "guest_satellite_callback_backend_unavailable"
                        : "unsupported_satellite_callback_signature";
                ServiceContractDiagnostics.record("Telephony", method.getName(),
                        "rejected", reason);
                throw new UnsupportedOperationException(
                        "Guest satellite callback backend is unavailable");
            }
        }
        try {
            Object simResult = SimServiceHooks.handle(false, method, args);
            if (simResult != SimServiceHooks.UNHANDLED) return simResult;
            TelephonyCallIdentity.requireForwardedGuestDeclaration(method);
            // Position simulation exposes no synthesized framework CellInfo objects. Keep its
            // read-only empty cell view without confusing a permission failure with empty data.
            boolean virtualCells = isVirtualCellQuery(method.getName()) && hasVirtualCellView();
            if (NexBoxCore.get().isGuestProcess() && BActivityThread.getAppConfig() != null
                    && !virtualCells && !TelephonyCallIdentity.isIdentifierMethod(method.getName())) {
                TelephonyCallIdentity.requireDeclaration(method);
            }
            Object result = super.invoke(proxy, method, TelephonyCallIdentity.map(method, args));
            if (NexBoxCore.get().isGuestProcess()
                    && "getUiccCardsInfo".equals(method.getName())) {
                return UiccCardInfoAccessPolicy.sanitizeForGuest(method, result);
            }
            return result;
        }
        catch (SecurityException | IllegalArgumentException failure) {
            ServiceContractDiagnostics.record("Telephony", method.getName(), "rejected",
                    failure.getClass().getSimpleName());
            throw failure;
        }
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (TelephonyRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "Telephony", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest Telephony transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    private static boolean isVirtualCellQuery(String name) {
        return "getCellLocation".equals(name) || "getAllCellInfo".equals(name)
                || "getNeighboringCellInfo".equals(name) || "requestCellInfoUpdate".equals(name)
                || "requestCellInfoUpdateWithWorkSource".equals(name);
    }

    private static String[] parameterTypeNames(Method method) {
        Class<?>[] parameters = method.getParameterTypes();
        String[] names = new String[parameters.length];
        for (int index = 0; index < parameters.length; index++) {
            names[index] = parameters[index].getName();
        }
        return names;
    }

    private static boolean hasVirtualCellView() {
        return BLocationManager.isFakeLocationEnable() || DeviceSpoofManager.isCurrentProcessEnabled()
                && DeviceSpoofManager.getCurrentProfile().simProfile.enabled;
    }

    @ProxyMethod("getCellLocation")
    public static class GetCellLocation extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (hasVirtualCellView()) return null;
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getAllCellInfo")
    public static class GetAllCellInfo extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (hasVirtualCellView()) {
                if (!method.getReturnType().isInstance(Collections.emptyList())) {
                    throw new UnsupportedOperationException("Unsupported telephony cell-list return type");
                }
                return Collections.emptyList();
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getNeighboringCellInfo")
    public static class GetNeighboringCellInfo extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (hasVirtualCellView()) {
                if (!method.getReturnType().isInstance(Collections.emptyList())) {
                    throw new UnsupportedOperationException("Unsupported neighboring-cell return type");
                }
                return Collections.emptyList();
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethods({"requestCellInfoUpdate", "requestCellInfoUpdateWithWorkSource"})
    public static class RequestCellInfoUpdate extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!hasVirtualCellView()) return method.invoke(who, args);
            Class<?>[] parameters = method.getParameterTypes();
            boolean workSource = "requestCellInfoUpdateWithWorkSource".equals(method.getName());
            if (method.getReturnType() != void.class || parameters.length != (workSource ? 5 : 4)
                    || parameters[0] != int.class || !"android.telephony.ICellInfoCallback".equals(parameters[1].getName())
                    || parameters[2] != String.class || parameters[3] != String.class
                    || workSource && !"android.os.WorkSource".equals(parameters[4].getName())
                    || args == null || args.length != parameters.length || !parameters[1].isInstance(args[1])) {
                throw new UnsupportedOperationException("Unsupported virtual cell-info callback signature");
            }
            Method callback;
            try { callback = parameters[1].getDeclaredMethod("onCellInfo", List.class); }
            catch (NoSuchMethodException | SecurityException ordinaryFailure) {
                callback = HiddenApiBypass.getDeclaredMethod(parameters[1], "onCellInfo", List.class);
            }
            callback.setAccessible(true);
            callback.invoke(args[1], Collections.emptyList());
            return null;
        }
    }
}
