package com.nexbox.core.utils;

import android.content.pm.ApplicationInfo;

import black.android.content.pm.BRApplicationInfoL;

import java.io.File;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.nexbox.core.NexBoxCore;


public class AbiUtils {
    private final Set<String> mLibs = new HashSet<>();
    private static final Map<File, AbiUtils> sAbiUtilsMap = new HashMap<>();

    /**
     * Keep generated reflection proxies behind the core's public API. Bcore is itself shrunk
     * before the app's Release R8 pass, so app code must not link directly to those proxies.
     * Unknown fields remain unknown: callers should inspect the archive as a fallback.
     */
    public static String[] getInstalledAbis(ApplicationInfo application) {
        try {
            var info = BRApplicationInfoL.get(application);
            return new String[]{info.primaryCpuAbi(), info.secondaryCpuAbi()};
        } catch (RuntimeException failure) {
            Slog.w("AbiUtils", "Installed ABI fields unavailable; inspecting the APK instead", failure);
            return new String[0];
        }
    }

    public static boolean isSupport(File apkFile) {
        AbiUtils abiUtils = sAbiUtilsMap.get(apkFile);
        if (abiUtils == null) {
            abiUtils = new AbiUtils(apkFile);
            sAbiUtilsMap.put(apkFile, abiUtils);
        }
        if (abiUtils.isEmptyAib()) {
            return true;
        }

        if (NexBoxCore.is64Bit()) {
            return abiUtils.is64Bit();
        } else {
            return abiUtils.is32Bit();
        }
    }

    public AbiUtils(File apkFile) {
        ZipFile zipFile = null;
        try {
            zipFile = new ZipFile(apkFile);
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry zipEntry = entries.nextElement();
                String name = zipEntry.getName();
                if (name.startsWith("lib/arm64-v8a")) {
                    mLibs.add("arm64-v8a");
                } else if (name.startsWith("lib/armeabi")) {
                    mLibs.add("armeabi");
                } else if (name.startsWith("lib/armeabi-v7a")) {
                    mLibs.add("armeabi-v7a");
                }
            }
        } catch (Exception e) {
            Slog.e("AbiUtils", "Container operation failed", e);
        } finally {
            CloseUtils.close(zipFile);
        }
    }

    public boolean is64Bit() {
        return mLibs.contains("arm64-v8a");
    }

    public boolean is32Bit() {
        return mLibs.contains("armeabi") || mLibs.contains("armeabi-v7a");
    }

    public boolean isEmptyAib() {
        return mLibs.isEmpty();
    }
}
