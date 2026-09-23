package top.niunaijun.blackbox.core.system.pm.installer;

import top.niunaijun.blackbox.utils.Slog;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.env.UserDataFiles;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;


public class RemoveUserExecutor implements Executor {

    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        String packageName = ps.pkg.packageName;
        
        try {
            UserDataFiles.deleteTree(BEnvironment.getDataDir(packageName, userId));
            UserDataFiles.deleteTree(BEnvironment.getDeDataDir(packageName, userId));
            UserDataFiles.deleteTree(BEnvironment.getExternalDataDir(packageName, userId));
            UserDataFiles.deleteTree(BEnvironment.getExternalObbDir(packageName, userId));
            return 0;
        } catch (Exception failure) {
            Slog.e("RemoveUserExecutor", "Container operation failed", failure);
            return -1;
        }
    }
}
