package com.nexbox.core.core.system;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.IBActivityThread;
import com.nexbox.core.core.GmsCompat;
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
    private final GmsProcessRestartPolicy mGoogleRestarts = new GmsProcessRestartPolicy();
    // Published only once PID and client are known. UID reads must not wait on mProcessLock:
    // process startup holds it while making synchronous calls into the guest being started.
    private final Map<Integer, ProcessRecord> mLiveIdentityProcesses = new ConcurrentHashMap<>();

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
            boolean google = GmsCompat.isCorePackage(packageName);
            GmsProcessRestartPolicy.Key restartKey = new GmsProcessRestartPolicy.Key(
                    packageName, processName, userId, user.createTime);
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
                    if (app.bActivityThread != null && (!google || app.bActivityThread.asBinder().isBinderAlive())) {
                        Slog.d(TAG, "stage=reuseProcess package=" + packageName + " process=" + processName + " userId=" + userId + " pid=" + app.pid);
                        return app;
                    }
                    if (google) onProcessDie(app);
                }
                if (google && rejectGoogleRestart(restartKey)) return null;
                bpid = getUsingBPidL();
                Slog.d(TAG, "init bUid = " + buid + ", bPid = " + bpid);
            }
            if (google && rejectGoogleRestart(restartKey)) return null;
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
            if (google) mGoogleRestarts.onStart(restartKey, SystemClock.elapsedRealtime());
            boolean initialized;
            try {
                initialized = initAppProcessL(app);
                if (google) initialized = initialized && app.bActivityThread != null
                        && app.bActivityThread.asBinder().isBinderAlive() && app.appThread != null;
            } catch (RuntimeException failure) {
                if (!google) throw failure;
                Slog.w(TAG, "stage=googleProcessInitFailed process=" + processName, failure);
                initialized = false;
            }
            if (google) app.pid = getPid(NexBoxCore.getContext(), ProxyManifest.getProcessName(app.bpid));
            if (!initialized) {
                if (google) {
                    mGoogleRestarts.onFailure(restartKey, SystemClock.elapsedRealtime());
                    app.initLock.open();
                    app.kill();
                    cleanupStoppedGoogleProcess(app);
                }
                bProcess.remove(processName);
                mPidsSelfLocked.remove(app);
                app = null;
            } else {
                app.pid = getPid(NexBoxCore.getContext(), ProxyManifest.getProcessName(app.bpid));
                if (app.pid > 0 && app.bActivityThread != null && app.bActivityThread.asBinder().isBinderAlive()) {
                    mLiveIdentityProcesses.put(app.pid, app);
                }
                Slog.i(TAG, "stage=processReady package=" + packageName + " process=" + processName + " userId=" + userId + " pid=" + app.pid + " slot=" + app.bpid);
            }
        }
        return app;
    }

    private boolean rejectGoogleRestart(GmsProcessRestartPolicy.Key key) {
        long delay = mGoogleRestarts.remainingDelay(key, SystemClock.elapsedRealtime());
        if (delay == 0) return false;
        if (mGoogleRestarts.shouldLogRejection(key)) Slog.w(TAG, "stage=googleRestartDeferred package="
                + key.packageName + " process=" + key.processName + " userId=" + key.userId
                + " retryAfterMs=" + delay + (delay < 0 ? " circuit=open reset=explicit_package_stop" : ""));
        return true;
    }

    /** A stale/dead client must not clear a replacement or initiate a retry from Binder IPC. */
    public void onGoogleBinderDied(ProcessRecord record) {
        if (record == null || !GmsCompat.isCorePackage(record.getPackageName())) return;
        synchronized (mProcessLock) {
            if (findProcessRecord(record.getPackageName(), record.processName, record.userId) == record) {
                onProcessDie(record);
            }
        }
    }

    private int getUsingBPidL() {
        List<ActivityManager.RunningAppProcessInfo> runningAppProcesses = runningHostProcesses();
        Set<Integer> usingPs = new HashSet<>();
        for (ActivityManager.RunningAppProcessInfo runningAppProcess : runningAppProcesses) {
            if (runningAppProcess == null || runningAppProcess.uid != Process.myUid()) continue;
            int i = parseBPid(runningAppProcess.processName);
            if (i >= 0) usingPs.add(i);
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
        return parseGuestSlot(NexBoxCore.getHostPkg(), stubProcessName);
    }

    static int parseGuestSlot(String hostPackage, String processName) {
        if (hostPackage == null || hostPackage.isEmpty() || processName == null) return -1;
        String prefix = hostPackage + ":p";
        if (processName.startsWith(prefix)) {
            try {
                int slot = Integer.parseInt(processName.substring(prefix.length()));
                if (slot >= 0 && slot < ProxyManifest.FREE_COUNT && processName.equals(prefix + slot)) return slot;
            } catch (NumberFormatException ignored) {
            }
        }
        return -1;
    }

    static boolean isGuestRecoveryCandidate(String hostPackage, int hostUid, int serverPid,
                                             int pid, int uid, String processName) {
        return hostUid >= 0 && pid > 0 && pid != serverPid && uid == hostUid
                && parseGuestSlot(hostPackage, processName) >= 0;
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
        mLiveIdentityProcesses.remove(record.pid, record);
        synchronized (mProcessLock) {
            // Death can arrive before startup publishes its PID; check again under its lock.
            mLiveIdentityProcesses.remove(record.pid, record);
            boolean wasTracked = mPidsSelfLocked.contains(record);
            // Both a failed IPC and linkToDeath can report the same Google death. The second
            // report must not remove the replacement's /proc state or consume another failure.
            if (GmsCompat.isCorePackage(record.getPackageName()) && !wasTracked) return;
            if (GmsCompat.isCorePackage(record.getPackageName())) {
                synchronized (mProcessMap) {
                    Map<String, ProcessRecord> processes = mProcessMap.get(processKey(record));
                    if (processes == null || processes.get(record.processName) != record) {
                        mPidsSelfLocked.remove(record);
                        return;
                    }
                }
            }
            record.kill();
            boolean current;
            synchronized (mProcessMap) {
                current = removeIfCurrent(mProcessMap, processKey(record), record.processName, record);
            }
            if (current && wasTracked && GmsCompat.isCorePackage(record.getPackageName())) {
                mGoogleRestarts.onFailure(new GmsProcessRestartPolicy.Key(record.getPackageName(),
                        record.processName, record.userId, record.userGeneration), SystemClock.elapsedRealtime());
            }
            mPidsSelfLocked.remove(record);

            removeProc(record);
            BXposedManagerService.get().onProcessDied(record.pid);
            // A late callback for a removed record must not clear its replacement's state.
            if (current) BNotificationManagerService.get().deletePackageNotification(record.getPackageName(), record.userId);
            mProcessLock.notifyAll();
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
            mGoogleRestarts.clearPackage(packageName, -1);
            synchronized (mPidsSelfLocked) {
                List<ProcessRecord> tmp = new ArrayList<>(mPidsSelfLocked);
                int appId = BPackageManagerService.get().getAppId(packageName);
                for (ProcessRecord processRecord : mPidsSelfLocked) {
                    int appId1 = BUserHandle.getAppId(processRecord.buid);
                    if (appId == appId1) {
                        mLiveIdentityProcesses.remove(processRecord.pid, processRecord);
                        mProcessMap.remove(processRecord.buid);
                        tmp.remove(processRecord);
                        processRecord.kill();
                        cleanupStoppedGoogleProcess(processRecord);
                    }
                }
                mPidsSelfLocked.clear();
                mPidsSelfLocked.addAll(tmp);
            }
        }
    }

    public void killUser(int userId) {
        synchronized (mProcessLock) {
            mGoogleRestarts.clearUser(userId);
            for (ProcessRecord record : new ArrayList<>(mPidsSelfLocked)) {
                if (record.userId != userId) continue;
                mLiveIdentityProcesses.remove(record.pid, record);
                record.kill();
                cleanupStoppedGoogleProcess(record);
                mPidsSelfLocked.remove(record);
                synchronized (mProcessMap) {
                    removeIfCurrent(mProcessMap, processKey(record), record.processName, record);
                }
            }
        }
    }

    public void killPackageAsUser(String packageName, int userId) {
        synchronized (mProcessLock) {
            mGoogleRestarts.clearPackage(packageName, userId);
            int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
            Map<String, ProcessRecord> process = mProcessMap.get(buid);
            if (process == null)
                return;
            for (ProcessRecord value : process.values()) {
                mLiveIdentityProcesses.remove(value.pid, value);
                value.kill();
                cleanupStoppedGoogleProcess(value);
                mPidsSelfLocked.remove(value);
            }
            mProcessMap.remove(buid);
        }
    }

    /** A destructive GMS reset needs confirmed exits, not only successful kill requests. */
    public boolean stopPackagesForGmsReset(List<String> packageNames, int userId, long userGeneration) {
        synchronized (BPackageManagerService.get().getLifecycleLock()) {
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (user == null || userGeneration <= 0 || user.createTime != userGeneration) return false;
            synchronized (mProcessLock) {
                List<ProcessRecord> stopping = new ArrayList<>();
                for (String packageName : packageNames) {
                    mGoogleRestarts.clearPackage(packageName, userId);
                    for (ProcessRecord record : getPackageProcessAsUser(packageName, userId)) {
                        if (record.userId != userId || record.userGeneration != userGeneration
                                || record.pid <= 0 || record.pid == Process.myPid()
                                || record.bActivityThread == null) {
                            Slog.w(TAG, "stage=gmsResetStopRejected reason=unverified_process userId=" + userId);
                            return false;
                        }
                        if (!stopping.contains(record)) stopping.add(record);
                    }
                }
                try {
                    for (ProcessRecord record : stopping) {
                        if (record.bActivityThread.asBinder().isBinderAlive()) Process.killProcess(record.pid);
                    }
                } catch (RuntimeException failure) {
                    Slog.w(TAG, "stage=gmsResetStopRejected reason=kill_failed userId=" + userId, failure);
                    return false;
                }
                // Keep process identities registered until linkToDeath retires them. A
                // failed/timed-out stop must remain visible to a subsequent reset attempt.
                long deadline = SystemClock.elapsedRealtime() + 3000L;
                while (true) {
                    boolean pending = false;
                    for (ProcessRecord record : stopping) {
                        if (record.bActivityThread.asBinder().isBinderAlive()
                                || mPidsSelfLocked.contains(record)) {
                            pending = true;
                            break;
                        }
                    }
                    if (!pending) {
                        for (String packageName : packageNames) mGoogleRestarts.clearPackage(packageName, userId);
                        return true;
                    }
                    long remaining = deadline - SystemClock.elapsedRealtime();
                    if (remaining <= 0) {
                        Slog.w(TAG, "stage=gmsResetStopRejected reason=exit_unconfirmed userId=" + userId
                                + " generation=" + userGeneration);
                        return false;
                    }
                    try {
                        // Releases mProcessLock so the existing death cleanup can finish.
                        mProcessLock.wait(Math.min(remaining, 50L));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }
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

    /** No guest-supplied package/UID is trusted, and host/system callers are not virtualized. */
    public int resolveCallingUid(int callerPid) {
        ProcessRecord caller = resolveLiveCaller(callerPid, null);
        return caller == null ? -1 : caller.buid;
    }

    public AppConfig resolveProviderCaller(int callerPid, IBinder expectedProcessToken) {
        if (expectedProcessToken == null) return null;
        ProcessRecord caller = resolveLiveCaller(callerPid, expectedProcessToken);
        return caller == null ? null : caller.getClientConfig();
    }

    private ProcessRecord resolveLiveCaller(int callerPid, IBinder expectedProcessToken) {
        int hostUid = NexBoxCore.getHostUid();
        int requesterPid = Binder.getCallingPid();
        if (Binder.getCallingUid() != hostUid || requesterPid <= 0 || callerPid <= 0) {
            throw new SecurityException("Guest caller lookup requires the container transport");
        }
        ProcessRecord requester = mLiveIdentityProcesses.get(requesterPid);
        ProcessRecord caller = mLiveIdentityProcesses.get(callerPid);
        if (!isLiveIdentityProcess(requester, hostUid) || !isLiveIdentityProcess(caller, hostUid)
                || requester.userId != caller.userId || requester.userGeneration != caller.userGeneration
                || (expectedProcessToken != null && caller != expectedProcessToken)) {
            return null;
        }
        BUserInfo user = BUserManagerService.get().getUserInfo(requester.userId);
        if (user == null || user.createTime != requester.userGeneration
                || mLiveIdentityProcesses.get(requesterPid) != requester
                || mLiveIdentityProcesses.get(callerPid) != caller) return null;
        return caller;
    }

    private static boolean isLiveIdentityProcess(ProcessRecord record, int hostUid) {
        return record != null && record.uid == hostUid && record.buid >= Process.FIRST_APPLICATION_UID
                && record.userId >= 0 && record.userGeneration > 0L
                && record.bActivityThread != null && record.bActivityThread.asBinder().isBinderAlive();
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

    private static void cleanupStoppedGoogleProcess(ProcessRecord record) {
        if (!GmsCompat.isCorePackage(record.getPackageName())) return;
        // Intentional stops and failed attachment remove the record before linkToDeath runs.
        // Clean now; its later callback must not touch a replacement in the same stub slot.
        removeProc(record);
        BXposedManagerService.get().onProcessDied(record.pid);
    }

    @Override
    public void systemReady() {
        // This runs before package/user state is loaded or service Binders are published.
        // Old guests may have survived an earlier core process and still own file handles.
        synchronized (mProcessLock) {
            Map<Integer, String> orphans = untrackedGuestProcesses();
            for (Map.Entry<Integer, String> orphan : orphans.entrySet()) {
                // Re-read AMS identity immediately before signaling. Do not use the guest's
                // renamed /proc command line, a package-name guess, or same UID alone.
                if (orphan.getValue().equals(untrackedGuestProcesses().get(orphan.getKey()))) {
                    Process.killProcess(orphan.getKey());
                }
            }
            if (!orphans.isEmpty()) {
                long deadline = SystemClock.elapsedRealtime() + 3000L;
                while (true) {
                    Map<Integer, String> current = untrackedGuestProcesses();
                    boolean pending = false;
                    for (Map.Entry<Integer, String> orphan : orphans.entrySet()) {
                        if (orphan.getValue().equals(current.get(orphan.getKey()))) {
                            pending = true;
                            break;
                        }
                    }
                    if (!pending) break;
                    long remaining = deadline - SystemClock.elapsedRealtime();
                    if (remaining <= 0) {
                        throw new IllegalStateException("Previous guest processes have not exited; user data was preserved");
                    }
                    try {
                        Thread.sleep(Math.min(remaining, 50L));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Guest process recovery was interrupted", interrupted);
                    }
                }
                Slog.i(TAG, "action=recoverOrphanProcesses exited=" + orphans.size());
            }
        }
        BzFileUtils.deleteDir(BEnvironment.getProcDir());
    }

    private Map<Integer, String> untrackedGuestProcesses() {
        Map<Integer, String> result = new HashMap<>();
        for (ActivityManager.RunningAppProcessInfo process : runningHostProcesses()) {
            if (process == null || !isGuestRecoveryCandidate(NexBoxCore.getHostPkg(), Process.myUid(),
                    Process.myPid(), process.pid, process.uid, process.processName)) continue;
            boolean tracked = false;
            for (ProcessRecord record : mPidsSelfLocked) {
                if (record.pid == process.pid) {
                    tracked = true;
                    break;
                }
            }
            if (!tracked) result.put(process.pid, process.processName);
        }
        return result;
    }

    private static List<ActivityManager.RunningAppProcessInfo> runningHostProcesses() {
        long identity = Binder.clearCallingIdentity();
        try {
            ActivityManager manager = (ActivityManager) NexBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> processes = manager == null ? null : manager.getRunningAppProcesses();
            if (processes == null || processes.isEmpty()) {
                throw new IllegalStateException("Cannot inspect container process lifetimes");
            }
            return processes;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }
}
