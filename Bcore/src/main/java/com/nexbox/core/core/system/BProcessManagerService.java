package com.nexbox.core.core.system;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.IBActivityThread;
import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.core.system.notification.BNotificationManagerService;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.xposed.BXposedManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.media.NexBoxMediaContract;
import com.nexbox.core.proxy.ProxyManifest;
import com.nexbox.core.utils.BzFileUtils;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.ApplicationThreadCompat;
import com.nexbox.core.utils.compat.BundleCompat;
import com.nexbox.core.utils.provider.ProviderCall;


public class BProcessManagerService implements ISystemService {
    public static final String TAG = "BProcessManager";

    public static BProcessManagerService sBProcessManagerService = new BProcessManagerService();
    private final Map<Integer, Map<String, ProcessRecord>> mProcessMap = new HashMap<>();
    private final List<ProcessRecord> mPidsSelfLocked = new ArrayList<>();
    private final Object mProcessLock = new Object();

    public static BProcessManagerService get() {
        return sBProcessManagerService;
    }

    public ProcessRecord startProcessLocked(String packageName, String processName, int userId, int bpid, int callingPid) {
        // A start using a pre-deletion ApplicationInfo must not race past killUser and
        // recreate files/process state for a profile whose lifetime has just ended.
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            return startProcessInLifecycle(packageName, processName, userId, bpid, callingPid);
        }
    }

    private ProcessRecord startProcessInLifecycle(String packageName, String processName, int userId, int bpid, int callingPid) {
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        if (user == null || user.createTime <= 0L) {
            Slog.w(TAG, "stage=startProcessRejected reason=user_generation_unavailable userId=" + userId);
            return null;
        }
        ApplicationInfo info = BPackageManagerService.get().getApplicationInfo(packageName, 0, userId);
        if (info == null) {
            Slog.w(TAG, "stage=startProcessRejected reason=package_unavailable package=" + packageName + " userId=" + userId);
            return null;
        }
        ProcessRecord app;
        int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
        synchronized (mProcessLock) {
            Map<String, ProcessRecord> bProcess = mProcessMap.get(buid);

            if (bProcess == null) {
                bProcess = new HashMap<>();
            }
            if (bpid == -1) {
                app = bProcess.get(processName);
                if (app != null) {
                    if (app.userGeneration != user.createTime) {
                        Slog.w(TAG, "stage=startProcessRejected reason=stale_user_generation userId=" + userId);
                        return null;
                    }
                    if (app.initLock != null) {
                        app.initLock.block();
                    }
                    if (app.bActivityThread != null) {
                        Slog.d(TAG, "stage=reuseProcess package=" + packageName + " process=" + processName + " userId=" + userId + " pid=" + app.pid);
                        return app;
                    }
                }
                bpid = getUsingBPidL();
                Slog.d(TAG, "init bUid = " + buid + ", bPid = " + bpid);
            }
            if (bpid == -1) {
                Slog.e(TAG, "stage=startProcessRejected reason=no_free_slot package=" + packageName + " userId=" + userId);
                throw new RuntimeException("No processes available");
            }
            app = new ProcessRecord(info, processName, user.createTime);
            app.uid = Process.myUid();
            app.bpid = bpid;
            app.buid = BPackageManagerService.get().getAppId(packageName);
            app.callingBUid = getBUidByPidOrPackageName(callingPid, packageName);
            app.userId = userId;

            bProcess.put(processName, app);
            mPidsSelfLocked.add(app);

            synchronized (mProcessMap) {
                mProcessMap.put(buid, bProcess);
            }
            if (!initAppProcessL(app)) {
                
                bProcess.remove(processName);
                mPidsSelfLocked.remove(app);
                app = null;
            } else {
                app.pid = getPid(NexBoxCore.getContext(), ProxyManifest.getProcessName(app.bpid));
                Slog.i(TAG, "stage=processReady package=" + packageName + " process=" + processName + " userId=" + userId + " pid=" + app.pid + " slot=" + app.bpid);
            }
        }
        return app;
    }

    private int getUsingBPidL() {
        ActivityManager manager = (ActivityManager) NexBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> runningAppProcesses = manager.getRunningAppProcesses();
        Set<Integer> usingPs = new HashSet<>();
        for (ActivityManager.RunningAppProcessInfo runningAppProcess : runningAppProcesses) {
            int i = parseBPid(runningAppProcess.processName);
            usingPs.add(i);
        }
        for (int i = 0; i < ProxyManifest.FREE_COUNT; i++) {
            if (usingPs.contains(i)) {
                continue;
            }
            return i;
        }
        return -1;
    }

    public void restartAppProcess(String packageName, String processName, int userId) {
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            synchronized (mProcessLock) {
                int callingPid = Binder.getCallingPid();
                ProcessRecord app = findProcessByPid(callingPid);
                if (app == null) {
                    String stubProcessName = getProcessName(NexBoxCore.getContext(), callingPid);
                    int bpid = parseBPid(stubProcessName);
                    startProcessInLifecycle(packageName, processName, userId, bpid, callingPid);
                }
            }
        }
    }

    private int parseBPid(String stubProcessName) {
        String prefix;
        if (stubProcessName == null) {
            return -1;
        } else {
            prefix = NexBoxCore.getHostPkg() + ":p";
        }
        if (stubProcessName.startsWith(prefix)) {
            try {
                return Integer.parseInt(stubProcessName.substring(prefix.length()));
            } catch (NumberFormatException e) {
                
            }
        }
        return -1;
    }

    private boolean initAppProcessL(ProcessRecord record) {
        Slog.d(TAG, "initProcess: " + record.processName);
        AppConfig appConfig = record.getClientConfig();
        Bundle bundle = new Bundle();
        bundle.putParcelable(AppConfig.KEY, appConfig);
        Bundle init = ProviderCall.callSafely(record.getProviderAuthority(), "_Black_|_init_process_", null, bundle);
        IBinder appThread = BundleCompat.getBinder(init, "_Black_|_client_");
        if (appThread == null || !appThread.isBinderAlive()) {
            Slog.e(TAG, "stage=initProcessFailed reason=missing_or_dead_client package=" + record.info.packageName + " userId=" + record.userId + " slot=" + record.bpid);
            return false;
        }
        attachClientL(record, appThread);

        createProc(record);
        return true;
    }

    private void attachClientL(final ProcessRecord app, final IBinder appThread) {
        IBActivityThread activityThread = IBActivityThread.Stub.asInterface(appThread);
        if (activityThread == null) {
            app.kill();
            return;
        }
        try {
            appThread.linkToDeath(new IBinder.DeathRecipient() {
                @Override
                public void binderDied() {
                    Slog.d(TAG, "App Died: " + app.processName);
                    appThread.unlinkToDeath(this, 0);
                    onProcessDie(app);
                }
            }, 0);
        } catch (RemoteException e) {
            Slog.e("BProcessManagerService", "Container operation failed", e);
        }
        app.bActivityThread = activityThread;
        try {
            app.appThread = ApplicationThreadCompat.asInterface(activityThread.getActivityThread());
        } catch (RemoteException e) {
            Slog.e("BProcessManagerService", "Container operation failed", e);
        }
        app.initLock.open();
    }

    public void onProcessDie(ProcessRecord record) {
        synchronized (mProcessLock) {
            record.kill();
            boolean current;
            synchronized (mProcessMap) {
                current = removeIfCurrent(mProcessMap, processKey(record), record.processName, record);
            }
            mPidsSelfLocked.remove(record);

            removeProc(record);
            BXposedManagerService.get().onProcessDied(record.pid);
            // A late callback for a removed record must not clear its replacement's state.
            if (current) BNotificationManagerService.get().deletePackageNotification(record.getPackageName(), record.userId);
        }
    }

    private static int processKey(ProcessRecord record) {
        return BUserHandle.getUid(record.userId, BUserHandle.getAppId(record.buid));
    }

    static <T> boolean removeIfCurrent(Map<Integer, Map<String, T>> records, int uid, String processName, T expected) {
        Map<String, T> processes = records.get(uid);
        if (processes == null || processes.get(processName) != expected) return false;
        processes.remove(processName);
        if (processes.isEmpty()) records.remove(uid);
        return true;
    }

    public ProcessRecord findProcessRecord(String packageName, String processName, int userId) {
        synchronized (mProcessMap) {
            int appId = BPackageManagerService.get().getAppId(packageName);
            int buid = BUserHandle.getUid(userId, appId);
            Map<String, ProcessRecord> processRecordMap = mProcessMap.get(buid);
            if (processRecordMap == null)
                return null;
            return processRecordMap.get(processName);
        }
    }

    public void killAllByPackageName(String packageName) {
        synchronized (mProcessLock) {
            synchronized (mPidsSelfLocked) {
                List<ProcessRecord> tmp = new ArrayList<>(mPidsSelfLocked);
                int appId = BPackageManagerService.get().getAppId(packageName);
                for (ProcessRecord processRecord : mPidsSelfLocked) {
                    int appId1 = BUserHandle.getAppId(processRecord.buid);
                    if (appId == appId1) {
                        mProcessMap.remove(processRecord.buid);
                        tmp.remove(processRecord);
                        processRecord.kill();
                    }
                }
                mPidsSelfLocked.clear();
                mPidsSelfLocked.addAll(tmp);
            }
        }
    }

    public void killUser(int userId) {
        synchronized (mProcessLock) {
            for (ProcessRecord record : new ArrayList<>(mPidsSelfLocked)) {
                if (record.userId != userId) continue;
                record.kill();
                mPidsSelfLocked.remove(record);
                synchronized (mProcessMap) {
                    removeIfCurrent(mProcessMap, processKey(record), record.processName, record);
                }
            }
        }
    }

    public void killPackageAsUser(String packageName, int userId) {
        synchronized (mProcessLock) {
            int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
            Map<String, ProcessRecord> process = mProcessMap.get(buid);
            if (process == null)
                return;
            for (ProcessRecord value : process.values()) {
                value.kill();
                mPidsSelfLocked.remove(value);
            }
            mProcessMap.remove(buid);
        }
    }

    public List<ProcessRecord> getPackageProcessAsUser(String packageName, int userId) {
        synchronized (mProcessMap) {
            int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
            Map<String, ProcessRecord> process = mProcessMap.get(buid);
            if (process == null)
                return new ArrayList<>();
            return new ArrayList<>(process.values());
        }
    }

    public int getBUidByPidOrPackageName(int pid, String packageName) {
        ProcessRecord callingProcess = findProcessByPid(pid);
        if (callingProcess == null) {
            return BPackageManagerService.get().getAppId(packageName);
        }
        return BUserHandle.getAppId(callingProcess.buid);
    }

    public int getUserIdByCallingPid(int callingPid) {
        ProcessRecord callingProcess = findProcessByPid(callingPid);
        if (callingProcess == null) {
            return 0;
        }
        return callingProcess.userId;
    }

    public ProcessRecord findProcessByPid(int pid) {
        synchronized (mPidsSelfLocked) {
            for (ProcessRecord processRecord : mPidsSelfLocked) {
                if (processRecord.pid == pid)
                    return processRecord;
            }
            return null;
        }
    }

    /**
     * Only the real host main process may forward a captured Binder pid. Guests share our UID,
     * so UID equality alone must never authorize an arbitrary "creator pid" assertion.
     */
    public Bundle resolveMediaCreationOwner(int callerPid) {
        final int hostUid = NexBoxCore.getHostUid();
        final int requesterPid = Binder.getCallingPid();
        if (Binder.getCallingUid() != hostUid || requesterPid <= 0 || callerPid <= 0) {
            throw new SecurityException("Media owner lookup requires the host provider");
        }
        ActivityManager manager = (ActivityManager) NexBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> running = manager == null ? null : manager.getRunningAppProcesses();
        if (running == null) throw new IllegalStateException("Media creator process list unavailable");
        boolean hostMainRequester = false;
        ActivityManager.RunningAppProcessInfo writer = null;
        for (ActivityManager.RunningAppProcessInfo process : running) {
            if (process == null) continue;
            if (process.pid == requesterPid && process.uid == hostUid
                    && NexBoxCore.getHostPkg().equals(process.processName)) hostMainRequester = true;
            if (process.pid == callerPid && process.uid == hostUid) writer = process;
        }
        if (!hostMainRequester) throw new SecurityException("Only the host main media gateway may resolve a creator");
        if (writer == null) return null;

        // Match the same lock order as process creation and profile deletion. No application
        // Binder call or media I/O happens while these registry locks are held.
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            synchronized (mProcessLock) {
                for (ProcessRecord record : mPidsSelfLocked) {
                    if (record.pid != callerPid || record.uid != hostUid || record.userId < 0
                            || record.userGeneration <= 0L || record.info == null
                            || record.info.packageName == null || record.info.packageName.isEmpty()
                            || record.bpid < 0 || record.bpid >= ProxyManifest.FREE_COUNT
                            || !ProxyManifest.getProcessName(record.bpid).equals(writer.processName)
                            || record.bActivityThread == null || !record.bActivityThread.asBinder().isBinderAlive()) continue;
                    synchronized (mProcessMap) {
                        Map<String, ProcessRecord> processes = mProcessMap.get(processKey(record));
                        if (processes == null || processes.get(record.processName) != record) return null;
                    }
                    BUserInfo currentUser = BUserManagerService.get().getUserInfo(record.userId);
                    if (currentUser == null || currentUser.createTime != record.userGeneration) return null;
                    ApplicationInfo installed = BPackageManagerService.get()
                            .getApplicationInfo(record.info.packageName, 0, record.userId);
                    if (installed == null || !record.info.packageName.equals(installed.packageName)
                            || installed.uid != record.info.uid
                            || BUserHandle.getAppId(record.buid) != BUserHandle.getAppId(installed.uid)) return null;
                    Bundle result = new Bundle();
                    result.putString(NexBoxMediaContract.COL_OWNER_PACKAGE_NAME, installed.packageName);
                    result.putInt(NexBoxMediaContract.COL_OWNER_USER_ID, record.userId);
                    result.putLong(NexBoxMediaContract.COL_OWNER_USER_GENERATION, record.userGeneration);
                    return result;
                }
                return null;
            }
        }
    }

    private static String getProcessName(Context context, int pid) {
        String processName = null;
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningAppProcessInfo info : am.getRunningAppProcesses()) {
            if (info.pid == pid) {
                processName = info.processName;
                break;
            }
        }
        if (processName == null) {
            throw new RuntimeException("processName = null");
        }
        return processName;
    }

    public static int getPid(Context context, String processName) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> runningAppProcesses = manager.getRunningAppProcesses();
            for (ActivityManager.RunningAppProcessInfo runningAppProcess : runningAppProcesses) {
                if (runningAppProcess.processName.equals(processName)) {
                    return runningAppProcess.pid;
                }
            }
        } catch (Throwable e) {
            Slog.e("BProcessManagerService", "Container operation failed", e);
        }
        return -1;
    }

    private static void createProc(ProcessRecord record) {
        File cmdline = new File(BEnvironment.getProcDir(record.bpid), "cmdline");
        try {
            BzFileUtils.writeToFile(record.processName.getBytes(), cmdline);
        } catch (IOException ignored) {
        }
    }

    private static void removeProc(ProcessRecord record) {
        BzFileUtils.deleteDir(BEnvironment.getProcDir(record.bpid));
    }

    @Override
    public void systemReady() {
        BzFileUtils.deleteDir(BEnvironment.getProcDir());
    }
}
