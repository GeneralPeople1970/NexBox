package com.nexbox.core.core.system.am;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.GmsCompat;
import com.nexbox.core.core.system.ISystemService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.entity.UnbindRecord;
import com.nexbox.core.entity.am.PendingResultData;
import com.nexbox.core.entity.am.ReceiverData;
import com.nexbox.core.entity.am.RunningAppProcessInfo;
import com.nexbox.core.entity.am.RunningServiceInfo;
import com.nexbox.core.fake.service.GuestHostActivityUriGrantPolicy;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;
import com.nexbox.core.utils.Slog;

import static android.content.pm.PackageManager.GET_META_DATA;


public class BActivityManagerService extends IBActivityManagerService.Stub implements ISystemService {
    public static final String TAG = "BActivityManagerService";
    private static final long PROCESS_QUERY_FAILURE_LOG_INTERVAL_MS = 10_000L;
    private static final long SERVICE_ACCESS_FAILURE_LOG_INTERVAL_MS = 10_000L;
    private static final BActivityManagerService sService = new BActivityManagerService();
    private final Map<Integer, UserSpace> mUserSpace = new HashMap<>();
    private final BPackageManagerService mPms = BPackageManagerService.get();
    private final BroadcastManager mBroadcastManager;
    private final AtomicLong mLastProcessQueryFailureLog = new AtomicLong(-PROCESS_QUERY_FAILURE_LOG_INTERVAL_MS);
    private final AtomicLong mLastServiceAccessFailureLog = new AtomicLong(-SERVICE_ACCESS_FAILURE_LOG_INTERVAL_MS);

    public void removeUser(int userId) {
        synchronized (mUserSpace) { mUserSpace.remove(userId); }
    }

