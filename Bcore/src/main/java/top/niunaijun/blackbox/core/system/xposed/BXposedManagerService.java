package top.niunaijun.blackbox.core.system.xposed;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.pm.PackageMonitor;
import top.niunaijun.blackbox.core.system.user.BUserManagerService;
import top.niunaijun.blackbox.entity.pm.InstalledModule;
import top.niunaijun.blackbox.entity.pm.ModuleLoadState;
import top.niunaijun.blackbox.entity.pm.XposedRuntimeStatus;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.xposed.RuntimeCapabilities;

/** The server is the only owner of persistent module selections. Guest processes only read. */
public final class BXposedManagerService extends IBXposedManagerService.Stub implements ISystemService {
    private static final String TAG = "BXposedManager";
    private static final int MAX_REPORTS = 512;
    private static final int MAX_DETAIL = 2048;

    private static final class Holder {
        static final BXposedManagerService INSTANCE = new BXposedManagerService();
    }

    public static BXposedManagerService get() { return Holder.INSTANCE; }

    private final XposedConfigStore store = new XposedConfigStore(
            new AtomicXposedConfigStorage(BEnvironment.getXPStateConf()));
    private final Object reportLock = new Object();
    private final LinkedHashMap<String, ModuleLoadState> reports = new LinkedHashMap<>();
    private final Map<Integer, Map<String, IssuedModuleState>> issuedModules = new HashMap<>();
    private volatile boolean ready;

    private BXposedManagerService() {}

    @Override public synchronized void systemReady() {
        if (ready) return;
        store.load();
        if (!store.snapshot().legacyMigrated && store.error() == null) {
            TreeSet<String> legacy = new TreeSet<>();
            File oldFile = BEnvironment.getXPModuleConf();
            try {
                if (oldFile.isFile() && oldFile.length() <= XposedConfigState.MAX_BYTES) {
                    legacy.addAll(XposedConfigState.parseLegacy(new String(Files.readAllBytes(oldFile.toPath()), StandardCharsets.UTF_8)));
                }
                Set<String> oldPrefs = BlackBoxCore.getContext()
                        .getSharedPreferences("xp_modules", Context.MODE_PRIVATE)
                        .getStringSet("enabled", Collections.emptySet());
                if (oldPrefs != null) for (String name : oldPrefs) if (XposedConfigState.isPackage(name)) legacy.add(name);
                if (!store.migrateLegacy(legacy)) Slog.w(TAG, store.error());
            } catch (IOException | RuntimeException e) {
                // Leave migration unfinished, so a later launch can retry. Nothing is auto-enabled.
                Slog.w(TAG, "Cannot read legacy Xposed selections: " + e.getMessage(), e);
            }
        }
        BPackageManagerService.get().addPackageMonitor(new PackageMonitor() {
            @Override public void onPackageUninstalled(String packageName, boolean isRemove, int userId) {
                if (!XposedConfigState.isPackage(packageName)) return;
                boolean allUsers = isRemove || userId < 0;
                if (!store.removePackage(userId, packageName, allUsers)) Slog.w(TAG, store.error());
                markRestartRequired(packageName, allUsers ? -1 : userId, true);
            }

            @Override public void onPackageInstalled(String packageName, int userId) {
                // APKs are shared across virtual users; replacing one can affect every scope.
                markRestartRequired(packageName, -1, false);
            }
        });
        ready = true;
    }

    private void ensureReady() { if (!ready) systemReady(); }

    @Override public List<InstalledModule> getInstalledModules(int userId) {
        XposedCallerGuard.enforceHostManager();
        XposedConfigState.requireUser(userId);
        ensureReady();
        XposedConfigState state = store.snapshot();
        Map<String, XposedConfigState.ModuleConfig> selected = state.modules(userId);
        ArrayList<InstalledModule> result = new ArrayList<>();
        for (PackageInfo info : BPackageManagerService.get().getInstalledPackageSnapshots(userId)) {
            if (!XposedModuleInspector.isCandidate(info) && !selected.containsKey(info.packageName)) continue;
            InstalledModule module = XposedModuleInspector.inspect(info, userId);
            applySelection(module, selected.get(module.packageName), state);
            result.add(module);
        }
        result.sort(Comparator.comparing(module -> module.packageName));
        return result;
    }

