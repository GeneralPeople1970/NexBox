package com.nexbox.core.core;

import com.nexbox.core.utils.Slog;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.os.Process;
import android.text.TextUtils;

import java.io.File;
import java.util.HashMap;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.nexbox.core.NexBoxCore;

import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.utils.BzFileUtils;
import com.nexbox.core.utils.TrieTree;


@SuppressLint("SdCardPath")
public class IOCore {
    public static final String TAG = "IOCore";

    private static final IOCore sIOCore = new IOCore();
    private static final TrieTree mTrieTree = new TrieTree();
    private static final TrieTree sBlackTree = new TrieTree();
    private final Map<String, String> mRedirectMap = new LinkedHashMap<>();
    private final Map<String, String> mSharedMediaRedirects = new LinkedHashMap<>();
    private volatile Map<String, String> mHistoricalRoots = Collections.emptyMap();
    private volatile File mInternalRoot;
    private volatile File mExternalRoot;

    private static final Map<String, Map<String, String>> sCachePackageRedirect = new HashMap<>();

    public static IOCore get() {
        return sIOCore;
    }

    
    public void addRedirect(String origPath, String redirectPath) {
        if (TextUtils.isEmpty(origPath) || TextUtils.isEmpty(redirectPath) || mRedirectMap.get(origPath) != null)
            return;
        
        mTrieTree.add(origPath);
        mRedirectMap.put(origPath, redirectPath);
        File redirectFile = new File(redirectPath);
        if (!redirectFile.exists()) {
            BzFileUtils.mkdirs(redirectPath);
        }
        NativeCore.addIORule(origPath, redirectPath);
    }

    public void addBlackRedirect(String path) {
        if (TextUtils.isEmpty(path))
            return;
        sBlackTree.add(path);
    }

    public String redirectPath(String path) {
        if (TextUtils.isEmpty(path))
            return path;
        String relocated = relocateHistoricalPath(path);
        if (!path.equals(relocated)) return relocated;
        if (inside(path, mInternalRoot) || inside(path, mExternalRoot)) {
            return path;
        }
        // The legacy trie returns the shortest prefix (/sdcard). Media directories
        // must be resolved first so Java and native IO use the same shared library.
        for (Map.Entry<String, String> rule : mSharedMediaRedirects.entrySet()) {
            if (path.equals(rule.getKey()) || path.startsWith(rule.getKey() + "/")) {
                return rule.getValue() + path.substring(rule.getKey().length());
            }
        }
        String search = sBlackTree.search(path);
        if (!TextUtils.isEmpty(search))
            return search;

        
        String key = mTrieTree.search(path);
        if (!TextUtils.isEmpty(key))
            path = path.replace(key, Objects.requireNonNull(mRedirectMap.get(key)));

        return path;
    }

    public File redirectPath(File path) {
        if (path == null)
            return null;
        String pathStr = path.getAbsolutePath();
        return new File(redirectPath(pathStr));
    }

    public String redirectPath(String path, Map<String, String> rule) {
        if (TextUtils.isEmpty(path))
            return path;
        String relocated = relocateHistoricalPath(path);
        if (!path.equals(relocated)) return relocated;

        
        String key = mTrieTree.search(path);
        if (!TextUtils.isEmpty(key))
            path = path.replace(key, Objects.requireNonNull(rule.get(key)));

        return path;
    }

    public File redirectPath(File path, Map<String, String> rule) {
        if (path == null)
            return null;
        String pathStr = path.getAbsolutePath();
        return new File(redirectPath(pathStr, rule));
    }

    

