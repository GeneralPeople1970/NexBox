package top.niunaijun.blackbox.core.system.xposed;

import top.niunaijun.blackbox.entity.pm.InstalledModule;
import top.niunaijun.blackbox.entity.pm.ModuleLoadState;
import top.niunaijun.blackbox.entity.pm.XposedRuntimeStatus;

interface IBXposedManagerService {
    List<InstalledModule> getInstalledModules(int userId);
    boolean setModuleConfig(int userId, String modulePackage, boolean enabled, in List<String> scope);
    List<String> getPendingLegacySelections();
    XposedRuntimeStatus getRuntimeStatus();
    List<ModuleLoadState> getModuleStates(int userId);

    // Both methods derive guest identity from the Binder caller, never from input arguments.
    List<InstalledModule> getModulesForCurrentProcess();
    void reportModuleLoad(String modulePackage, boolean loaded, String detail);
}