    public void processRetired(ProcessRecord owner) {
        UserSpace space;
        synchronized (mUserSpace) { space = mUserSpace.get(owner.userId); }
        if (space != null) synchronized (space.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) { space.mActiveServices.processRetired(owner); }
        }
        com.nexbox.core.core.system.notification.BNotificationManagerService.get().cleanupForegroundProcess(owner);
    }

    /** Called in-process after the guarded name save, without holding the lifecycle lock. */
    public void refreshUserTaskLabels(BUserInfo user, Bundle result) {
        ActivityStack stack;
        synchronized (mUserSpace) {
            UserSpace space = mUserSpace.get(user.id);
            stack = space == null ? null : space.mStack;
        }
        RecentTaskLabels.refresh(user, stack, result);
    }

    public static BActivityManagerService get() {
        return sService;
    }

    public BActivityManagerService() {
        mBroadcastManager = BroadcastManager.startSystem(this, mPms);
    }

    @Override
    public ComponentName startService(Intent intent, String resolvedType, boolean requireForeground, int userId) {
        PreparedServiceLaunch launch = prepareServiceLaunch(intent, resolvedType, userId);
        if (launch == null || launch.process == null) return null;
        synchronized (launch.space.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requireServiceLaunch(launch, resolvedType, userId);
                return launch.space.mActiveServices.startService(launch.intent, resolvedType, requireForeground,
                        userId, launch.process, launch.generation);
            }
        }
    }

    @Override
    public IBinder acquireContentProviderClient(ProviderInfo providerInfo) throws RemoteException {
        if (providerInfo == null) return null;
        int callingPid = Binder.getCallingPid();
        ProcessRecord caller;
        synchronized (mPms.getLifecycleLock()) {
            caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
            if (captureCallerGeneration(caller.userId) != caller.userGeneration
                    || providerInfo.packageName == null || providerInfo.name == null) {
                throw new SecurityException("Provider caller identity is unavailable");
            }
            // Resolve installed metadata in the caller's actual profile. In particular,
            // unknown PIDs must never become user 0, and parcels cannot invent a provider.
            providerInfo = mPms.getProviderInfo(new ComponentName(providerInfo.packageName, providerInfo.name),
                    PackageManager.GET_META_DATA, caller.userId);
            if (providerInfo == null || providerInfo.authority == null || providerInfo.authority.isEmpty()) {
                throw new SecurityException("Provider is not registered in the caller's profile");
            }
            if (!VirtualProviderAccess.canAcquireProviderBinder(caller, providerInfo)) {
                logServiceAccessFailure("provider_acquire", caller, providerInfo.packageName,
                        providerInfo.name, "provider_access_denied");
                throw new SecurityException("Guest cannot acquire this provider for call operations");
            }
        }
        boolean google = GmsCompat.isCorePackage(providerInfo.packageName);
        ProcessRecord processRecord = BProcessManagerService.get().startProcessLocked(providerInfo.packageName,
                providerInfo.processName, caller.userId, -1, callingPid, caller.userGeneration);
        if (processRecord == null) {
            if (google) return null; // Backoff/circuit-open is a normal unavailable-provider result.
            throw new RuntimeException("Unable to create process " + providerInfo.name);
        }
        if (google && (processRecord.bActivityThread == null
                || !processRecord.bActivityThread.asBinder().isBinderAlive())) {
            BProcessManagerService.get().onGoogleBinderDied(processRecord);
            return null;
        }
        synchronized (mPms.getLifecycleLock()) {
            if (captureCallerGeneration(caller.userId) != caller.userGeneration
                    || BProcessManagerService.get().findProcessByPid(callingPid) != caller) {
                throw new SecurityException("Provider caller expired while connecting");
            }
            ProviderInfo currentProvider = mPms.getProviderInfo(
                    new ComponentName(providerInfo.packageName, providerInfo.name),
                    PackageManager.GET_META_DATA, caller.userId);
            String[] authorities = providerInfo.authority.split(";");
            String primaryAuthority = authorities.length == 0 ? "" : authorities[0];
            if (!ProviderProcessLaunchPolicy.matchesResolvedProvider(
                    providerInfo, currentProvider, primaryAuthority)
                    || !VirtualProviderAccess.canAcquireProviderBinder(caller, currentProvider)) {
                throw new SecurityException("Provider access changed while connecting");
            }
            providerInfo = currentProvider;
            requirePreparedProcess(processRecord, providerInfo,
                    caller.userId, caller.userGeneration);
        }
        try {
            IBinder provider = processRecord.bActivityThread.acquireContentProviderClient(providerInfo);
            return google && provider != null && !provider.isBinderAlive() ? null : provider;
        } catch (DeadObjectException failure) {
            if (google) {
                BProcessManagerService.get().onGoogleBinderDied(processRecord);
                Slog.w(TAG, "stage=googleProviderUnavailable reason=dead_client provider=" + providerInfo.name
                        + " package=" + processRecord.getPackageName() + " userId=" + processRecord.userId
                        + " generation=" + processRecord.userGeneration + " targetProcess=" + processRecord.processName
                        + " targetPid=" + processRecord.pid);
                return null;
            }
            Slog.e(TAG, "Provider client died", failure);
            return null;
        } catch (Throwable t) {
            Slog.e("BActivityManagerService", "Container operation failed", t);
            return null;
        }
    }

    @Override
    public int resolveCallingUid(int callerPid) {
        return BProcessManagerService.get().resolveCallingUid(callerPid);
    }

    @Override
    public AppConfig resolveProviderCaller(int callerPid, IBinder expectedProcessToken) {
        return BProcessManagerService.get().resolveProviderCaller(callerPid, expectedProcessToken);
    }

    @Override
    public Intent sendBroadcast(Intent intent, String resolvedType, int userId) {
        return mBroadcastManager.prepare(intent, resolvedType, null, null, null, userId);
    }

    @Override
    public Intent prepareBroadcast(Intent intent, String resolvedType, String[] permissions, String[] excludedPermissions, String[] excludedPackages, int userId) {
        return mBroadcastManager.prepare(intent, resolvedType, permissions, excludedPermissions, excludedPackages, userId);
    }

    @Override
    public int broadcastIntent(Intent intent, String resolvedType, String[] permissions,
            String[] excludedPermissions, String[] excludedPackages, PendingResultData initialResult,
            IBinder resultReceiver, int userId) throws RemoteException {
        return mBroadcastManager.send(intent, resolvedType, permissions, excludedPermissions,
                excludedPackages, initialResult, resultReceiver, userId);
    }

    @Override
    public boolean isBroadcastDeliveryCurrent(IBinder token, String deliveryId, long generation) {
        return mBroadcastManager.isDeliveryCurrent(token, deliveryId, generation);
    }

    @Override
    public void registerBroadcastReceiver(IBinder receiver, android.content.IntentFilter filter, String permission, int flags) throws RemoteException {
        mBroadcastManager.registerDynamic(receiver, filter, permission, flags);
    }

    @Override
    public void unregisterBroadcastReceiver(IBinder receiver) {
        mBroadcastManager.unregisterDynamic(receiver);
    }

    /** Trusted in-process notifications only; never exported through AIDL. */
    public void sendSystemBroadcast(Intent intent, int userId, long generation) {
        mBroadcastManager.sendSystemBroadcast(intent, userId, generation);
    }
    @Override
    public IBinder peekService(Intent intent, String resolvedType, int userId) throws RemoteException {
        ProcessRecord caller = requireServiceCaller(userId);
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            ServiceInfo serviceInfo;
            synchronized (mPms.getLifecycleLock()) {
                requireSameServiceCaller(caller, userId);
                ResolveInfo resolved = mPms.resolveService(intent, 0, resolvedType, userId);
                if (resolved == null || resolved.serviceInfo == null) return null;
                enforceServiceAccess(caller, resolved.serviceInfo, userId);
                serviceInfo = new ServiceInfo(resolved.serviceInfo);
            }
            return userSpace.mActiveServices.peekService(intent, userId, serviceInfo);
        }
    }

    @Override
    public void onActivityCreated(int taskId, IBinder token, IBinder activityRecord) throws RemoteException {
        int callingPid = Binder.getCallingPid();
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(callingPid);
        BUserInfo user = process == null ? null : BUserManagerService.get().getUserInfo(process.userId);
        if (process == null || user == null || user.createTime != process.userGeneration
                || !(activityRecord instanceof ActivityRecord) || token == null || taskId < 0) {
            throw new SecurityException("Activity task owner is unavailable");
        }
        ActivityRecord record = (ActivityRecord) activityRecord;
        if (record.userId != process.userId || record.userGeneration != process.userGeneration
                || record.info == null || BProcessManagerService.get().findProcessRecord(
                        record.info.packageName, record.info.processName, record.userId) != process) {
            throw new SecurityException("Activity task belongs to another process generation");
        }
        UserSpace userSpace = getOrCreateSpaceLocked(process.userId);
        synchronized (userSpace.mStack) {
            userSpace.mStack.onActivityCreated(process, taskId, token, record);
        }
    }

    @Override
    public void onActivityResumed(IBinder token) throws RemoteException {
        int callingPid = Binder.getCallingPid();
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(callingPid);
        if (process == null) {
            return;
        }
        UserSpace userSpace = getOrCreateSpaceLocked(process.userId);
        synchronized (userSpace.mStack) {
            userSpace.mStack.onActivityResumed(process, token);
        }
    }

    @Override
    public void onActivityPaused(IBinder token) throws RemoteException {
        int callingPid = Binder.getCallingPid();
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(callingPid);
        if (process == null) return;
        UserSpace userSpace;
        synchronized (mUserSpace) {
            userSpace = mUserSpace.get(process.userId);
        }
        if (userSpace == null) return;
        synchronized (userSpace.mStack) {
            userSpace.mStack.onActivityPaused(process, token);
        }
    }

    public ActivityStack getActivityStackForUser(int userId) {
        synchronized (mUserSpace) {
            UserSpace userSpace = mUserSpace.get(userId);
            return userSpace == null ? null : userSpace.mStack;
        }
    }

    /** Caller holds the activity-stack monitor before the lifecycle lock. */
    public boolean ownsActivity(ProcessRecord process, IBinder token, ActivityStack expectedStack, boolean requireResumed) {
        if (process == null || token == null || expectedStack == null || !Thread.holdsLock(expectedStack)) return false;
        synchronized (mUserSpace) {
            UserSpace current = mUserSpace.get(process.userId);
            if (current == null || current.mStack != expectedStack) return false;
        }
        return BProcessManagerService.get().findProcessByPid(process.pid) == process
                && (requireResumed ? expectedStack.ownsResumedActivity(process, token)
                        : expectedStack.ownsActivity(process, token));
    }

    private boolean ownsActivityLifecycleRecord(ProcessRecord process, IBinder token, ActivityStack expectedStack) {
        if (process == null || token == null || expectedStack == null || !Thread.holdsLock(expectedStack)) return false;
        synchronized (mUserSpace) {
            UserSpace current = mUserSpace.get(process.userId);
            if (current == null || current.mStack != expectedStack) return false;
        }
        return BProcessManagerService.get().findProcessByPid(process.pid) == process
                && expectedStack.ownsActivityRecord(process, token);
    }

    @Override
    public void onActivityDestroyed(IBinder token) throws RemoteException {
        int callingPid = Binder.getCallingPid();
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(callingPid);
        if (process == null) return;
        ActivityStack stack = getActivityStackForUser(process.userId);
        if (stack == null) return;
        synchronized (stack) {
            synchronized (mPms.getLifecycleLock()) {
                BUserInfo user = BUserManagerService.get().getUserInfo(process.userId);
                if (user == null || user.createTime != process.userGeneration
                        || !ownsActivityLifecycleRecord(process, token, stack)) return;
                stack.onActivityDestroyed(process, token);
            }
        }
    }

    @Override
    public void onFinishActivity(IBinder token) throws RemoteException {
        int callingPid = Binder.getCallingPid();
        ProcessRecord process = BProcessManagerService.get().findProcessByPid(callingPid);
        if (process == null) return;
        ActivityStack stack = getActivityStackForUser(process.userId);
        if (stack == null) return;
        synchronized (stack) {
            synchronized (mPms.getLifecycleLock()) {
                BUserInfo user = BUserManagerService.get().getUserInfo(process.userId);
                if (user == null || user.createTime != process.userGeneration
                        || !ownsActivityLifecycleRecord(process, token, stack)) return;
                stack.onFinishActivity(process, token);
            }
        }
    }

    @Override
    public RunningAppProcessInfo getRunningAppProcesses(String callerPackage, int userId) throws RemoteException {
        long generation = 0L;
        try {
            generation = captureCallerGeneration(userId);
            RunningAppProcessInfo appProcessInfo = new RunningAppProcessInfo();
            appProcessInfo.mAppProcessInfoList = BProcessManagerService.get()
                    .getRunningAppProcessesAsUser(callerPackage, userId, generation);
            if (captureCallerGeneration(userId) != generation) {
                throw new SecurityException("Process query user lifetime expired");
            }
            return appProcessInfo;
        } catch (RuntimeException failure) {
            logProcessQueryFailure("queryRunningProcesses", callerPackage, userId, generation, failure);
            throw failure;
        }
    }

    @Override
    public RunningServiceInfo getRunningServices(String callerPackage, int userId) throws RemoteException {
        long generation = 0L;
        try {
            generation = captureCallerGeneration(userId);
            UserSpace userSpace = getOrCreateSpaceLocked(userId);
            RunningServiceInfo info = userSpace.mActiveServices.getRunningServiceInfo(callerPackage, userId, generation);
            if (captureCallerGeneration(userId) != generation) {
                throw new SecurityException("Service query user lifetime expired");
            }
            return info;
        } catch (RuntimeException failure) {
            logProcessQueryFailure("queryRunningServices", callerPackage, userId, generation, failure);
            throw failure;
        }
    }

    private void logProcessQueryFailure(String action, String packageName, int userId, long generation, RuntimeException failure) {
        if (!Slog.isLoggable(TAG, android.util.Log.WARN)) return;
        long now = SystemClock.elapsedRealtime();
        long previous = mLastProcessQueryFailureLog.get();
        if (now - previous >= PROCESS_QUERY_FAILURE_LOG_INTERVAL_MS
                && mLastProcessQueryFailureLog.compareAndSet(previous, now)) {
            Slog.w(TAG, "action=" + action + " stage=failed package=" + packageName
                    + " userId=" + userId + " generation=" + generation
                    + " reason=" + failure.getClass().getSimpleName(), failure);
        }
    }

    @Override
    public void scheduleBroadcastReceiver(Intent intent, PendingResultData pendingResultData, int userId) {
        // Legacy public ingress cannot authenticate host wrappers or a host PendingResult token.
        throw new SecurityException("Use the authenticated broadcast carrier");
    }

    @Override
    public void finishBroadcast(PendingResultData data) {
        mBroadcastManager.finish(data);
    }
    @Override
    public String getCallingPackage(IBinder token, int userId) throws RemoteException {
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        int callerPid = Binder.getCallingPid();
        ProcessRecord registeredCaller = BProcessManagerService.get().findProcessByPid(callerPid);
        if (registeredCaller != null) {
            ProcessRecord caller = requireGuestActivityQueryCaller(userId, callerPid, registeredCaller);
            synchronized (userSpace.mStack) {
                ActivityStack.CallingIdentity identity =
                        userSpace.mStack.getCallingIdentityForGuest(token, userId, caller);
                if (!identity.activityOwned) {
                    logGuestActivityTokenQuery("getCallingPackage", "guest_activity_token_not_owned");
                }
                synchronized (mPms.getLifecycleLock()) {
                    if (!isCurrentGuestActivityQueryCaller(callerPid, userId, caller)) {
                        logGuestActivityTokenQuery("getCallingPackage", "guest_activity_query_lifetime_expired");
                        return ActivityStack.fallbackCallingIdentity(caller).packageName;
                    }
                }
                return identity.packageName;
            }
        }
        synchronized (userSpace.mStack) {
            return userSpace.mStack.getCallingPackage(token, userId);
        }
    }

    @Override
    public ComponentName getCallingActivity(IBinder token, int userId) throws RemoteException {
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        int callerPid = Binder.getCallingPid();
        ProcessRecord registeredCaller = BProcessManagerService.get().findProcessByPid(callerPid);
        if (registeredCaller != null) {
            ProcessRecord caller = requireGuestActivityQueryCaller(userId, callerPid, registeredCaller);
            synchronized (userSpace.mStack) {
                ActivityStack.CallingIdentity identity =
                        userSpace.mStack.getCallingIdentityForGuest(token, userId, caller);
                if (!identity.activityOwned) {
                    logGuestActivityTokenQuery("getCallingActivity", "guest_activity_token_not_owned");
                }
                synchronized (mPms.getLifecycleLock()) {
                    if (!isCurrentGuestActivityQueryCaller(callerPid, userId, caller)) {
                        logGuestActivityTokenQuery("getCallingActivity", "guest_activity_query_lifetime_expired");
                        return ActivityStack.fallbackCallingIdentity(caller).activity;
                    }
                }
                return identity.activity;
            }
        }
        synchronized (userSpace.mStack) {
            return userSpace.mStack.getCallingActivity(token, userId);
        }
    }

    private ProcessRecord requireGuestActivityQueryCaller(int userId, int callerPid,
            ProcessRecord registeredCaller) {
        requireCurrentUserCaller(userId);
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        if (caller != registeredCaller || caller.pid != callerPid
                || BProcessManagerService.get().findProcessByPid(callerPid) != caller) {
            throw new SecurityException("Activity query caller changed during authentication");
        }
        return caller;
    }

    private boolean isCurrentGuestActivityQueryCaller(int callerPid, int userId, ProcessRecord caller) {
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        return caller != null && Binder.getCallingPid() == callerPid
                && Binder.getCallingUid() == NexBoxCore.getHostUid()
                && caller.pid == callerPid && caller.userId == userId
                && user != null && user.status == com.nexbox.core.core.system.user.BUserStatus.ENABLE
                && caller.userGeneration > 0L && user.createTime == caller.userGeneration
                && caller.bActivityThread != null && caller.bActivityThread.asBinder().isBinderAlive()
                && BProcessManagerService.get().findProcessByPid(callerPid) == caller;
    }

    private void logGuestActivityTokenQuery(String method, String reason) {
        ServiceContractDiagnostics.record("ActivityManager", method, "isolated", reason);
    }

    @Override
    public void getIntentSender(IBinder target, String packageName, int uid, int userId) {
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        synchronized (mPms.getLifecycleLock()) {
            if (!PendingIntentRegistryPolicy.matchesCaller(caller.getPackageName(), caller.buid, caller.userId,
                    packageName, uid, userId) || captureCallerGeneration(userId) != caller.userGeneration) {
                throw new SecurityException("IntentSender identity does not belong to the current guest");
            }
            try {
                if (!VirtualPendingIntents.ownsActiveToken(target, caller)) {
                    throw new SecurityException("IntentSender token is not owned by the current guest");
                }
            } catch (SecurityException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IllegalStateException("IntentSender ownership could not be verified", failure);
            }
            UserSpace userSpace = getOrCreateSpaceLocked(userId);
            synchronized (userSpace.mIntentSenderRecords) {
                PendingIntentRecord record = new PendingIntentRecord();
                record.appId = uid;
                record.packageName = packageName;
                record.userId = caller.userId;
                record.userGeneration = caller.userGeneration;
                userSpace.mIntentSenderRecords.put(target, record);
            }
        }
    }

    @Override
    public String getPackageForIntentSender(IBinder target, int userId) throws RemoteException {
        PendingIntentRecord record = currentIntentSenderRecord(target, userId);
        return record == null ? null : record.packageName;
    }

    @Override
    public int getUidForIntentSender(IBinder target, int userId) throws RemoteException {
        PendingIntentRecord record = currentIntentSenderRecord(target, userId);
        return record == null ? -1
                : PendingIntentRegistryPolicy.virtualUid(record.userId, record.appId);
    }

    private PendingIntentRecord currentIntentSenderRecord(IBinder target, int requestedUserId) {
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        synchronized (mPms.getLifecycleLock()) {
            if (requestedUserId != caller.userId) {
                throw new SecurityException("IntentSender metadata cannot cross virtual users");
            }
            com.nexbox.core.core.system.user.BUserInfo user =
                    com.nexbox.core.core.system.user.BUserManagerService.get().getUserInfo(caller.userId);
            if (user == null || user.createTime != caller.userGeneration || caller.bActivityThread == null
                    || !caller.bActivityThread.asBinder().isBinderAlive()) {
                throw new SecurityException("IntentSender metadata belongs to an expired guest lifetime");
            }
            if (target == null) return null;
            UserSpace userSpace = getOrCreateSpaceLocked(caller.userId);
            PendingIntentRecord record;
            synchronized (userSpace.mIntentSenderRecords) {
                record = userSpace.mIntentSenderRecords.get(target);
            }
            if (record == null) return null;
            boolean sameLifetime = PendingIntentRegistryPolicy.matchesMetadataLifetime(caller.userId,
                    caller.userGeneration, requestedUserId, record.userId, record.userGeneration);
            android.content.pm.ApplicationInfo owner = sameLifetime
                    ? mPms.getApplicationInfo(record.packageName, 0, caller.userId) : null;
            boolean active = owner != null && PendingIntentRegistryPolicy.matchesVirtualUid(
                    record.userId, record.appId, owner.uid);
            if (active) {
                try {
                    active = VirtualPendingIntents.isCurrentTokenForOwner(target, caller.userId,
                            caller.userGeneration, record.packageName);
                } catch (Exception failure) {
                    throw new IllegalStateException("IntentSender metadata ownership could not be verified", failure);
                }
            }
            if (active) return record;
            synchronized (userSpace.mIntentSenderRecords) {
                if (userSpace.mIntentSenderRecords.get(target) == record) {
                    userSpace.mIntentSenderRecords.remove(target);
                }
            }
            return null;
        }
    }

    void removeIntentSenderRecord(IBinder target, int userId) {
        if (target == null) return;
        synchronized (mPms.getLifecycleLock()) {
            UserSpace userSpace;
            synchronized (mUserSpace) {
                userSpace = mUserSpace.get(userId);
            }
            if (userSpace == null) return;
            synchronized (userSpace.mIntentSenderRecords) {
                userSpace.mIntentSenderRecords.remove(target);
            }
        }
    }

    void removeIntentSenderOwner(int userId, String packageName) {
        synchronized (mPms.getLifecycleLock()) {
            UserSpace userSpace;
            synchronized (mUserSpace) {
                userSpace = mUserSpace.get(userId);
            }
            if (userSpace == null) return;
            synchronized (userSpace.mIntentSenderRecords) {
                java.util.Iterator<Map.Entry<IBinder, PendingIntentRecord>> iterator =
                        userSpace.mIntentSenderRecords.entrySet().iterator();
                while (iterator.hasNext()) {
                    PendingIntentRecord record = iterator.next().getValue();
                    if (record.userId == userId
                            && (packageName == null || packageName.equals(record.packageName))) {
                        iterator.remove();
                    }
                }
            }
        }
    }

    @Override
    public void onStartCommand(Intent intent, int userId) throws RemoteException {
        ProcessRecord caller = requireGuestServiceLifecycleCaller(userId, "onStartCommand");
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requireSameServiceCaller(caller, userId);
                try {
                    userSpace.mActiveServices.onStartCommand(intent, userId, caller);
                } catch (SecurityException denied) {
                    ServiceContractDiagnostics.record(
                            "ActivityManager", "onStartCommand", "rejected",
                            "guest_service_owner_mismatch");
                    throw denied;
                }
            }
        }
    }

    @Override
    public UnbindRecord onServiceUnbind(Intent proxyIntent, int userId) throws RemoteException {
        ProcessRecord caller = requireGuestServiceLifecycleCaller(userId, "onServiceUnbind");
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requireSameServiceCaller(caller, userId);
                try {
                    return userSpace.mActiveServices.onServiceUnbind(proxyIntent, userId, caller);
                } catch (SecurityException denied) {
                    ServiceContractDiagnostics.record(
                            "ActivityManager", "onServiceUnbind", "rejected",
                            "guest_service_owner_mismatch");
                    throw denied;
                }
            }
        }
    }

    @Override
    public void onServiceDestroy(Intent proxyIntent, int userId) throws RemoteException {
        ProcessRecord caller = requireGuestServiceLifecycleCaller(userId, "onServiceDestroy");
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requireSameServiceCaller(caller, userId);
                try {
                    userSpace.mActiveServices.onServiceDestroy(proxyIntent, userId, caller);
                } catch (SecurityException denied) {
                    ServiceContractDiagnostics.record(
                            "ActivityManager", "onServiceDestroy", "rejected",
                            "guest_service_owner_mismatch");
                    throw denied;
                }
            }
        }
    }

    @Override
    public int stopService(Intent intent, String resolvedType, int userId) {
        ProcessRecord caller = requireServiceCaller(userId);
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            ServiceInfo serviceInfo;
            synchronized (mPms.getLifecycleLock()) {
                requireSameServiceCaller(caller, userId);
                ResolveInfo resolved = mPms.resolveService(intent, 0, resolvedType, userId);
                if (resolved == null || resolved.serviceInfo == null) return 0;
                enforceServiceAccess(caller, resolved.serviceInfo, userId);
                serviceInfo = new ServiceInfo(resolved.serviceInfo);
            }
            return userSpace.mActiveServices.stopService(intent, resolvedType, userId, serviceInfo);
        }
    }

    @Override
    public Intent bindService(Intent service, IBinder binder, String resolvedType, int userId) throws RemoteException {
        PreparedServiceLaunch launch = prepareServiceLaunch(service, resolvedType, userId);
        if (launch == null) return service;
        if (launch.process == null) return null;
        synchronized (launch.space.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requireServiceLaunch(launch, resolvedType, userId);
                return launch.space.mActiveServices.bindService(launch.intent, binder, resolvedType,
                        userId, launch.process, launch.generation, launch.caller);
            }
        }
    }

    private static final class PreparedServiceLaunch {
        UserSpace space;
        Intent intent;
        ApplicationInfo application;
        String name;
        String processName;
        ProcessRecord process;
        ProcessRecord caller;
        long generation;
    }

    private PreparedServiceLaunch prepareServiceLaunch(Intent intent, String resolvedType, int userId) {
        if (intent == null) throw new IllegalArgumentException("A service intent is required");
        ProcessRecord caller = requireServiceCaller(userId);
        PreparedServiceLaunch launch = new PreparedServiceLaunch();
        launch.intent = new Intent(intent);
        synchronized (mPms.getLifecycleLock()) {
            launch.generation = captureCallerGeneration(userId);
            requireSameServiceCaller(caller, userId);
            launch.space = getOrCreateSpaceLocked(userId);
            ResolveInfo target = mPms.resolveService(launch.intent, 0, resolvedType, userId);
            if (target == null || target.serviceInfo == null) return null;
            enforceServiceAccess(caller, target.serviceInfo, userId);
            launch.application = copyPendingApplication(target.serviceInfo.applicationInfo);
            launch.name = target.serviceInfo.name;
            launch.processName = target.serviceInfo.processName;
            launch.caller = caller;
        }
        launch.process = BProcessManagerService.get().startProcessLocked(launch.application.packageName,
                launch.processName, userId, -1, Binder.getCallingPid(), launch.generation);
        if (launch.process == null && !GmsCompat.isCorePackage(launch.application.packageName)) {
            throw new IllegalStateException("Service process could not start");
        }
        return launch;
    }

    private void requireServiceLaunch(PreparedServiceLaunch launch, String resolvedType, int userId) {
        if (captureCallerGeneration(userId) != launch.generation) throw new SecurityException("Service user lifetime expired");
        requireSameServiceCaller(launch.caller, userId);
        requirePendingSpace(launch.space, launch.application, userId, launch.generation);
        ResolveInfo current = mPms.resolveService(launch.intent, 0, resolvedType, userId);
        if (current == null || current.serviceInfo == null
                || !PendingLaunchPolicy.isSameResolvedTarget(launch.application.packageName, launch.name,
                launch.processName, current.serviceInfo.packageName, current.serviceInfo.name, current.serviceInfo.processName)
                || !samePendingApplication(launch.application, current.serviceInfo.applicationInfo)) {
            throw new SecurityException("Service target changed while connecting");
        }
        enforceServiceAccess(launch.caller, current.serviceInfo, userId);
        requirePreparedProcess(launch.process, current.serviceInfo, userId, launch.generation);
    }

    private ProcessRecord requireServiceCaller(int userId) {
        int callingPid = Binder.getCallingPid();
        ProcessRecord registered = BProcessManagerService.get().findProcessByPid(callingPid);
        if (registered == null) {
            com.nexbox.core.core.system.xposed.XposedCallerGuard.enforceHostManagerOrCore();
            captureCallerGeneration(userId);
            return null;
        }
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        if (caller.userId != userId || captureCallerGeneration(userId) != caller.userGeneration
                || BProcessManagerService.get().findProcessByPid(callingPid) != caller) {
            throw new SecurityException("Service request belongs to another guest lifetime");
        }
        return caller;
    }

    private ProcessRecord requireGuestServiceLifecycleCaller(int userId, String operation) {
        try {
            ProcessRecord caller = requireServiceCaller(userId);
            if (caller == null) {
                throw new SecurityException("A guest service process is required");
            }
            return caller;
        } catch (SecurityException denied) {
            ServiceContractDiagnostics.record(
                    "ActivityManager", operation, "rejected", "guest_service_owner_mismatch");
            throw denied;
        }
    }

    private void requireSameServiceCaller(ProcessRecord expected, int userId) {
        if (requireServiceCaller(userId) != expected) {
            throw new SecurityException("Service request caller changed");
        }
    }

    private void enforceServiceAccess(ProcessRecord caller, ServiceInfo service, int userId) {
        if (caller == null) return;
        boolean permissionGranted = service != null && (service.permission == null
                || VirtualServiceAccessPolicy.sameVirtualApp(caller, service, userId)
                || mBroadcastManager.hasPermission(caller, service.permission, userId));
        if (!VirtualServiceAccessPolicy.canAccess(caller, service, userId, permissionGranted)) {
            String reason = service == null || service.applicationInfo == null
                    ? "service_unavailable"
                    : !service.enabled || !service.applicationInfo.enabled
                            ? "service_disabled"
                            : BUserHandle.getUserId(service.applicationInfo.uid) != userId
                                    ? "service_user_mismatch"
                                    : !VirtualServiceAccessPolicy.sameVirtualApp(caller, service, userId)
                                            && !service.exported ? "service_not_exported" : "permission_denied";
            logServiceAccessFailure("service_access", caller, service == null ? null : service.packageName,
                    service == null ? null : service.name, reason);
            throw new SecurityException("Guest cannot access the resolved service");
        }
    }

    private void logServiceAccessFailure(String action, ProcessRecord caller, String targetPackage,
            String targetComponent, String reason) {
        long now = SystemClock.elapsedRealtime();
        long previous = mLastServiceAccessFailureLog.get();
        if (now - previous < SERVICE_ACCESS_FAILURE_LOG_INTERVAL_MS
                || !mLastServiceAccessFailureLog.compareAndSet(previous, now)) return;
        try {
            Slog.w("ServiceContract", "action=" + action + " stage=rejected"
                    + " userId=" + caller.userId + " generation=" + caller.userGeneration
                    + " callerPackage=" + caller.getPackageName()
                    + " targetPackage=" + targetPackage + " targetComponent=" + targetComponent
                    + " reason=" + reason);
        } catch (Throwable ignored) { }
    }

    @Override
    public void unbindService(IBinder binder, int userId) throws RemoteException {
        ProcessRecord caller = requireServiceCaller(userId);
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requireSameServiceCaller(caller, userId);
                userSpace.mActiveServices.unbindService(binder, userId, caller);
            }
        }
    }

    @Override
    public void stopServiceToken(ComponentName className, IBinder token, int userId) throws RemoteException {
        ProcessRecord caller = requireServiceCaller(userId);
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            if (caller == null) {
                userSpace.mActiveServices.stopServiceToken(className, token, userId);
            } else {
                synchronized (mPms.getLifecycleLock()) {
                    requireSameServiceCaller(caller, userId);
                    try {
                        userSpace.mActiveServices.stopServiceToken(className, token, userId, caller);
                    } catch (SecurityException denied) {
                        ServiceContractDiagnostics.record(
                                "ActivityManager", "stopServiceToken", "rejected",
                                "guest_service_owner_mismatch");
                        throw denied;
                    }
                }
            }
        }
    }

    @Override
    public AppConfig initProviderProcess(String authority, int userId) throws RemoteException {
        int callerPid = Binder.getCallingPid();
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        long generation;
        ProviderInfo provider;
        synchronized (mPms.getLifecycleLock()) {
            generation = captureCallerGeneration(userId);
            if (caller.userId != userId || caller.userGeneration != generation
                    || BProcessManagerService.get().findProcessByPid(callerPid) != caller
                    || !ProviderProcessLaunchPolicy.isValidRequest(authority, userId, caller.userId,
                            caller.userGeneration, generation)) {
                throw new SecurityException("Provider process launch does not belong to the current guest");
            }
            provider = mPms.resolveContentProvider(authority, PackageManager.GET_META_DATA, userId);
            if (!ProviderProcessLaunchPolicy.matchesResolvedProvider(provider, provider, authority)
                    || provider.applicationInfo == null || provider.processName == null
                    || provider.packageName == null || !VirtualProviderAccess.canAcquireProviderBinder(caller, provider)) {
                throw new SecurityException("Guest cannot launch this provider process");
            }
        }
        ProcessRecord process = BProcessManagerService.get().startProcessLocked(provider.packageName,
                provider.processName, userId, -1, callerPid, generation);
        if (process == null) return null;
        synchronized (mPms.getLifecycleLock()) {
            long currentGeneration = captureCallerGeneration(userId);
            if (currentGeneration != generation || caller.userGeneration != generation
                    || BProcessManagerService.get().findProcessByPid(callerPid) != caller) {
                throw new SecurityException("Provider process caller expired during launch");
            }
            ProviderInfo current = mPms.resolveContentProvider(authority, PackageManager.GET_META_DATA, userId);
            if (!ProviderProcessLaunchPolicy.matchesResolvedProvider(provider, current, authority)
                    || !VirtualProviderAccess.canAcquireProviderBinder(caller, current)) {
                throw new SecurityException("Provider identity changed while launching its process");
            }
            requirePreparedProcess(process, current, userId, generation);
            return process.getClientConfig();
        }
    }

    @Override
    public AppConfig authorizePendingProviderInit(String authority, int originPid, int originUid) {
        try {
            return BProcessManagerService.get().authorizePendingProviderInit(
                    authority, Binder.getCallingPid(), Binder.getCallingUid(), originPid, originUid);
        } catch (SecurityException denied) {
            ServiceContractDiagnostics.record(
                    "ProviderBootstrap", "authorizePendingProviderInit", "rejected", "pending_slot_mismatch");
            throw denied;
        } catch (IllegalStateException unavailable) {
            ServiceContractDiagnostics.record(
                    "ProviderBootstrap", "authorizePendingProviderInit", "unavailable", "process_state_unavailable");
            throw unavailable;
        } catch (RuntimeException unavailable) {
            ServiceContractDiagnostics.record(
                    "ProviderBootstrap", "authorizePendingProviderInit", "unavailable", "process_state_unavailable");
            throw unavailable;
        }
    }

    @Override
    public boolean stopServiceTokenIfCurrent(ComponentName className, IBinder token, int startId, int userId) {
        ProcessRecord caller = requireServiceCaller(userId);
        UserSpace userSpace = getOrCreateSpaceLocked(userId);
        synchronized (userSpace.mActiveServices) {
            if (caller == null) {
                return userSpace.mActiveServices.stopServiceTokenIfCurrent(className, token, startId, userId);
            }
            synchronized (mPms.getLifecycleLock()) {
                requireSameServiceCaller(caller, userId);
                try {
                    return userSpace.mActiveServices.stopServiceTokenIfCurrent(
                            className, token, startId, userId, caller);
                } catch (SecurityException denied) {
                    ServiceContractDiagnostics.record(
                            "ActivityManager", "stopServiceTokenIfCurrent", "rejected",
                            "guest_service_owner_mismatch");
                    throw denied;
                }
            }
        }
    }

    @Override
    public Bundle resolveMediaCreationOwner(int callerPid) {
        return BProcessManagerService.get().resolveMediaCreationOwner(callerPid);
    }

    @Override
    public void restartProcess(String packageName, String processName, int userId) throws RemoteException {
        requireCurrentUserCaller(userId);
        BProcessManagerService.get().restartAppProcess(packageName, processName, userId);
    }

    @Override
    public boolean recoverActivityProcess(IBinder activityRecord, IBinder systemActivityToken) {
        int callingPid = Binder.getCallingPid();
        ActivityRecord record = activityRecord instanceof ActivityRecord ? (ActivityRecord) activityRecord : null;
        String stage = "capability";
        try {
            if (!NexBoxCore.get().isServerProcess() || Binder.getCallingUid() != NexBoxCore.getHostUid()
                    || callingPid <= 0 || record == null || systemActivityToken == null
                    || BProcessManagerService.get().findProcessByPid(callingPid) != null) {
                throw new SecurityException("Recovery requires a core-issued activity capability and uninitialized slot");
            }
            int systemTaskId;
            stage = "systemTask";
            long identity = Binder.clearCallingIdentity();
            try {
                systemTaskId = black.android.app.BRIActivityManager.get(
                        black.android.app.BRActivityManagerNative.get().getDefault())
                        .getTaskForActivity(systemActivityToken, false);
            } finally {
                Binder.restoreCallingIdentity(identity);
            }
            UserSpace space;
            synchronized (mUserSpace) { space = mUserSpace.get(record.userId); }
            if (space == null || record.info == null || record.processRecord == null || systemTaskId < 0) {
                throw new SecurityException("Recovery activity lifetime is unavailable");
            }
            ProcessRecord previous;
            ApplicationInfo expectedApplication;
            ComponentName expectedComponent;
            String expectedProcessName;
            stage = "targetLifetime";
            synchronized (space.mStack) {
                synchronized (mPms.getLifecycleLock()) {
                    BUserInfo user = BUserManagerService.get().getUserInfo(record.userId);
                    if (user == null || user.createTime != record.userGeneration
                            || !space.mStack.ownsRecoverableActivity(record, systemActivityToken, systemTaskId)) {
                        throw new SecurityException("Recovery activity no longer owns this system task");
                    }
                    ResolveInfo current = mPms.resolveActivity(record.intent, PackageManager.GET_ACTIVITIES,
                            record.intent.getType(), record.userId);
                    previous = record.processRecord;
                    if (current == null || current.activityInfo == null) {
                        throw new SecurityException("Recovery target package is unavailable");
                    }
                    expectedComponent = new ComponentName(current.activityInfo.packageName,
                            current.activityInfo.name);
                    expectedProcessName = current.activityInfo.processName;
                    expectedApplication = copyPendingApplication(current.activityInfo.applicationInfo);
                    if (!record.component.equals(expectedComponent)
                            || !Objects.equals(record.info.name, current.activityInfo.name)
                            || !Objects.equals(record.info.processName, expectedProcessName)
                            || !Objects.equals(previous.processName, expectedProcessName)
                            || previous.userGeneration != record.userGeneration
                            || !samePendingApplication(previous.info, expectedApplication)
                            || !samePendingApplication(record.info.applicationInfo, expectedApplication)) {
                        throw new SecurityException("Recovery target package identity changed");
                    }
                    if (!Objects.equals(previous.getPackageName(), record.info.packageName)
                            || !Objects.equals(previous.processName, record.info.processName)
                            || previous.userId != record.userId) {
                        throw new SecurityException("Recovery capability process identity changed");
                    }
                }
            }
            // Provider attachment calls into the restarting process; hold neither stack nor lifecycle.
            stage = "attachProcess";
            ProcessRecord recovered = BProcessManagerService.get().recoverActivityProcess(previous, callingPid);
            if (recovered == null || recovered.pid != callingPid) {
                Slog.w("ActivityRecovery", "action=recoverActivityProcess stage=deferred pid=" + callingPid
                        + " userId=" + record.userId + " generation=" + record.userGeneration);
                return false;
            }
            synchronized (space.mStack) {
                stage = "recheckLifetime";
                synchronized (mPms.getLifecycleLock()) {
                    stage = "recheckTarget";
                    BUserInfo user = BUserManagerService.get().getUserInfo(record.userId);
                    synchronized (mUserSpace) {
                        if (mUserSpace.get(record.userId) != space) {
                            throw new SecurityException("Recovery user space changed during attachment");
                        }
                    }
                    if (user == null || user.createTime != record.userGeneration
                            || !space.mStack.ownsRecoverableActivity(record, systemActivityToken, systemTaskId)) {
                        throw new SecurityException("Recovery activity expired during attachment");
                    }
                    ResolveInfo current = mPms.resolveActivity(record.intent, PackageManager.GET_ACTIVITIES,
                            record.intent.getType(), record.userId);
                    if (current == null || current.activityInfo == null
                            || !PendingLaunchPolicy.isSameResolvedTarget(expectedComponent.getPackageName(),
                            expectedComponent.getClassName(), expectedProcessName,
                            current.activityInfo.packageName, current.activityInfo.name,
                            current.activityInfo.processName)
                            || !samePendingApplication(expectedApplication,
                            current.activityInfo.applicationInfo)
                            || !samePendingApplication(previous.info, current.activityInfo.applicationInfo)
                            || !samePendingApplication(record.info.applicationInfo,
                            current.activityInfo.applicationInfo)
                            || !samePendingApplication(recovered.info,
                            current.activityInfo.applicationInfo)) {
                        ServiceContractDiagnostics.record("ActivityRecovery", "recoverActivityProcess",
                                "rejected", "target_code_changed_during_attach");
                        throw new SecurityException("Recovery target changed while process attached");
                    }
                    requirePreparedProcess(recovered, current.activityInfo, record.userId,
                            record.userGeneration);
                }
            }
            com.nexbox.core.utils.ProcessLifecycleLog.record("recoveryAttached", "system_activity_recreation",
                    recovered, "startupComplete=unknown");
            return true;
        } catch (RuntimeException failure) {
            Slog.w("ActivityRecovery", "action=recoverActivityProcess stage=rejected pid=" + callingPid
                    + " failedStage=" + stage
                    + " userId=" + (record == null ? -1 : record.userId)
                    + " generation=" + (record == null ? 0L : record.userGeneration)
                    + " exceptionType=" + failure.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public void startActivity(Intent intent, int userId) {
        int result = startActivityForGeneration(userId, captureCallerGeneration(userId),
                intent, null, null, null, -1, -1, null);
        if (result < 0) throw new IllegalStateException("Activity dispatch failed: " + result);
    }

    @Override
    public void startActivityIfMatches(Intent intent, int userId, long expectedUserCreateTime) {
        com.nexbox.core.core.system.xposed.XposedCallerGuard.enforceHostManager();
        if (intent == null || userId < 0 || expectedUserCreateTime <= 0L) {
            throw new IllegalArgumentException("A captured launch target is required");
        }
        String packageName = intent.getComponent() == null ? intent.getPackage()
                : intent.getComponent().getPackageName();
        if (packageName == null || packageName.isEmpty()) {
            throw new IllegalArgumentException("A package-scoped launch intent is required");
        }
        try {
            // The existing deferred path checks generation before process preparation,
            // then rechecks the exact space/process under stack -> lifecycle ordering.
            startPendingActivity(intent, userId, expectedUserCreateTime, packageName);
            Slog.i(TAG, "action=startActivity stage=requestDispatched package=" + packageName
                    + " userId=" + userId + " generation=" + expectedUserCreateTime
                    + " startupComplete=unknown");
        } catch (RuntimeException failure) {
            Slog.w(TAG, "action=startActivity stage=requestRejected package=" + packageName
                    + " userId=" + userId + " generation=" + expectedUserCreateTime, failure);
            throw failure;
        }
    }

    @Override
    public int startActivityAms(int userId, Intent intent, String resolvedType, IBinder resultTo, String resultWho, int requestCode, int flags, Bundle options) throws RemoteException {
        return startActivityForGeneration(userId, captureCallerGeneration(userId), intent, resolvedType,
                resultTo, resultWho, requestCode, flags, options);
    }

    @Override
    public int startActivities(int userId, Intent[] intent, String[] resolvedType, IBinder resultTo, Bundle options) throws RemoteException {
        if (intent == null || resolvedType == null || intent.length != resolvedType.length) {
            throw new IllegalArgumentException("Activity intents and resolved types must match");
        }
        long generation;
        synchronized (mPms.getLifecycleLock()) {
            generation = captureCallerGeneration(userId);
            for (int i = 0; i < intent.length; i++) {
                ResolveInfo target = mPms.resolveActivity(intent[i], PackageManager.GET_ACTIVITIES,
                        resolvedType[i], userId);
                if (target == null || target.activityInfo == null) {
                    return com.nexbox.core.utils.compat.ActivityManagerCompat.START_INTENT_NOT_RESOLVED;
                }
            }
        }
        for (int i = 0; i < intent.length; i++) {
            int result = startActivityForGeneration(userId, generation, intent[i], resolvedType[i],
                    resultTo, null, -1, 0, options);
            if (result < 0) return result;
        }
        return 0;
    }

    private long captureCallerGeneration(int userId) {
        synchronized (mPms.getLifecycleLock()) {
            requireCurrentUserCaller(userId);
            BUserInfo user = BUserManagerService.get().getUserInfo(userId);
            if (user == null || user.createTime <= 0L) throw new SecurityException("Activity user lifetime expired");
            return user.createTime;
        }
    }

    private int startActivityForGeneration(int userId, long generation, Intent intent, String resolvedType,
                                           IBinder resultTo, String resultWho, int requestCode, int flags,
                                           Bundle options) {
        if (intent == null) throw new IllegalArgumentException("A launch intent is required");
        Intent selected = new Intent(intent);
        UserSpace space;
        ApplicationInfo application;
        String activityName;
        String processName;
        synchronized (mPms.getLifecycleLock()) {
            if (captureCallerGeneration(userId) != generation) throw new SecurityException("Activity user lifetime expired");
            space = getOrCreateSpaceLocked(userId);
            ResolveInfo target = mPms.resolveActivity(selected, PackageManager.GET_ACTIVITIES, resolvedType, userId);
            if (target == null || target.activityInfo == null) {
                return com.nexbox.core.utils.compat.ActivityManagerCompat.START_INTENT_NOT_RESOLVED;
            }
            application = copyPendingApplication(target.activityInfo.applicationInfo);
            activityName = target.activityInfo.name;
            processName = target.activityInfo.processName;
        }
        ProcessRecord prepared = BProcessManagerService.get().startProcessLocked(application.packageName,
                processName, userId, -1, Binder.getCallingPid(), generation);
        if (prepared == null) return com.nexbox.core.utils.compat.ActivityManagerCompat.START_CANCELED;
        synchronized (space.mStack) {
            synchronized (mPms.getLifecycleLock()) {
                if (captureCallerGeneration(userId) != generation) throw new SecurityException("Activity user lifetime expired");
                requirePendingSpace(space, application, userId, generation);
                ResolveInfo current = mPms.resolveActivity(selected, PackageManager.GET_ACTIVITIES, resolvedType, userId);
                if (current == null || current.activityInfo == null
                        || !PendingLaunchPolicy.isSameResolvedTarget(application.packageName, activityName, processName,
                        current.activityInfo.packageName, current.activityInfo.name, current.activityInfo.processName)
                        || !samePendingApplication(application, current.activityInfo.applicationInfo)) {
                    throw new SecurityException("Activity target changed while connecting");
                }
                requirePreparedProcess(prepared, current.activityInfo, userId, generation);
                return space.mStack.startActivityLocked(userId, selected, resolvedType, resultTo,
                        resultWho, requestCode, flags, options, prepared, generation);
            }
        }
    }

    private UserSpace getOrCreateSpaceLocked(int userId) {
        synchronized (mPms.getLifecycleLock()) {
            requireCurrentUserCaller(userId);
            synchronized (mUserSpace) {
                UserSpace userSpace = mUserSpace.get(userId);
                if (userSpace != null)
                    return userSpace;
                userSpace = new UserSpace();
                mUserSpace.put(userId, userSpace);
                return userSpace;
            }
        }
    }

    private void requireCurrentUserCaller(int userId) {
        com.nexbox.core.core.system.user.BUserInfo user =
                com.nexbox.core.core.system.user.BUserManagerService.get().getUserInfo(userId);
        if (userId < 0 || user == null) throw new IllegalArgumentException("Virtual user does not exist");
        int pid = Binder.getCallingPid();
        if (pid == android.os.Process.myPid() && Binder.getCallingUid() == NexBoxCore.getHostUid()) return;
        ProcessRecord caller = BProcessManagerService.get().findProcessByPid(pid);
        if (caller == null) {
            com.nexbox.core.core.system.xposed.XposedCallerGuard.enforceHostManager();
            return;
        }
        if (Binder.getCallingUid() != NexBoxCore.getHostUid() || caller.userId != userId
                || caller.userGeneration != user.createTime || caller.bActivityThread == null
                || !caller.bActivityThread.asBinder().isBinderAlive()) {
            throw new SecurityException("Activity/service request belongs to another user lifetime");
        }
    }

    @Override
    public void systemReady() {
        mBroadcastManager.startup();
    }

    @Override public Bundle pendingIntentOperation(String operation, Bundle request) {
        return VirtualPendingIntents.operation(operation, request);
    }
    @Override public Bundle documentOperation(String operation, Bundle request) {
        return com.nexbox.core.media.PrivateDocuments.operation(operation, request);
    }
    @Override public Bundle contentObserverOperation(String operation, Bundle request) {
        return VirtualContentObservers.operation(operation, request);
    }
    @Override public Bundle clipboardOperation(String operation, Bundle request) {
        return VirtualClipboard.operation(operation, request);
    }
    @Override public Bundle foregroundServiceOperation(String operation, Bundle request) {
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        if (request == null) throw new IllegalArgumentException("Missing foreground service request");
        UserSpace space;
        synchronized (mUserSpace) { space = mUserSpace.get(caller.userId); }
        if (space == null) throw new SecurityException("Foreground service user space expired");
        synchronized (space.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requireCurrentUserCaller(caller.userId);
                if (request.getLong("generation") != caller.userGeneration
                        || !caller.equals(request.getBinder("processToken"))
                        || BProcessManagerService.get().findProcessByPid(Binder.getCallingPid()) != caller) {
                    throw new SecurityException("Foreground service process lifetime expired");
                }
                try {
                    return space.mActiveServices.foregroundOperation(operation, request, caller);
                } catch (RuntimeException failure) {
                    com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=operation stage=failed package=" + caller.getPackageName()
                            + " userId=" + caller.userId + " generation=" + caller.userGeneration
                            + " reason=" + failure.getClass().getSimpleName());
                    throw failure;
                }
            }
        }
    }
    @Override public void validateScreenCaptureActivity(IBinder token) {
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        UserSpace space;
        synchronized (mUserSpace) { space = mUserSpace.get(caller.userId); }
        if (space == null) throw new SecurityException("Screen capture Activity lifetime is unavailable");
        // Launch/destroy paths take stack before lifecycle; never invert that order here.
        synchronized (space.mStack) {
            synchronized (mPms.getLifecycleLock()) {
                requireCurrentUserCaller(caller.userId);
                if (BProcessManagerService.get().findProcessByPid(Binder.getCallingPid()) != caller
                        || !samePendingApplication(caller.info,
                        mPms.getApplicationInfo(caller.getPackageName(), 0, caller.userId))) {
                    throw new SecurityException("Screen capture process code lifetime expired");
                }
                synchronized (mUserSpace) {
                    if (mUserSpace.get(caller.userId) != space) {
                        throw new SecurityException("Screen capture user space was replaced");
                    }
                }
                ActivityRecord record = space.mStack.requireScreenCaptureActivity(caller, token);
                android.content.pm.ActivityInfo current = mPms.getActivityInfo(record.component, 0, caller.userId);
                if (current == null || !current.enabled || current.applicationInfo == null
                        || !current.applicationInfo.enabled || !Objects.equals(current.name, record.info.name)
                        || !Objects.equals(current.processName, record.info.processName)
                        || !samePendingApplication(record.info.applicationInfo, current.applicationInfo)) {
                    throw new SecurityException("Screen capture Activity code lifetime expired");
                }
                requirePreparedProcess(caller, current, caller.userId, caller.userGeneration);
                android.content.pm.PackageInfo owner = mPms.getPackageInfo(caller.getPackageName(),
                        PackageManager.GET_PERMISSIONS, caller.userId);
                if (owner == null || owner.requestedPermissions == null
                        || !Arrays.asList(owner.requestedPermissions).contains("android.permission.DETECT_SCREEN_CAPTURE")) {
                    throw new SecurityException("Screen capture permission is not declared by the guest");
                }
            }
        }
    }
    @Override public boolean hasCurrentGuestTopResumedActivity() {
        ProcessRecord caller = com.nexbox.core.core.system.xposed.XposedCallerGuard.requireGuest();
        long generation = captureCallerGeneration(caller.userId);
        if (generation != caller.userGeneration || caller.bActivityThread == null
                || !caller.bActivityThread.asBinder().isBinderAlive()
                || BProcessManagerService.get().findProcessByPid(Binder.getCallingPid()) != caller) {
            throw new SecurityException("Clipboard caller lifetime expired");
        }
        return hasGuestTopResumedActivity(caller);
    }
    boolean hasGuestTopResumedActivity(ProcessRecord caller) {
        if (caller == null || caller.bActivityThread == null) return false;
        UserSpace space;
        synchronized (mUserSpace) { space = mUserSpace.get(caller.userId); }
        if (space == null || !space.mStack.hasTopResumedActivity(caller)) return false;
        com.nexbox.core.core.system.user.BUserInfo user = BUserManagerService.get().getUserInfo(caller.userId);
        return user != null && user.createTime == caller.userGeneration
                && caller.bActivityThread.asBinder().isBinderAlive()
                && BProcessManagerService.get().findProcessByPid(caller.pid) == caller;
    }
    boolean hasVirtualPermission(String packageName, String permission, int userId) {
        return mBroadcastManager.hasPermission(packageName, permission, userId);
    }
    boolean hasVirtualPermission(ProcessRecord caller, String permission) {
        return caller != null && mBroadcastManager.hasPermission(caller, permission, caller.userId);
    }
    public Intent prepareDocumentCandidate(Intent intent, int userId) {
        com.nexbox.core.core.system.xposed.XposedCallerGuard.enforceHostManager();
        UserSpace space = getOrCreateSpaceLocked(userId);
        synchronized (space.mStack) { return space.mStack.prepareHostDocumentActivity(intent, userId); }
    }
    public void dispatchPendingBroadcast(Intent intent, int userId, long generation, String creator,
            android.content.BroadcastReceiver receiver) {
        mBroadcastManager.dispatchPending(intent, userId, generation, creator, receiver);
    }

    /** Prepare without global locks; dispatch only into the originally captured user space. */
    void startPendingIntentActivity(Intent intent, int userId, long generation, String creator) {
        if (GuestHostActivityUriGrantPolicy.hasUriGrantFlags(intent)) {
            ServiceContractDiagnostics.record("PendingIntent", "startActivity",
                    "rejected", "guest_activity_pending_intent_uri_grant_unavailable");
            throw new SecurityException("Activity PendingIntent URI grants are unsupported");
        }
        startPendingActivity(intent, userId, generation, creator);
    }

    public void startPendingActivity(Intent intent, int userId, long generation, String creator) {
        Intent selected = new Intent(intent);
        UserSpace space;
        ApplicationInfo creatorInfo;
        ApplicationInfo targetApplication;
        String targetActivityName;
        String targetProcess;
        synchronized (mPms.getLifecycleLock()) {
            creatorInfo = copyPendingApplication(requirePendingCreator(creator, userId, generation));
            space = getOrCreateSpaceLocked(userId);
            ResolveInfo target = mPms.resolveActivity(selected, PackageManager.GET_ACTIVITIES, selected.getType(), userId);
            if (target == null || target.activityInfo == null
                    || !canAccessPendingComponent(creator, target.activityInfo, target.activityInfo.permission, userId)) {
                throw new SecurityException("Pending activity not accessible");
            }
            // ActivityInfo.name is the real target for aliases. Keep the original intent
            // so final resolution still checks the alias's exported/permission contract.
            targetActivityName = target.activityInfo.name;
            targetApplication = copyPendingApplication(target.activityInfo.applicationInfo);
            targetProcess = target.activityInfo.processName;
        }
        ProcessRecord prepared = BProcessManagerService.get().startProcessLocked(targetApplication.packageName,
                targetProcess, userId, -1, Binder.getCallingPid(), generation);
        if (prepared == null) throw new IllegalStateException("Pending activity process could not start");
        // Match ordinary launch ordering (per-user stack -> lifecycle), never the reverse.
        synchronized (space.mStack) {
            synchronized (mPms.getLifecycleLock()) {
                requirePendingSpace(space, creatorInfo, userId, generation);
                ResolveInfo current = mPms.resolveActivity(selected, PackageManager.GET_ACTIVITIES, selected.getType(), userId);
                if (current == null || current.activityInfo == null
                        || !PendingLaunchPolicy.isSameResolvedTarget(targetApplication.packageName, targetActivityName,
                        targetProcess, current.activityInfo.packageName, current.activityInfo.name, current.activityInfo.processName)
                        || !samePendingApplication(targetApplication, current.activityInfo.applicationInfo)
                        || !canAccessPendingComponent(creator, current.activityInfo, current.activityInfo.permission, userId)) {
                    throw new SecurityException("Pending activity is no longer accessible");
                }
                requirePreparedProcess(prepared, current.activityInfo, userId, generation);
                int result = space.mStack.startActivityLocked(userId, selected, selected.getType(), null,
                        null, -1, -1, null, prepared, generation);
                if (result < 0) throw new IllegalStateException("Pending activity dispatch failed: " + result);
            }
        }
    }

    public ComponentName startPendingService(Intent intent, String resolvedType, boolean requireForeground,
                                             int userId, long generation, String creator) {
        Intent selected = new Intent(intent);
        UserSpace space;
        ApplicationInfo creatorInfo;
        ApplicationInfo targetApplication;
        String targetProcess;
        synchronized (mPms.getLifecycleLock()) {
            creatorInfo = copyPendingApplication(requirePendingCreator(creator, userId, generation));
            space = getOrCreateSpaceLocked(userId);
            ResolveInfo target = mPms.resolveService(selected, 0, resolvedType, userId);
            if (target == null || target.serviceInfo == null
                    || !canAccessPendingComponent(creator, target.serviceInfo, target.serviceInfo.permission, userId)) {
                throw new SecurityException("Pending service not accessible");
            }
            selected.setComponent(new ComponentName(target.serviceInfo.packageName, target.serviceInfo.name));
            targetApplication = copyPendingApplication(target.serviceInfo.applicationInfo);
            targetProcess = target.serviceInfo.processName;
        }
        ProcessRecord prepared = BProcessManagerService.get().startProcessLocked(selected.getComponent().getPackageName(),
                targetProcess, userId, -1, Binder.getCallingPid(), generation);
        if (prepared == null) return null;
        synchronized (space.mActiveServices) {
            synchronized (mPms.getLifecycleLock()) {
                requirePendingSpace(space, creatorInfo, userId, generation);
                ResolveInfo current = mPms.resolveService(selected, 0, resolvedType, userId);
                if (current == null || current.serviceInfo == null
                        || !samePendingApplication(targetApplication, current.serviceInfo.applicationInfo)
                        || !canAccessPendingComponent(creator, current.serviceInfo, current.serviceInfo.permission, userId)) {
                    throw new SecurityException("Pending service is no longer accessible");
                }
                requirePreparedProcess(prepared, current.serviceInfo, userId, generation);
                return space.mActiveServices.startService(selected, resolvedType, requireForeground, userId,
                        prepared, generation);
            }
        }
    }

    private ApplicationInfo requirePendingCreator(String creator, int userId, long generation) {
        com.nexbox.core.core.system.user.BUserInfo user =
                com.nexbox.core.core.system.user.BUserManagerService.get().getUserInfo(userId);
        if (user == null || generation <= 0L || user.createTime != generation) {
            throw new SecurityException("PendingIntent user lifetime expired");
        }
        ApplicationInfo info = mPms.getApplicationInfo(creator, 0, userId);
        if (info == null) throw new SecurityException("PendingIntent creator is no longer installed");
        return info;
    }

    private void requirePendingSpace(UserSpace expectedSpace, ApplicationInfo expectedCreator,
                                      int userId, long generation) {
        com.nexbox.core.core.system.user.BUserInfo user =
                com.nexbox.core.core.system.user.BUserManagerService.get().getUserInfo(userId);
        ApplicationInfo creator = requirePendingCreator(expectedCreator.packageName, userId, generation);
        synchronized (mUserSpace) {
            if (!PendingLaunchPolicy.isCurrentSpace(generation, user == null ? 0L : user.createTime,
                    expectedSpace, mUserSpace.get(userId))) {
                throw new SecurityException("PendingIntent user space was replaced");
            }
        }
        if (!samePendingApplication(expectedCreator, creator)) {
            throw new SecurityException("PendingIntent creator changed while connecting");
        }
    }

    private static boolean samePendingApplication(ApplicationInfo expected, ApplicationInfo current) {
        return expected != null && current != null && expected.uid == current.uid
                && Objects.equals(expected.packageName, current.packageName)
                && Objects.equals(expected.sourceDir, current.sourceDir)
                && Arrays.equals(expected.splitSourceDirs, current.splitSourceDirs);
    }

    private static ApplicationInfo copyPendingApplication(ApplicationInfo source) {
        if (source == null) throw new SecurityException("PendingIntent application metadata unavailable");
        ApplicationInfo copy = new ApplicationInfo(source);
        if (source.splitSourceDirs != null) copy.splitSourceDirs = source.splitSourceDirs.clone();
        return copy;
    }

    /** The owning user-space lock and lifecycle lock are held; this never starts/retries a process. */
    static void requirePreparedProcess(ProcessRecord expected, ComponentInfo component, int userId, long generation) {
        ProcessRecord current = component == null ? null : BProcessManagerService.get()
                .findProcessRecord(component.packageName, component.processName, userId);
        if (expected == null || component == null || !Objects.equals(expected.processName, component.processName)
                || !PendingLaunchPolicy.isCurrentProcess(userId, generation, expected.userId, expected.userGeneration,
                expected, current, expected.bActivityThread != null && expected.appThread != null
                        && expected.bActivityThread.asBinder().isBinderAlive())) {
            throw new SecurityException("Prepared PendingIntent process is no longer current");
        }
    }

    public boolean canAccessPendingComponent(String creator, android.content.pm.ComponentInfo target, String permission, int userId) {
        return creator.equals(target.packageName) || target.exported && mBroadcastManager.hasPermission(creator, permission, userId);
    }
}
