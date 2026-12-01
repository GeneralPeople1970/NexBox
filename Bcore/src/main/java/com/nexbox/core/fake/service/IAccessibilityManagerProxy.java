package com.nexbox.core.fake.service;

import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.os.IBinder;
import android.os.Bundle;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.View;

import java.lang.reflect.Method;
import java.util.Collections;

import black.android.os.BRServiceManager;
import black.android.view.accessibility.BRIAccessibilityManagerStub;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethods;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;


public class IAccessibilityManagerProxy extends BinderInvocationStub {
    public static final String TAG = "AccessibilityManagerStub";

    public IAccessibilityManagerProxy() {
        super(BRServiceManager.get().getService(Context.ACCESSIBILITY_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIAccessibilityManagerStub.get().asInterface(BRServiceManager.get().getService(Context.ACCESSIBILITY_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.ACCESSIBILITY_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        boolean guestProcess = NexBoxCore.get().isGuestProcess();
        if ("asBinder".equals(method.getName()) && method.getParameterCount() == 0
                && AccessibilityManagerRawIpcPolicy.exposeWrapperBinder(guestProcess)) {
            return this;
        }
        if (guestProcess && method.getDeclaringClass() == Object.class) {
            if ("equals".equals(method.getName())) return args != null && args.length == 1 && proxy == args[0];
            if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
            if ("toString".equals(method.getName())) {
                return "AccessibilityManagerProxy@" + Integer.toHexString(System.identityHashCode(proxy));
            }
        }
        if (guestProcess && ReplaceUserId.isGuestBootstrapMethod(method)) {
            return ReplaceUserId.guestBootstrapValue(method);
        }
        if (guestProcess && ReplaceUserId.isGuestLocalNoOpMethod(method)) {
            ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                    "rejected", "guest_accessibility_state_not_virtualized");
            return null;
        }
        if (guestProcess && ReplaceUserId.isGuestUnsupportedMethod(method.getName())) {
            ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                    "rejected", "guest_accessibility_state_not_virtualized");
            throw new UnsupportedOperationException("Guest AccessibilityManager API is unavailable");
        }
        if (guestProcess && !ReplaceUserId.isGuestCleanupMethod(method.getName())) {
            try {
                VirtualUserQueries.current();
            } catch (Exception failure) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "guest_generation_unavailable");
                throw new SecurityException(
                        "AccessibilityManager guest generation is unavailable");
            }
        }
        if (guestProcess && !ReplaceUserId.isKnownGuestMethod(method)) {
            ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                    "rejected", "unsupported_method_signature");
            throw new UnsupportedOperationException(
                    "Unsupported guest AccessibilityManager method");
        }
        if (guestProcess && ReplaceUserId.isGuestLocalDefaultMethod(method)) {
            return ReplaceUserId.guestLocalDefaultValue(method);
        }
        if (guestProcess && ReplaceUserId.isGuestAidlMetadataMethod(method)) {
            return super.invoke(proxy, method, args);
        }
        if (guestProcess && ReplaceUserId.isGuestPolicyHookMethod(method)) {
            return ReplaceUserId.invokeGuestPolicy(getBase(), method, args);
        }
        if (guestProcess) {
            ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                    "rejected", "unsupported_method_signature");
            throw new UnsupportedOperationException(
                    "Unsupported guest AccessibilityManager method");
        }
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (AccessibilityManagerRawIpcPolicy.rejectRawTransact(NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "AccessibilityManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest AccessibilityManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethods({"interrupt", "sendAccessibilityEvent", "addClient",
            "removeClient",
            "getInstalledAccessibilityServiceList", "getEnabledAccessibilityServiceList",
            "addAccessibilityInteractionConnection", "removeAccessibilityInteractionConnection",
            "getWindowToken", "enableTrustedAccessibilityService",
            "setTrustedAccessibilityServiceForTesting", "isAccessibilityServiceWarningRequired",
            "enableShortcutsForTargets", "getA11yFeatureToTileMap",
            "getAccessibilityShortcutTargets", "performAccessibilityShortcut",
            "registerSystemAction", "unregisterSystemAction",
            "notifyAccessibilityButtonClicked", "notifyAccessibilityButtonLongClicked",
            "registerProxyForDisplay", "unregisterProxyForDisplay",
            "attachAccessibilityOverlayToDisplay", "notifyQuickSettingsTilesChanged",
            "enableMagnificationAndZoomIn", "setSystemAudioCaptioningEnabled",
            "isSystemAudioCaptioningUiEnabled", "setSystemAudioCaptioningUiEnabled",
            "setAccessibilityWindowAttributes", "isAccessibilityServiceTargetAllowed",
            "isAccessibilityTargetAllowed", "sendRestrictedDialogIntent",
            "associateEmbeddedHierarchy", "disassociateEmbeddedHierarchy",
            "registerUiTestAutomationService", "unregisterUiTestAutomationService",
            "setPictureInPictureActionReplacingConnection", "injectInputEventToInputFilter",
            "notifyAccessibilityButtonVisibilityChanged", "setMagnificationConnection",
            "startFlashNotificationSequence", "stopFlashNotificationSequence",
            "startFlashNotificationEvent", "registerUserInitializationCompleteCallback",
            "unregisterUserInitializationCompleteCallback"})
    public static class ReplaceUserId extends MethodHook {
        static Object invokeGuestPolicy(Object who, Method method, Object[] args) throws Throwable {
            ReplaceUserId policy = new ReplaceUserId();
            try {
                Object result = policy.beforeHook(who, method, args);
                if (result != null) return result;
                return policy.afterHook(policy.hook(who, method, args));
            } catch (java.lang.reflect.InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            }
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!NexBoxCore.get().isGuestProcess()) {
                return method.invoke(who, args);
            }
            if (isGuestBootstrapMethod(method)) {
                return guestBootstrapValue(method);
            }
            if (isGuestLocalDefaultMethod(method)) {
                return guestLocalDefaultValue(method);
            }
            if (isGuestLocalNoOpMethod(method)) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "guest_accessibility_state_not_virtualized");
                return null;
            }
            if (isGuestUnsupportedMethod(method.getName())) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "guest_accessibility_state_not_virtualized");
                throw new UnsupportedOperationException(
                        "Guest AccessibilityManager API is unavailable");
            }
            if ("removeAccessibilityInteractionConnection".equals(method.getName())) {
                if (!matchesNamed(method, "void", "android.view.IWindow")) {
                    ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                            "rejected", "unsupported_callback_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported AccessibilityManager callback signature");
                }
                requireLocalInterface(method, args, 0, "android.view.IWindow",
                        "window_callback_not_local");
                return method.invoke(who, args);
            }
            int userIdIndex = userIdIndex(method);
            if (userIdIndex == -2) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "unsupported_user_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest AccessibilityManager signature");
            }
            if (userIdIndex < 0 || args == null || args.length != method.getParameterTypes().length
                    || userIdIndex >= args.length || !(args[userIdIndex] instanceof Integer)) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "unsupported_user_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest AccessibilityManager signature");
            }
            int hostUserId = NexBoxCore.getHostUserId();
            if (hostUserId < 0) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "host_user_unavailable");
                throw new SecurityException("Accessibility host user is unavailable");
            }
            int requestedUserId = (Integer) args[userIdIndex];
            if (!isAllowedUserId(requestedUserId, hostUserId)) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "user_not_owned_by_host_process");
                throw new SecurityException(
                        "AccessibilityManager user must be the current host Android user");
            }
            if (requestedUserId == 0 && hostUserId != 0) {
                args[userIdIndex] = hostUserId;
            }
            if ("addClient".equals(method.getName())) {
                requireLocalClient(method, args);
            } else if ("removeClient".equals(method.getName())) {
                requireLocalClient(method, args);
            } else if ("addAccessibilityInteractionConnection".equals(method.getName())) {
                requireLocalInterface(method, args, 0, "android.view.IWindow",
                        "window_callback_not_local");
                requireLocalInterface(method, args, 2,
                        "android.view.accessibility.IAccessibilityInteractionConnection",
                        "interaction_callback_not_local");
                rewriteInteractionCallerPackage(method, args);
            }
            try {
                return method.invoke(who, args);
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                if (cause instanceof SecurityException || cause instanceof IllegalArgumentException) {
                    String msg = cause.getMessage();
                    if (msg != null && (msg.contains("INTERACT_ACROSS_USERS")
                            || msg.contains("access user 0")
                            || msg.contains("getPackagesForUid")
                            || msg.contains("run as user 0"))) {
                        Slog.w(TAG, "Bypassing accessibility cross-user enforcement in " + method.getName() + ": " + msg);
                        return safeReturnValue(method);
                    }
                }
                throw cause;
            }
        }

        static boolean isGuestUnsupportedMethod(String methodName) {
            switch (methodName) {
                case "interrupt":
                case "enableTrustedAccessibilityService":
                case "setTrustedAccessibilityServiceForTesting":
                case "isAccessibilityServiceWarningRequired":
                case "performAccessibilityShortcut":
                case "enableShortcutsForTargets":
                case "getA11yFeatureToTileMap":
                case "getAccessibilityShortcutTargets":
                case "getWindowToken":
                case "registerSystemAction":
                case "unregisterSystemAction":
                case "notifyAccessibilityButtonClicked":
                case "notifyAccessibilityButtonLongClicked":
                case "registerProxyForDisplay":
                case "unregisterProxyForDisplay":
                case "attachAccessibilityOverlayToDisplay":
                case "notifyQuickSettingsTilesChanged":
                case "enableMagnificationAndZoomIn":
                case "setSystemAudioCaptioningEnabled":
                case "isSystemAudioCaptioningUiEnabled":
                case "setSystemAudioCaptioningUiEnabled":
                case "isAccessibilityServiceTargetAllowed":
                case "sendRestrictedDialogIntent":
                case "isAccessibilityTargetAllowed":
                case "associateEmbeddedHierarchy":
                case "disassociateEmbeddedHierarchy":
                case "registerUiTestAutomationService":
                case "unregisterUiTestAutomationService":
                case "setPictureInPictureActionReplacingConnection":
                case "injectInputEventToInputFilter":
                case "notifyAccessibilityButtonVisibilityChanged":
                case "setMagnificationConnection":
                case "startFlashNotificationSequence":
                case "stopFlashNotificationSequence":
                case "startFlashNotificationEvent":
                case "registerUserInitializationCompleteCallback":
                case "unregisterUserInitializationCompleteCallback":
                    return true;
                default:
                    return false;
            }
        }

        static boolean isGuestCleanupMethod(String methodName) {
            return "removeClient".equals(methodName)
                    || "removeAccessibilityInteractionConnection".equals(methodName);
        }

        static boolean isGuestLocalDefaultMethod(Method method) {
            if (method == null) return false;
            Class<?>[] parameterTypes = method.getParameterTypes();
            String[] parameterNames = new String[parameterTypes.length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterNames[index] = parameterTypes[index].getName();
            }
            return isGuestLocalDefaultSignature(
                    method.getName(), method.getReturnType().getName(), parameterNames);
        }

        static boolean isGuestLocalDefaultSignature(String methodName, String returnType,
                String... parameterTypes) {
            if ("addClient".equals(methodName)) {
                return matchesNamedSignature(returnType, parameterTypes, "long",
                        "android.view.accessibility.IAccessibilityManagerClient", "int");
            }
            if ("removeClient".equals(methodName)) {
                return matchesNamedSignature(returnType, parameterTypes, "boolean",
                        "android.view.accessibility.IAccessibilityManagerClient", "int");
            }
            if ("getInstalledAccessibilityServiceList".equals(methodName)) {
                return ("android.content.pm.ParceledListSlice".equals(returnType)
                        || "java.util.List".equals(returnType))
                        && matchesNamedParameters(parameterTypes, "int");
            }
            if ("getEnabledAccessibilityServiceList".equals(methodName)) {
                return matchesNamedSignature(returnType, parameterTypes, "java.util.List",
                        "int", "int");
            }
            if ("addAccessibilityInteractionConnection".equals(methodName)) {
                return matchesNamedSignature(returnType, parameterTypes, "int",
                        "android.view.IWindow", "android.os.IBinder",
                        "android.view.accessibility.IAccessibilityInteractionConnection",
                        "java.lang.String", "int");
            }
            return "removeAccessibilityInteractionConnection".equals(methodName)
                    && matchesNamedSignature(returnType, parameterTypes, "void",
                    "android.view.IWindow");
        }

        private static boolean matchesNamedParameters(String[] actualParameterTypes,
                String... parameterTypes) {
            if (actualParameterTypes.length != parameterTypes.length) return false;
            for (int index = 0; index < actualParameterTypes.length; index++) {
                if (!parameterTypes[index].equals(actualParameterTypes[index])) return false;
            }
            return true;
        }

        static Object guestLocalDefaultValue(Method method) {
            if (!isGuestLocalDefaultMethod(method)) {
                throw new IllegalArgumentException("Unsupported guest AccessibilityManager default");
            }
            switch (method.getName()) {
                case "addClient":
                    return 0L;
                case "removeClient":
                    return false;
                case "addAccessibilityInteractionConnection":
                    return View.NO_ID;
                case "getInstalledAccessibilityServiceList":
                case "getEnabledAccessibilityServiceList":
                    if (java.util.List.class.isAssignableFrom(method.getReturnType())) {
                        return Collections.emptyList();
                    }
                    return ParceledListSliceCompat.create(method, Collections.emptyList());
                case "removeAccessibilityInteractionConnection":
                    return null;
                default:
                    throw new IllegalArgumentException(
                            "No guest AccessibilityManager default: " + method.getName());
            }
        }

        static boolean isGuestBootstrapMethod(Method method) {
            if (method == null) return false;
            String name = method.getName();
            return ("getRecommendedTimeoutMillis".equals(name) && matchesNamed(method, "long"))
                    || (("getFocusStrokeWidth".equals(name) || "getFocusColor".equals(name))
                    && matchesNamed(method, "int"));
        }

        static Object guestBootstrapValue(Method method) {
            if ("getRecommendedTimeoutMillis".equals(method.getName())
                    && matchesNamed(method, "long")) return 0L;
            if ("getFocusStrokeWidth".equals(method.getName()) && matchesNamed(method, "int")) {
                return focusStrokeWidth();
            }
            if ("getFocusColor".equals(method.getName()) && matchesNamed(method, "int")) {
                return focusColor();
            }
            throw new IllegalArgumentException("Unsupported AccessibilityManager bootstrap method");
        }

        static boolean isGuestLocalNoOpMethod(Method method) {
            if (method == null) return false;
            Class<?>[] parameterTypes = method.getParameterTypes();
            String[] parameterNames = new String[parameterTypes.length];
            for (int index = 0; index < parameterTypes.length; index++) {
                parameterNames[index] = parameterTypes[index].getName();
            }
            return isGuestLocalNoOpSignature(method.getName(), method.getReturnType().getName(),
                    parameterNames);
        }

        static boolean isGuestLocalNoOpSignature(String methodName, String returnType,
                String... parameterTypes) {
            if ("sendAccessibilityEvent".equals(methodName)) {
                return matchesNamedSignature(returnType, parameterTypes, "void",
                        "android.view.accessibility.AccessibilityEvent", "int");
            }
            if ("setAccessibilityWindowAttributes".equals(methodName)) {
                return matchesNamedSignature(returnType, parameterTypes, "void", "int", "int", "int",
                        "android.view.accessibility.AccessibilityWindowAttributes");
            }
            return false;
        }

        private static boolean matchesNamedSignature(String actualReturnType,
                String[] actualParameterTypes, String returnType, String... parameterTypes) {
            if (!returnType.equals(actualReturnType)
                    || actualParameterTypes.length != parameterTypes.length) return false;
            for (int index = 0; index < actualParameterTypes.length; index++) {
                if (!parameterTypes[index].equals(actualParameterTypes[index])) return false;
            }
            return true;
        }

        private static int focusStrokeWidth() {
            Resources resources = guestResources();
            int resourceId = resources.getIdentifier(
                    "accessibility_focus_highlight_stroke_width", "dimen", "android");
            if (resourceId != 0) {
                try {
                    return resources.getDimensionPixelSize(resourceId);
                } catch (Resources.NotFoundException ignored) {
                }
            }
            return (int) (4 * resources.getDisplayMetrics().density);
        }

        private static int focusColor() {
            Resources resources = guestResources();
            int resourceId = resources.getIdentifier(
                    "accessibility_focus_highlight_color", "color", "android");
            if (resourceId != 0) {
                try {
                    return resources.getColor(resourceId);
                } catch (Resources.NotFoundException ignored) {
                }
            }
            return 0xbf39b500;
        }

        private static Resources guestResources() {
            Application application = BActivityThread.getApplication();
            return application == null ? Resources.getSystem() : application.getResources();
        }

        static boolean isKnownGuestMethod(Method method) {
            String name = method.getName();
            if (isGuestUnsupportedMethod(name)) return true;
            if (isGuestBootstrapMethod(method) || isGuestLocalDefaultMethod(method)
                    || isGuestLocalNoOpMethod(method)) return true;
            if (isGuestAidlMetadataMethod(method)) return true;
            if ("removeAccessibilityInteractionConnection".equals(name)) {
                return matchesNamed(method, "void", "android.view.IWindow");
            }
            return userIdIndex(method) >= 0;
        }

        static boolean isGuestAidlMetadataMethod(Method method) {
            if (method == null) return false;
            if ("getInterfaceVersion".equals(method.getName())) {
                return matchesNamed(method, "int");
            }
            if ("getInterfaceHash".equals(method.getName())) {
                return matchesNamed(method, "java.lang.String");
            }
            return false;
        }

        static boolean isGuestPolicyHookMethod(Method method) {
            return isKnownGuestMethod(method) && !isGuestAidlMetadataMethod(method)
                    && !isGuestBootstrapMethod(method) && !isGuestLocalDefaultMethod(method)
                    && !isGuestLocalNoOpMethod(method) && !isGuestUnsupportedMethod(method.getName());
        }

        static boolean isAllowedUserId(int requestedUserId, int hostUserId) {
            return hostUserId >= 0 && (requestedUserId == 0 || requestedUserId == hostUserId);
        }

        static int userIdIndex(Method method) {
            if (method == null) return -1;
            String name = method.getName();
            switch (name) {
                case "interrupt":
                    return matches(method, void.class, int.class) ? 0 : -1;
                case "sendAccessibilityEvent":
                    return matches(method, void.class,
                            android.view.accessibility.AccessibilityEvent.class, int.class) ? 1 : -1;
                case "addClient":
                    return matchesNamed(method, "long",
                            "android.view.accessibility.IAccessibilityManagerClient", "int") ? 1 : -1;
                case "removeClient":
                    return matchesNamed(method, "boolean",
                            "android.view.accessibility.IAccessibilityManagerClient", "int") ? 1 : -1;
                case "getInstalledAccessibilityServiceList":
                    return matchesNamed(method, "android.content.pm.ParceledListSlice", "int")
                            || matchesNamed(method, "java.util.List", "int") ? 0 : -1;
                case "getEnabledAccessibilityServiceList":
                    return matchesNamed(method, "java.util.List", "int", "int") ? 1 : -1;
                case "addAccessibilityInteractionConnection":
                    return matchesNamed(method, "int", "android.view.IWindow", "android.os.IBinder",
                            "android.view.accessibility.IAccessibilityInteractionConnection",
                            "java.lang.String", "int") ? 4 : -1;
                case "removeAccessibilityInteractionConnection":
                    return -1;
                case "getWindowToken":
                    return matchesNamed(method, "android.os.IBinder", "int", "int") ? 1 : -1;
                case "enableTrustedAccessibilityService":
                    return matchesNamed(method, "boolean",
                            "android.content.ComponentName", "int") ? 1 : -1;
                case "enableShortcutsForTargets":
                    return matchesNamed(method, "void", "boolean", "int", "java.util.List", "int")
                            ? 3 : -1;
                case "getA11yFeatureToTileMap":
                    return matchesNamed(method, "android.os.Bundle", "int") ? 0 : -1;
                case "getAccessibilityShortcutTargets":
                    if (matchesNamed(method, "java.util.List", "int", "int")) return 1;
                    return matchesNamed(method, "java.util.List", "int") ? -2 : -1;
                case "setSystemAudioCaptioningEnabled":
                case "setSystemAudioCaptioningUiEnabled":
                    return matchesNamed(method, "void", "boolean", "int") ? 1 : -1;
                case "isSystemAudioCaptioningUiEnabled":
                    return matchesNamed(method, "boolean", "int") ? 0 : -1;
                case "setAccessibilityWindowAttributes":
                    return matchesNamed(method, "void", "int", "int", "int",
                            "android.view.accessibility.AccessibilityWindowAttributes") ? 2 : -1;
                case "isAccessibilityServiceTargetAllowed":
                case "sendRestrictedDialogIntent":
                    return matchesNamed(method, "boolean",
                            "android.accessibilityservice.AccessibilityServiceInfo", "int") ? 1 : -1;
                case "notifyQuickSettingsTilesChanged":
                    return matchesNamed(method, "void", "int", "java.util.List") ? 0 : -1;
                default:
                    return -1;
            }
        }

        private static void requireLocalClient(Method method, Object[] args) {
            final String descriptor =
                    "android.view.accessibility.IAccessibilityManagerClient";
            requireLocalInterface(method, args, 0, descriptor,
                    "client_callback_not_local");
        }

        private static void rewriteInteractionCallerPackage(Method method, Object[] args) {
            final int packageIndex = 3;
            if (args == null || packageIndex >= args.length || !(args[packageIndex] instanceof String)) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "caller_package_unavailable");
                throw new UnsupportedOperationException(
                        "Unsupported AccessibilityManager interaction caller signature");
            }
            String guestPackage = BActivityThread.getAppPackageName();
            if (guestPackage == null || guestPackage.isEmpty()
                    || !guestPackage.equals(args[packageIndex])) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "package_not_owned_by_current_guest");
                throw new SecurityException(
                        "Accessibility interaction package must match the current guest");
            }
            String hostPackage = NexBoxCore.getHostPkg();
            if (hostPackage == null || hostPackage.isEmpty()) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "host_identity_unavailable");
                throw new SecurityException(
                        "Accessibility host identity is unavailable");
            }
            args[packageIndex] = hostPackage;
        }

        private static void requireLocalInterface(Method method, Object[] args,
                int parameterIndex, String descriptor, String reason) {
            Class<?>[] parameterTypes = method.getParameterTypes();
            if (args == null || args.length != parameterTypes.length || parameterIndex < 0
                    || parameterIndex >= args.length
                    || !descriptor.equals(parameterTypes[parameterIndex].getName())
                    || !(args[parameterIndex] instanceof IInterface)) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", "unsupported_callback_signature");
                throw new UnsupportedOperationException(
                        "Unsupported AccessibilityManager callback signature");
            }
            IInterface callback = (IInterface) args[parameterIndex];
            IBinder binder = callback.asBinder();
            if (binder == null || !binder.isBinderAlive()
                    || !descriptor.equals(safeDescriptor(binder))
                    || binder.queryLocalInterface(descriptor) != callback) {
                ServiceContractDiagnostics.record("AccessibilityManager", method.getName(),
                        "rejected", reason);
                throw new SecurityException(
                        "AccessibilityManager callback must belong to the current guest process");
            }
        }

        private static String safeDescriptor(IBinder binder) {
            try {
                return binder.getInterfaceDescriptor();
            } catch (RemoteException failure) {
                return null;
            }
        }

        private static boolean matches(Method method, Class<?> returnType,
                Class<?>... parameterTypes) {
            if (method.getReturnType() != returnType) return false;
            Class<?>[] actual = method.getParameterTypes();
            if (actual.length != parameterTypes.length) return false;
            for (int index = 0; index < actual.length; index++) {
                if (actual[index] != parameterTypes[index]) return false;
            }
            return true;
        }

        private static boolean matchesNamed(Method method, String returnType, String... parameterTypes) {
            if (!returnType.equals(method.getReturnType().getName())) return false;
            Class<?>[] actual = method.getParameterTypes();
            if (actual.length != parameterTypes.length) return false;
            for (int index = 0; index < actual.length; index++) {
                if (!parameterTypes[index].equals(actual[index].getName())) return false;
            }
            return true;
        }

        static Object safeReturnValue(Method method) {
            Class<?> rt = method.getReturnType();
            if (rt == null || rt == Void.TYPE) {
                return null;
            }
            if ("getInstalledAccessibilityServiceList".equals(method.getName())
                    || "getEnabledAccessibilityServiceList".equals(method.getName())) {
                if (java.util.List.class.isAssignableFrom(rt)) {
                    return Collections.emptyList();
                }
                if ("android.content.pm.ParceledListSlice".equals(rt.getName())) {
                    return ParceledListSliceCompat.create(method, Collections.emptyList());
                }
            }
            if ("getA11yFeatureToTileMap".equals(method.getName())
                    && "android.os.Bundle".equals(rt.getName())) {
                return new Bundle();
            }
            if (rt == Boolean.TYPE) {
                return false;
            }
            if (rt == Integer.TYPE) {
                if ("addAccessibilityInteractionConnection".equals(method.getName())) {
                    return View.NO_ID;
                }
                return 0;
            }
            if (rt == Long.TYPE) {
                return 0L;
            }
            if (rt == Float.TYPE) {
                return 0f;
            }
            if (rt == Double.TYPE) {
                return 0d;
            }
            return null;
        }
    }
}
