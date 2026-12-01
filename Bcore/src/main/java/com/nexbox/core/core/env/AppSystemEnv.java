package com.nexbox.core.core.env;

import android.content.ComponentName;

import java.util.ArrayList;
import java.util.List;

import com.nexbox.core.NexBoxCore;


public class AppSystemEnv {
    private static final List<String> sSuPackages = new ArrayList<>();

    private static final List<String> sPreInstallPackages = new ArrayList<>();

    static {
        sSuPackages.add("com.noshufou.android.su");
        sSuPackages.add("com.noshufou.android.su.elite");
        sSuPackages.add("eu.chainfire.supersu");
        sSuPackages.add("com.koushikdutta.superuser");
        sSuPackages.add("com.thirdparty.superuser");
        sSuPackages.add("com.yellowes.su");



        
    }

    /** Checks the fixed compatibility allowlist without shared mutable membership state. */
    public static boolean isOpenPackage(String packageName) {
        if (packageName == null) return false;
        switch (packageName) {
            case "android":
            case "com.google.android.webview":
            case "com.google.android.webview.dev":
            case "com.google.android.webview.beta":
            case "com.google.android.webview.canary":
            case "com.android.webview":
            case "com.android.camera":
            case "com.android.talkback":
            case "com.miui.gallery":
            case "com.google.android.inputmethod.latin":
            case "com.osp.app.signin":
            case "com.sec.android.app.sbrowser":
            case "com.android.chrome":
            case "com.huawei.webview":
            case "com.coloros.safecenter":
                return true;
            default:
                return false;
        }
    }

    public static boolean isOpenPackage(ComponentName componentName) {
        return componentName != null && isOpenPackage(componentName.getPackageName());
    }

    public static boolean isBlackPackage(String packageName) {
        if (NexBoxCore.get().isHideRoot() && sSuPackages.contains(packageName)) {
            return true;
        }
        return false;
    }

    public static List<String> getPreInstallPackages() {
        return sPreInstallPackages;
    }
}
