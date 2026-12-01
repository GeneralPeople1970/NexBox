package com.nexbox.core.fake.service;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;

import com.nexbox.core.core.env.AppSystemEnv;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class GuestSystemPackageFallbackPolicy {
    private GuestSystemPackageFallbackPolicy() { }

    static boolean allowsHostPackage(String packageName) {
        return packageName != null && AppSystemEnv.isOpenPackage(packageName);
    }

    static boolean isSupportedIntentQuerySignature(Method method, Object[] args) {
        if (method == null || args == null || args.length != 4) return false;
        Class<?>[] types = method.getParameterTypes();
        return types.length == 4 && types[0] == Intent.class && types[1] == String.class
                && (types[2] == int.class || types[2] == long.class) && types[3] == int.class;
    }

    static boolean isSupportedProviderQuerySignature(Method method, Object[] args) {
        if (method == null || args == null || args.length != 3) return false;
        Class<?>[] types = method.getParameterTypes();
        return types.length == 3 && types[0] == String.class
                && (types[1] == int.class || types[1] == long.class) && types[2] == int.class;
    }

    static boolean allowsHostIntentQuery(Intent intent) {
        if (intent == null) return false;
        Intent selector = intent.getSelector();
        if (selector != null) return allowsHostIntentQuery(selector);
        String packageName = intent.getPackage();
        ComponentName component = intent.getComponent();
        if (component != null) {
            String componentPackage = component.getPackageName();
            if (packageName != null && !packageName.equals(componentPackage)) return false;
            packageName = componentPackage;
        }
        return allowsHostPackage(packageName);
    }

    static ResolveInfo allowActivity(ResolveInfo hostResult) {
        return hostResult != null && hostResult.activityInfo != null
                && allowsHostPackage(hostResult.activityInfo.packageName) ? hostResult : null;
    }

    static ResolveInfo allowService(ResolveInfo hostResult) {
        return hostResult != null && hostResult.serviceInfo != null
                && allowsHostPackage(hostResult.serviceInfo.packageName) ? hostResult : null;
    }

    static List<ResolveInfo> filterHostActivities(List<ResolveInfo> hostResults) {
        if (hostResults == null || hostResults.isEmpty()) return Collections.emptyList();
        ArrayList<ResolveInfo> allowed = new ArrayList<>(hostResults.size());
        for (ResolveInfo result : hostResults) {
            ResolveInfo visible = allowActivity(result);
            if (visible != null) allowed.add(visible);
        }
        return allowed;
    }
}
