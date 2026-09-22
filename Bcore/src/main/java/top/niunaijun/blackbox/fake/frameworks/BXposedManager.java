package top.niunaijun.blackbox.fake.frameworks;

import android.os.RemoteException;

import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.core.system.ServiceManager;
import top.niunaijun.blackbox.core.system.xposed.IBXposedManagerService;
import top.niunaijun.blackbox.entity.pm.InstalledModule;
import top.niunaijun.blackbox.entity.pm.ModuleLoadState;
import top.niunaijun.blackbox.entity.pm.XposedRuntimeStatus;
import top.niunaijun.blackbox.utils.Slog;

public final class BXposedManager extends BlackManager<IBXposedManagerService> {
    private static final BXposedManager INSTANCE = new BXposedManager();
    public static BXposedManager get() { return INSTANCE; }
    @Override protected String getServiceName() { return ServiceManager.XPOSED_MANAGER; }

    private IBXposedManagerService requireService() throws RemoteException {
        IBXposedManagerService service = getService();
        if (service == null) throw new RemoteException("Xposed configuration service is unavailable");
        return service;
    }

    public List<InstalledModule> getInstalledModules(int userId) {
        try { return requireService().getInstalledModules(userId); }
        catch (RemoteException | RuntimeException e) { failure(e); return new ArrayList<>(); }
    }

    public boolean setModuleConfig(int userId, String modulePackage, boolean enabled, List<String> scope) {
        try { return requireService().setModuleConfig(userId, modulePackage, enabled, scope); }
        catch (RemoteException | RuntimeException e) { failure(e); return false; }
    }

    public List<String> getPendingLegacySelections() {
        try { return requireService().getPendingLegacySelections(); }
        catch (RemoteException | RuntimeException e) { failure(e); return new ArrayList<>(); }
    }

    public XposedRuntimeStatus getRuntimeStatus() {
        try { return requireService().getRuntimeStatus(); }
        catch (RemoteException | RuntimeException e) {
            failure(e);
            XposedRuntimeStatus result = new XposedRuntimeStatus();
            result.available = false;
            result.state = "service_unavailable";
            result.message = "Xposed configuration service unavailable: " + e.getMessage();
            result.backend = "LSPlant";
            result.apiVersion = top.niunaijun.blackbox.xposed.ModuleMetadata.MODERN_API;
            return result;
        }
    }

    public List<ModuleLoadState> getModuleStates(int userId) {
        try { return requireService().getModuleStates(userId); }
        catch (RemoteException | RuntimeException e) { failure(e); return new ArrayList<>(); }
    }

    public List<InstalledModule> getModulesForCurrentProcess() {
        try { return requireService().getModulesForCurrentProcess(); }
        catch (RemoteException | RuntimeException e) { failure(e); return new ArrayList<>(); }
    }

    public void reportModuleLoad(String modulePackage, boolean loaded, String detail) {
        try { requireService().reportModuleLoad(modulePackage, loaded, detail); }
        catch (RemoteException | RuntimeException e) { failure(e); }
    }

    private static void failure(Exception e) { Slog.w("BXposedManager", e.toString()); }
}
