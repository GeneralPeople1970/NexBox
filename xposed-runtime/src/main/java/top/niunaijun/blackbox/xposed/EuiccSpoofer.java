package top.niunaijun.blackbox.xposed;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.telephony.TelephonyManager;
import android.telephony.euicc.EuiccManager;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Built-in, guest-only capability spoofing, following HookEuicc's detection points.
 * Does not provide an LPA, download subscriptions, collect activation codes or change OMAPI access.
 */
public final class EuiccSpoofer {
    static final String SERVICE_ACTION = "android.service.euicc.EuiccService";
    private static final String SERVICE_PACKAGE = "com.nexbox.virtual.euicc";
    private static boolean installed;

    private EuiccSpoofer() {}

    /** Caller must be binding a virtual application; no external Xposed module is needed. */
    public static synchronized boolean install() {
        if (installed) return true;
        List<XC_MethodHook.Unhook> hooks = new ArrayList<>();
        try {
            if (!NativeBridge.initializeGuest()) throw new IllegalStateException(NativeBridge.getError());
            Class<?> packageManager = Class.forName("android.app.ApplicationPackageManager");
            hookOverloads(hooks, packageManager, "hasSystemFeature", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (PackageManager.FEATURE_TELEPHONY_EUICC.equals(param.args[0])) {
                        param.setResult(true);
                    }
                }
            });
            hooks.add(XposedBridge.hookMethod(EuiccManager.class.getDeclaredMethod("isEnabled"),
                    constant(true)));
            hooks.add(XposedBridge.hookMethod(TelephonyManager.class.getDeclaredMethod("getCardIdForDefaultEuicc"),
                    constant(0)));
            hookOverloads(hooks, packageManager, "queryIntentServices", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) return;
                    Object result = param.getResult();
                    if (result == null || result instanceof List<?>) {
                        param.setResult(servicesFor((Intent) param.args[0], (List<?>) result));
                    }
                }
            });
            installed = true;
            return true;
        } catch (Throwable failure) {
            // A failed installation must not leave a device reporting only half the capabilities.
            for (XC_MethodHook.Unhook hook : hooks) hook.unhook();
            Log.e("NexBox-eSIM", "Unable to install guest eSIM spoofing", failure);
            return false;
        }
    }

    private static XC_MethodHook constant(Object value) {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                param.setResult(value);
            }
        };
    }

    private static void hookOverloads(List<XC_MethodHook.Unhook> hooks, Class<?> owner,
            String name, XC_MethodHook callback) throws NoSuchMethodException {
        int before = hooks.size();
        for (Method method : owner.getDeclaredMethods()) {
            if (method.getName().equals(name)) hooks.add(XposedBridge.hookMethod(method, callback));
        }
        if (hooks.size() == before) throw new NoSuchMethodException(owner.getName() + "." + name);
    }

    static List<?> servicesFor(Intent intent, List<?> existing) {
        if (intent == null || !SERVICE_ACTION.equals(intent.getAction())
                || (existing != null && !existing.isEmpty())
                || intent.getComponent() != null
                || (intent.getPackage() != null && !SERVICE_PACKAGE.equals(intent.getPackage()))) {
            return existing;
        }
        ServiceInfo service = new ServiceInfo();
        service.packageName = SERVICE_PACKAGE;
        service.name = SERVICE_PACKAGE + ".EuiccService";
        service.permission = "android.permission.BIND_EUICC_SERVICE";
        service.enabled = true;
        service.exported = true;
        service.applicationInfo = new ApplicationInfo();
        service.applicationInfo.packageName = SERVICE_PACKAGE;
        service.applicationInfo.enabled = true;
        ResolveInfo info = new ResolveInfo();
        info.serviceInfo = service;
        return Collections.singletonList(info);
    }
}
