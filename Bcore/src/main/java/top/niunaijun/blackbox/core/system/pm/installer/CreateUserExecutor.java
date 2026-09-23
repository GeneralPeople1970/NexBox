package top.niunaijun.blackbox.core.system.pm.installer;

import top.niunaijun.blackbox.utils.Slog;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.env.UserDataFiles;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;


public class CreateUserExecutor implements Executor {

    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        String packageName = ps.pkg.packageName;
        try {
            UserDataFiles.deleteTree(BEnvironment.getDataLibDir(packageName, userId));
            UserDataFiles.createDirectory(BEnvironment.getDataDir(packageName, userId));
            UserDataFiles.createDirectory(BEnvironment.getDataCacheDir(packageName, userId));
            UserDataFiles.createDirectory(BEnvironment.getDataFilesDir(packageName, userId));
            UserDataFiles.createDirectory(BEnvironment.getDataDatabasesDir(packageName, userId));
            UserDataFiles.createDirectory(BEnvironment.getDeDataDir(packageName, userId));
            return 0;
        } catch (Exception failure) {
            Slog.e("CreateUserExecutor", "Container operation failed", failure);
            return -1;
        }
    }
}
