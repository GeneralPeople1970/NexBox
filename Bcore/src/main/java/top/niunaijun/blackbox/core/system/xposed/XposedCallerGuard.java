package top.niunaijun.blackbox.core.system.xposed;

import android.os.Binder;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ProcessRecord;

public final class XposedCallerGuard {
    private XposedCallerGuard() {}

    /** UID alone is not a boundary: all virtual processes use the host's Linux UID. */
    public static void enforceHostManager() {
        int pid = Binder.getCallingPid();
        ProcessRecord guest = BProcessManagerService.get().findProcessByPid(pid);
        if (!XposedAccessPolicy.canManage(Binder.getCallingUid(), BlackBoxCore.getHostUid(),
                processName(pid), BlackBoxCore.getHostPkg(), guest != null)) {
            throw new SecurityException("Only the NexBox main process can manage Xposed modules");
        }
    }

    public static ProcessRecord requireGuest() {
        int pid = Binder.getCallingPid();
        ProcessRecord record = BProcessManagerService.get().findProcessByPid(pid);
        if (record == null || record.pid != pid
                || !XposedAccessPolicy.canReadGuest(Binder.getCallingUid(), BlackBoxCore.getHostUid(),
                record.userId, record.getPackageName(), BlackBoxCore.getHostPkg())) {
            throw new SecurityException("An initialized virtual app process is required");
        }
        return record;
    }

    private static String processName(int pid) {
        if (pid <= 0) return null;
        try (FileInputStream input = new FileInputStream("/proc/" + pid + "/cmdline")) {
            byte[] bytes = new byte[512];
            int count = input.read(bytes);
            int end = 0;
            while (end < count && bytes[end] != 0) end++;
            return end == 0 ? null : new String(bytes, 0, end, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}
