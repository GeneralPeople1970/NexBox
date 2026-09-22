package top.niunaijun.blackbox.core.system.xposed;

/** Pure policy, separated from Binder/procfs so the privilege boundary can be unit tested. */
public final class XposedAccessPolicy {
    private XposedAccessPolicy() {}

    public static boolean canManage(int callingUid, int hostUid, String processName,
                                    String hostPackage, boolean registeredGuest) {
        return !registeredGuest && callingUid == hostUid && hostPackage != null
                && hostPackage.equals(processName);
    }

    public static boolean canReadGuest(int callingUid, int hostUid, int userId,
                                      String packageName, String hostPackage) {
        return callingUid == hostUid && userId >= 0 && XposedConfigState.isPackage(packageName)
                && !packageName.equals(hostPackage);
    }
}