    @Override public boolean setModuleConfig(int userId, String modulePackage, boolean enabled, List<String> scope) {
        XposedCallerGuard.enforceHostManager();
        ensureReady();
        try {
            XposedConfigState.requireUser(userId);
            XposedConfigState.requirePackage(modulePackage);
            if (!BUserManagerService.get().exists(userId) || BlackBoxCore.getHostPkg().equals(modulePackage)) return false;
            if (scope == null || scope.size() > 1000) return false;
            if (enabled && scope.isEmpty()) return false;
            PackageInfo info = BPackageManagerService.get().getInstalledPackageSnapshot(modulePackage, userId);
            if (info == null) return false;
            InstalledModule module = XposedModuleInspector.inspect(info, userId);
            if (enabled && !module.supported) return false;
            TreeSet<String> targets = new TreeSet<>();
            for (String target : scope) {
                XposedConfigState.requirePackage(target);
                // An update may narrow staticScope. Always allow users to turn an old config off.
                if (enabled && module.staticScope && !module.recommendedScope.contains(target)) return false;
                if (BlackBoxCore.getHostPkg().equals(target)
                        || BPackageManagerService.get().getInstalledPackageSnapshot(target, userId) == null) return false;
                targets.add(target);
            }
            // Never hold the configuration/report lock while calling PMS. Package callbacks run under its lock.
            boolean saved = store.setModule(userId, modulePackage, enabled, targets);
            if (saved) markRestartRequired(modulePackage, userId, false);
            else Slog.w(TAG, store.error());
            return saved;
        } catch (IllegalArgumentException e) {
            Slog.w(TAG, "Invalid Xposed module selection: " + e.getMessage(), e);
            return false;
        }
    }

    @Override public List<String> getPendingLegacySelections() {
        XposedCallerGuard.enforceHostManager();
        ensureReady();
        return new ArrayList<>(store.snapshot().pendingLegacy);
    }

    @Override public XposedRuntimeStatus getRuntimeStatus() {
        XposedCallerGuard.enforceHostManager();
        ensureReady();
        XposedRuntimeStatus result = new XposedRuntimeStatus();
        result.backend = "LSPlant";
        result.apiVersion = XposedModuleInspector.API_VERSION;
        result.configRevision = store.snapshot().revision;
        result.available = RuntimeCapabilities.supportsAndroid(Build.VERSION.SDK_INT)
                && RuntimeCapabilities.supportsDeviceAbi(Build.SUPPORTED_ABIS) && store.error() == null;
        if (store.error() != null) {
            result.state = "configuration_error";
            result.message = store.error();
        } else if (!RuntimeCapabilities.supportsAndroid(Build.VERSION.SDK_INT)) {
            result.state = "unsupported_android";
            result.message = "This runtime accepts Android API 31–37 only.";
        } else if (!RuntimeCapabilities.supportsDeviceAbi(Build.SUPPORTED_ABIS)) {
            result.state = "unsupported_abi";
            result.message = "Native ARM is required for ART hooks. An x86 emulator with ARM translation cannot hook its x86 ART runtime.";
        } else {
            result.state = "available_unverified";
            result.message = "Legacy API 93 / libxposed API 101–102 Java hooks in scoped guest apps. No system/resource hooks, privileged remote service or hot reload. Changes require restarting target apps; per-process reports show load attempts.";
        }
        return result;
    }

    @Override public List<InstalledModule> getModulesForCurrentProcess() {
        ProcessRecord process = XposedCallerGuard.requireGuest();
        ensureReady();
        if (store.error() != null) {
            Slog.w(TAG, "Skipping modules because configuration is unavailable: " + store.error());
            return Collections.emptyList();
        }
        XposedConfigState state = store.snapshot();
        ArrayList<InstalledModule> result = new ArrayList<>();
        Map<String, IssuedModuleState> issued = new HashMap<>();
        for (Map.Entry<String, XposedConfigState.ModuleConfig> entry : state.modules(process.userId).entrySet()) {
            if (!entry.getValue().enabled || !entry.getValue().scope.contains(process.getPackageName())) continue;
            PackageInfo info = BPackageManagerService.get().getInstalledPackageSnapshot(entry.getKey(), process.userId);
            if (info == null) continue; // No user-0 or host fallback, even during uninstall races.
            InstalledModule module = XposedModuleInspector.inspect(info, process.userId);
            if (module.staticScope && !module.recommendedScope.contains(process.getPackageName())) continue;
            applySelection(module, entry.getValue(), state);
            result.add(module);
            issued.put(module.packageName, new IssuedModuleState(process.userId, module.packageName,
                    process.getPackageName(), entry.getValue()));
        }
        synchronized (reportLock) { issuedModules.put(process.pid, issued); }
        return result;
    }