    public void enableRedirect(Context context) {
        // OsStub can run while BEnvironment itself is initializing. Cache the finished
        // layout here rather than recursively asking BEnvironment from every IO call.
        mInternalRoot = BEnvironment.getVirtualRoot();
        mExternalRoot = BEnvironment.getExternalVirtualRoot();
        mHistoricalRoots = BEnvironment.getLegacyRootMappings();
        Map<String, String> rule = new LinkedHashMap<>();
        // Preserve guest-stored absolute paths after the physical root move. These
        // exact, journaled root aliases must precede broad emulated-storage rules.
        rule.putAll(mHistoricalRoots);
        Set<String> blackRule = new HashSet<>();
        String packageName = context.getPackageName();

        // Prepare and preserve legacy files before exposing the shared Download path.
        // Failure must not fall through to a partially configured storage mapping.
        com.nexbox.core.media.NexBoxMediaStore.prepareSharedStorage();

        try {
            ApplicationInfo packageInfo = NexBoxCore.getBPackageManager().getApplicationInfo(packageName, PackageManager.GET_META_DATA, NexBoxCore.getUserId());
            int systemUserId = NexBoxCore.getHostUserId();
            rule.put(String.format("/data/data/%s/lib", packageName), packageInfo.nativeLibraryDir);
            rule.put(String.format("/data/user/%d/%s/lib", systemUserId, packageName), packageInfo.nativeLibraryDir);

            rule.put(String.format("/data/data/%s", packageName), packageInfo.dataDir);
            rule.put(String.format("/data/user/%d/%s", systemUserId, packageName), packageInfo.dataDir);

            
            File profilesRoot = new File(BEnvironment.getVirtualRoot(), "profiles");
            BzFileUtils.mkdirs(profilesRoot.getAbsolutePath());
            
            rule.put("/data/misc/profiles", profilesRoot.getAbsolutePath());

            File profilesCurDir = new File(profilesRoot, String.format("cur/%d/%s", NexBoxCore.getUserId(), packageName));
            File profilesRefDir = new File(profilesRoot, String.format("ref/%d/%s", NexBoxCore.getUserId(), packageName));
            BzFileUtils.mkdirs(profilesCurDir.getAbsolutePath());
            BzFileUtils.mkdirs(profilesRefDir.getAbsolutePath());
            rule.put(String.format("/data/misc/profiles/cur/%d/%s", NexBoxCore.getUserId(), packageName), profilesCurDir.getAbsolutePath());
            rule.put(String.format("/data/misc/profiles/ref/%d/%s", NexBoxCore.getUserId(), packageName), profilesRefDir.getAbsolutePath());

            if (NexBoxCore.getContext().getExternalCacheDir() != null && context.getExternalCacheDir() != null) {
                File external = BEnvironment.getExternalUserDir(NexBoxCore.getUserId());
                File sharedMedia = com.nexbox.core.media.NexBoxMediaStore.getSharedMediaRoot();
                for (String alias : new String[]{"/sdcard", String.format("/storage/emulated/%d", systemUserId), "/storage/self/primary"}) {
                    for (String directory : new String[]{"DCIM", "Pictures", "Movies", "Download"}) {
                        String from = alias + "/" + directory;
                        String to = new File(sharedMedia, directory).getAbsolutePath();
                        mSharedMediaRedirects.put(from, to);
                        // Native relocation checks insertion order, so register these
                        // before the broad per-user storage rule.
                        rule.put(from, to);
                    }
                }
                rule.put("/sdcard", external.getAbsolutePath());
                rule.put(String.format("/storage/emulated/%d", systemUserId), external.getAbsolutePath());
                rule.put("/storage/self/primary", external.getAbsolutePath());
            }
            if (NexBoxCore.get().isHideRoot()) {
                hideRoot(rule);
            }
            proc(rule);
        } catch (Exception e) {
            Slog.e("IOCore", "Container operation failed", e);
        }
        for (String key : rule.keySet()) {
            get().addRedirect(key, rule.get(key));
        }
        for (String s : blackRule) {
            get().addBlackRedirect(s);
        }
        NativeCore.enableIO();
    }

    private static boolean inside(String path, File root) {
        return root != null && (path.equals(root.getAbsolutePath())
                || path.startsWith(root.getAbsolutePath() + File.separator));
    }

    private String relocateHistoricalPath(String path) {
        for (Map.Entry<String, String> entry : mHistoricalRoots.entrySet()) {
            String oldRoot = entry.getKey();
            if (path.equals(oldRoot) || path.startsWith(oldRoot + File.separator)) {
                return entry.getValue() + path.substring(oldRoot.length());
            }
        }
        return path;
    }

    private void hideRoot(Map<String, String> rule) {
        rule.put("/system/app/Superuser.apk", "/system/app/Superuser.apk-fake");
        rule.put("/sbin/su", "/sbin/su-fake");
        rule.put("/system/bin/su", "/system/bin/su-fake");
        rule.put("/system/xbin/su", "/system/xbin/su-fake");
        rule.put("/data/local/xbin/su", "/data/local/xbin/su-fake");
        rule.put("/data/local/bin/su", "/data/local/bin/su-fake");
        rule.put("/system/sd/xbin/su", "/system/sd/xbin/su-fake");
        rule.put("/system/bin/failsafe/su", "/system/bin/failsafe/su-fake");
        rule.put("/data/local/su", "/data/local/su-fake");
        rule.put("/su/bin/su", "/su/bin/su-fake");
    }

    private void proc(Map<String, String> rule) {
        int appPid = NexBoxCore.getAppPid();
        int pid = Process.myPid();
        String selfProc = "/proc/self/";
        String proc = "/proc/" + pid + "/";

        String cmdline = new File(BEnvironment.getProcDir(appPid), "cmdline").getAbsolutePath();
        rule.put(proc + "cmdline", cmdline);
        rule.put(selfProc + "cmdline", cmdline);
    }
}
