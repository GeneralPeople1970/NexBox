package com.nexbox.core.fake.service;

import android.telecom.TelecomManager;

import com.nexbox.core.NexBoxCore;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

public final class TelecomManagerGuestApiGate {
    private static final Set<Method> INSTALLED_METHODS = ConcurrentHashMap.newKeySet();
    private static volatile boolean installAttempted;

    private TelecomManagerGuestApiGate() { }

    public static synchronized void installForGuest() {
        if (!NexBoxCore.get().isGuestProcess() || installAttempted) return;
        installAttempted = true;
        int found = 0;
        boolean complete = true;
        for (Method method : TelecomManager.class.getDeclaredMethods()) {
            if (!TelecomManagerGuestApiPolicy.isManagedName(method.getName())) continue;
            found++;
            if (!install(method)) complete = false;
        }
        if (found == 0) complete = false;
        ServiceContractDiagnostics.record("Telecom", "TelecomManagerGuestApiGate",
                complete ? "installed" : "partial",
                complete ? "guest_telecom_namespace_gated" : "framework_hook_install_incomplete");
    }

    private static boolean install(Method method) {
        synchronized (INSTALLED_METHODS) {
            if (INSTALLED_METHODS.contains(method)) return true;
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook(Integer.MAX_VALUE) {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!NexBoxCore.get().isGuestProcess()) return;
                        TelecomManagerGuestApiPolicy.Decision decision =
                                TelecomManagerGuestApiPolicy.classify(
                                        param.method instanceof Method ? (Method) param.method : null);
                        switch (decision) {
                            case NONE:
                                return;
                            case LOCAL_DEFAULT:
                                ServiceContractDiagnostics.record("Telecom",
                                        method.getName(), "defaulted",
                                        "guest_telecom_namespace_unavailable");
                                param.setResult(
                                        TelecomManagerGuestApiPolicy.localDefault(method));
                                return;
                            case REJECT_MUTATION:
                                ServiceContractDiagnostics.record("Telecom",
                                        method.getName(), "rejected",
                                        "guest_telecom_call_backend_unavailable");
                                param.setThrowable(new SecurityException(
                                        "Telecom call operations are unavailable in this guest"));
                                return;
                            case REJECT_QUERY:
                                ServiceContractDiagnostics.record("Telecom",
                                        method.getName(), "rejected",
                                        "guest_telecom_query_backend_unavailable");
                                param.setThrowable(new UnsupportedOperationException(
                                        "Telecom query is unavailable in this guest"));
                                return;
                            case REJECT_UNSUPPORTED_SIGNATURE:
                            default:
                                ServiceContractDiagnostics.record("Telecom",
                                        method.getName(), "rejected",
                                        "unsupported_telecom_guest_signature");
                                param.setThrowable(new UnsupportedOperationException(
                                        "Unsupported guest TelecomManager signature"));
                        }
                    }
                });
                INSTALLED_METHODS.add(method);
                return true;
            } catch (RuntimeException | LinkageError failure) {
                ServiceContractDiagnostics.record("Telecom", method.getName(),
                        "partial", "framework_hook_install_failed");
                return false;
            }
        }
    }
}