    @Override public void reportModuleLoad(String modulePackage, boolean loaded, String detail) {
        ProcessRecord process = XposedCallerGuard.requireGuest();
        ensureReady();
        XposedConfigState current = store.snapshot();
        synchronized (reportLock) {
            Map<String, IssuedModuleState> issued = issuedModules.get(process.pid);
            IssuedModuleState issuedState = issued == null ? null : issued.get(modulePackage);
            if (issuedState == null) throw new SecurityException("Module was not selected for this guest process");
            ModuleLoadState report = new ModuleLoadState();
            report.userId = process.userId;
            report.pid = process.pid;
            report.targetPackage = process.getPackageName();
            report.processName = process.processName;
            report.modulePackage = modulePackage;
            report.loaded = loaded;
            report.detail = detail == null ? "" : detail.substring(0, Math.min(detail.length(), MAX_DETAIL));
            report.timestamp = System.currentTimeMillis();
            report.processAlive = true;
            report.restartRequired = issuedState.requiresRestart(current);
            String key = process.pid + ":" + modulePackage;
            reports.remove(key);
            reports.put(key, report);
            while (reports.size() > MAX_REPORTS) reports.remove(reports.keySet().iterator().next());
            String diagnostic = "action=moduleLoad module=" + modulePackage + " target=" + report.targetPackage
                    + " userId=" + report.userId + " pid=" + report.pid + " process=" + report.processName
                    + " loaded=" + loaded + " restartRequired=" + report.restartRequired + " detail=" + report.detail;
            if (loaded) Slog.i(TAG, diagnostic); else Slog.e(TAG, diagnostic);
        }
    }

    @Override public List<ModuleLoadState> getModuleStates(int userId) {
        XposedCallerGuard.enforceHostManager();
        XposedConfigState.requireUser(userId);
        ensureReady();
        ArrayList<ModuleLoadState> result = new ArrayList<>();
        synchronized (reportLock) {
            for (ModuleLoadState state : reports.values()) if (state.userId == userId) result.add(new ModuleLoadState(state));
        }
        for (ModuleLoadState state : result) {
            ProcessRecord record = BProcessManagerService.get().findProcessByPid(state.pid);
            state.processAlive = state.processAlive && record != null && record.userId == userId
                    && state.targetPackage.equals(record.getPackageName()) && state.processName.equals(record.processName);
        }
        result.sort((a, b) -> Long.compare(b.timestamp, a.timestamp));
        return result;
    }

    /** Local server lifecycle hooks; never exposed as Binder mutations. */
    public void onProcessDied(int pid) {
        synchronized (reportLock) {
            issuedModules.remove(pid);
            for (ModuleLoadState report : reports.values()) if (report.pid == pid) report.processAlive = false;
        }
    }

    public void onUserDeleted(int userId) {
        if (!ready || userId < 0) return;
        if (!store.removeUser(userId)) throw new IllegalStateException(store.error());
        synchronized (reportLock) { reports.entrySet().removeIf(entry -> entry.getValue().userId == userId); }
    }

    private void markRestartRequired(String packageName, int userId, boolean includeTarget) {
        synchronized (reportLock) {
            // Also invalidate an in-progress load that has not produced its first report yet.
            for (Map<String, IssuedModuleState> issued : issuedModules.values())
                for (IssuedModuleState module : issued.values()) module.invalidate(packageName, userId, includeTarget);
            for (ModuleLoadState report : reports.values()) {
                if ((userId < 0 || report.userId == userId)
                        && (packageName.equals(report.modulePackage)
                        || (includeTarget && packageName.equals(report.targetPackage)))) report.restartRequired = true;
            }
        }
    }

    private static void applySelection(InstalledModule module, XposedConfigState.ModuleConfig config, XposedConfigState state) {
        if (config != null) {
            module.enabled = config.enabled;
            module.scope.addAll(config.scope);
        }
        module.pendingLegacySelection = state.pendingLegacy.contains(module.packageName);
    }
}
