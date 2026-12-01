package com.nexbox.core.core.system.am;

import com.nexbox.core.utils.Slog;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.Bundle;
import android.app.Notification;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.IEmpty;
import com.nexbox.core.core.GmsCompat;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.entity.UnbindRecord;
import com.nexbox.core.entity.am.RunningServiceInfo;
import com.nexbox.core.proxy.ProxyManifest;
import com.nexbox.core.proxy.record.ProxyServiceRecord;


public class ActiveServices {
    public static final String TAG = "ActiveServices";
    private static final AtomicInteger NEXT_FOREGROUND_ID = new AtomicInteger(0x60000000);
    private static volatile java.lang.reflect.Method systemForegroundType;

    private final Map<ComponentName, RunningServiceRecord> mRunningServiceRecords = new HashMap<>();
    private final Map<IBinder, RunningServiceRecord> mRunningTokens = new HashMap<>();
    private final Map<IBinder, Map<Intent.FilterComparison, ConnectedServiceRecord>> mConnectedServices = new HashMap<>();
    private final Map<IBinder, IBinder.DeathRecipient> mConnectionDeaths = new HashMap<>();
    private final Map<IBinder, ConnectionOwner> mConnectionOwners = new HashMap<>();

    public ComponentName startService(Intent intent, String resolvedType, boolean requireForeground, int userId) {
        return startService(intent, resolvedType, requireForeground, userId, null, 0L);
    }

    ComponentName startService(Intent intent, String resolvedType, boolean requireForeground, int userId,
                               ProcessRecord preparedProcess, long expectedGeneration) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return null;

        ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        intent = explicitServiceIntent(intent, serviceInfo);
        Slog.d(TAG, "action=startService stage=resolved package=" + serviceInfo.packageName
                + " service=" + serviceInfo.name + " userId=" + userId
                + " requireForeground=" + requireForeground);
        ProcessRecord processRecord;
        if (preparedProcess != null || expectedGeneration > 0L) {
            BActivityManagerService.requirePreparedProcess(preparedProcess, serviceInfo, userId, expectedGeneration);
            processRecord = preparedProcess;
        } else {
            processRecord = BProcessManagerService.get().startProcessLocked(serviceInfo.packageName,
                    serviceInfo.processName, userId, -1, Binder.getCallingPid());
        }
        if (processRecord == null) {
            if (GmsCompat.isCorePackage(serviceInfo.packageName)) return null;
            throw new RuntimeException("Unable to create " + serviceInfo.name);
        }
        if (requireForeground) requireForegroundPermissions(processRecord, serviceInfo,
                VirtualForegroundServicePolicy.startType(serviceInfo.getForegroundServiceType()));
        RunningServiceRecord previousRecord = findRunningServiceRecord(intent);
        if (previousRecord != null && previousRecord.mOwnerProcessToken != processRecord
                && previousRecord.mOwnerProcessToken instanceof ProcessRecord) {
            processRetired((ProcessRecord) previousRecord.mOwnerProcessToken);
            previousRecord = null;
        }
        boolean existed = previousRecord != null && !previousRecord.mStopping;
        RunningServiceRecord runningServiceRecord = getOrCreateRunningServiceRecord(intent);
        runningServiceRecord.mServiceInfo = serviceInfo;
        int previousStartId = runningServiceRecord.mStartId.get();
        boolean previousRequired = runningServiceRecord.mForegroundRequired;
        runningServiceRecord.mForegroundRequired |= requireForeground && !runningServiceRecord.mForeground;
        runningServiceRecord.mStartId.set(runningServiceRecord.mNextStartId.incrementAndGet());
        final Intent stubServiceIntent = createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord);
        boolean accepted = false;
        long identity = Binder.clearCallingIdentity();
        try {
            ComponentName receipt = requireForeground
                    ? NexBoxCore.getContext().startForegroundService(stubServiceIntent)
                    : NexBoxCore.getContext().startService(stubServiceIntent);
            accepted = receipt != null;
            if (accepted && runningServiceRecord.mForegroundRequired) {
                scheduleForegroundDeadline(runningServiceRecord, processRecord);
            }
            Slog.d(TAG, "action=startService stage=systemReceipt package=" + serviceInfo.packageName
                    + " service=" + serviceInfo.name + " userId=" + userId + " accepted=" + accepted
                    + " foregroundRequired=" + requireForeground + " foregroundConfirmed=false");
            return accepted ? new ComponentName(serviceInfo.packageName, serviceInfo.name) : null;
        } finally {
            Binder.restoreCallingIdentity(identity);
            if (!accepted) {
                runningServiceRecord.mStartId.set(previousStartId);
                runningServiceRecord.mForegroundRequired = previousRequired;
                if (!existed) {
                    mRunningServiceRecords.remove(intent.getComponent(), runningServiceRecord);
                    mRunningTokens.remove(runningServiceRecord);
                    if (previousRecord != null) mRunningServiceRecords.put(intent.getComponent(), previousRecord);
                }
            }
        }
    }

    private void scheduleForegroundDeadline(RunningServiceRecord service, ProcessRecord process) {
        if (service.mForegroundDeadline != null) return;
        service.mForegroundDeadline = () -> {
            synchronized (ActiveServices.this) {
                synchronized (BPackageManagerService.get().getLifecycleLock()) {
                    if (mRunningTokens.get(service) != service || service.mForeground || !service.mForegroundRequired
                            || service.mOwnerProcessToken != process || BProcessManagerService.get().findProcessByPid(process.pid) != process) return;
                    com.nexbox.core.core.system.user.BUserInfo user = com.nexbox.core.core.system.user.BUserManagerService.get().getUserInfo(process.userId);
                    if (user == null || user.createTime != process.userGeneration) return;
                    boolean requested = process.requestExit("foreground_promotion_timeout");
                    com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=promotionDeadline stage=expired package=" + process.getPackageName()
                            + " userId=" + process.userId + " generation=" + process.userGeneration
                            + " exitRequested=" + requested + " processDeath=unconfirmed");
                }
            }
        };
        NexBoxCore.get().getHandler().postDelayed(service.mForegroundDeadline, 10_000L);
    }

    private static void cancelForegroundDeadline(RunningServiceRecord service) {
        if (service.mForegroundDeadline == null) return;
        NexBoxCore.get().getHandler().removeCallbacks(service.mForegroundDeadline);
        service.mForegroundDeadline = null;
    }

    public int stopService(Intent intent, String resolvedType, int userId) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null || resolveInfo.serviceInfo == null) return 0;
        return stopService(intent, resolvedType, userId, resolveInfo.serviceInfo);
    }

    int stopService(Intent intent, String resolvedType, int userId, ServiceInfo serviceInfo) {
        if (intent == null || serviceInfo == null) return 0;
        intent = explicitServiceIntent(intent, serviceInfo);
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord runningServiceRecord = findRunningServiceRecord(intent);
            if (runningServiceRecord == null) {
                return 0;
            }
            if (runningServiceRecord.mStopping) return 1;
            runningServiceRecord.mStartId.set(0);
            ProcessRecord processRecord = BProcessManagerService.get().findProcessRecord(
                    serviceInfo.packageName, serviceInfo.processName, userId);
            if (processRecord == null) {
                mRunningServiceRecords.remove(intent.getComponent());
                mRunningTokens.remove(runningServiceRecord);
                cancelForegroundDeadline(runningServiceRecord);
                return 0;
            }
            if (runningServiceRecord.mBindCount.get() > 0) return 1;
            try {
                Intent stopped = createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord);
                processRecord.bActivityThread.stopService(stopped);
                runningServiceRecord.mStopping = true;
                // Keep the token until onDestroy acknowledges it, including foreground cleanup.
                return 1;
            } catch (RemoteException failure) {
                throw new IllegalStateException("Could not stop the virtual service", failure);
            }
        }
    }

    public Intent bindService(Intent intent, final IBinder binder, String resolvedType, int userId) {
        ProcessRecord caller = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        return bindService(intent, binder, resolvedType, userId, null, 0L, caller);
    }

    Intent bindService(Intent intent, final IBinder binder, String resolvedType, int userId,
                        ProcessRecord preparedProcess, long expectedGeneration, ProcessRecord connectionOwner) {
        ConnectionOwner requestedOwner = null;
        if (binder != null) {
            requestedOwner = connectionOwner == null
                    ? ConnectionOwner.system(userId)
                    : ConnectionOwner.from(connectionOwner, userId);
            synchronized (mRunningServiceRecords) {
                if (mConnectedServices.containsKey(binder)) {
                    ConnectionOwner registeredOwner = mConnectionOwners.get(binder);
                    if (registeredOwner == null || !mConnectionDeaths.containsKey(binder)
                            || !registeredOwner.matches(connectionOwner, userId)) {
                        throw new SecurityException("Service connection belongs to another guest lifetime");
                    }
                } else if (mConnectionOwners.containsKey(binder)) {
                    throw new SecurityException("Service connection owner registry is inconsistent");
                }
            }
        }
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return intent;
        ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        intent = explicitServiceIntent(intent, serviceInfo);
        ProcessRecord processRecord;
        if (preparedProcess != null || expectedGeneration > 0L) {
            BActivityManagerService.requirePreparedProcess(preparedProcess, serviceInfo, userId, expectedGeneration);
            processRecord = preparedProcess;
        } else {
            processRecord = BProcessManagerService.get().startProcessLocked(serviceInfo.packageName,
                    serviceInfo.processName, userId, -1, Binder.getCallingPid());
        }

        if (processRecord == null) {
            if (GmsCompat.isCorePackage(serviceInfo.packageName)) return null;
            throw new RuntimeException("Unable to create " + serviceInfo.name);
        }

        synchronized (mRunningServiceRecords) {
            Map<Intent.FilterComparison, ConnectedServiceRecord> connections = null;
            boolean newConnectionRegistration = false;
            if (binder != null) {
                connections = mConnectedServices.get(binder);
                if (connections == null) {
                    if (requestedOwner == null) {
                        throw new SecurityException("Service connection owner is unavailable");
                    }
                    connections = new HashMap<>();
                    IBinder.DeathRecipient death = () -> removeConnection(binder);
                    boolean linked = false;
                    try {
                        binder.linkToDeath(death, 0);
                        linked = true;
                        mConnectedServices.put(binder, connections);
                        mConnectionDeaths.put(binder, death);
                        mConnectionOwners.put(binder, requestedOwner);
                        newConnectionRegistration = true;
                    } catch (RemoteException e) {
                        if (mConnectedServices.get(binder) == connections) mConnectedServices.remove(binder);
                        if (mConnectionDeaths.get(binder) == death) mConnectionDeaths.remove(binder);
                        if (mConnectionOwners.get(binder) == requestedOwner) mConnectionOwners.remove(binder);
                        if (linked) binder.unlinkToDeath(death, 0);
                        throw new IllegalStateException("Service connection is already dead", e);
                    } catch (RuntimeException | Error failure) {
                        if (mConnectedServices.get(binder) == connections) mConnectedServices.remove(binder);
                        if (mConnectionDeaths.get(binder) == death) mConnectionDeaths.remove(binder);
                        if (mConnectionOwners.get(binder) == requestedOwner) mConnectionOwners.remove(binder);
                        if (linked) binder.unlinkToDeath(death, 0);
                        throw failure;
                    }
                } else {
                    ConnectionOwner owner = mConnectionOwners.get(binder);
                    if (owner == null || !mConnectionDeaths.containsKey(binder)
                            || !owner.matches(connectionOwner, userId)) {
                        throw new SecurityException("Service connection belongs to another guest lifetime");
                    }
                }
            }

            RunningServiceRecord stoppedRecord = findRunningServiceRecord(intent);
            if (stoppedRecord != null && !stoppedRecord.mStopping) stoppedRecord = null;
            RunningServiceRecord existingRecord = stoppedRecord == null ? findRunningServiceRecord(intent) : null;
            ServiceInfo previousServiceInfo = existingRecord == null ? null : existingRecord.mServiceInfo;
            RunningServiceRecord runningServiceRecord = existingRecord;
            Intent.FilterComparison key = null;
            ConnectedServiceRecord previousConnection = null;
            boolean connectionChanged = false;
            try {
                if (runningServiceRecord == null) runningServiceRecord = getOrCreateRunningServiceRecord(intent);
                runningServiceRecord.mServiceInfo = serviceInfo;

                if (binder != null) {
                    key = new Intent.FilterComparison(intent);
                    previousConnection = connections.get(key);
                    if (previousConnection == null || previousConnection.mRecord != runningServiceRecord) {
                        ConnectedServiceRecord connection = new ConnectedServiceRecord();
                        connection.mRecord = runningServiceRecord;
                        connections.put(key, connection);
                        runningServiceRecord.incrementBindCountAndGet();
                        connectionChanged = true;
                    }
                }
                return createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord);
            } catch (RuntimeException | Error failure) {
                if (connectionChanged && key != null && connections != null) {
                    if (previousConnection == null) connections.remove(key);
                    else connections.put(key, previousConnection);
                    runningServiceRecord.mBindCount.updateAndGet(count -> Math.max(0, count - 1));
                }
                if (runningServiceRecord != null) {
                    if (existingRecord == null && runningServiceRecord.mBindCount.get() == 0
                            && runningServiceRecord.mStartId.get() == 0) {
                        mRunningServiceRecords.remove(intent.getComponent(), runningServiceRecord);
                        mRunningTokens.remove(runningServiceRecord);
                        if (stoppedRecord != null) mRunningServiceRecords.put(intent.getComponent(), stoppedRecord);
                    } else if (existingRecord != null) {
                        runningServiceRecord.mServiceInfo = previousServiceInfo;
                    }
                }
                if (newConnectionRegistration && binder != null) {
                    IBinder.DeathRecipient death = mConnectionDeaths.remove(binder);
                    mConnectionOwners.remove(binder);
                    if (mConnectedServices.get(binder) == connections) mConnectedServices.remove(binder);
                    if (death != null) binder.unlinkToDeath(death, 0);
                }
                throw failure;
            }
        }
    }

    public void unbindService(IBinder binder, int userId, ProcessRecord caller) {
        if (binder == null) return;
        synchronized (mRunningServiceRecords) {
            if (!mConnectedServices.containsKey(binder)) return;
            ConnectionOwner owner = mConnectionOwners.get(binder);
            if (owner == null) {
                throw new SecurityException("Service connection owner metadata is unavailable");
            }
            if (caller != null && !owner.matches(caller, userId)) {
                throw new SecurityException("Service connection belongs to another guest lifetime");
            }
            removeConnection(binder);
        }
    }

    private void removeConnection(IBinder binder) {
        synchronized (mRunningServiceRecords) {
            Map<Intent.FilterComparison, ConnectedServiceRecord> connections = mConnectedServices.remove(binder);
            IBinder.DeathRecipient death = mConnectionDeaths.remove(binder);
            mConnectionOwners.remove(binder);
            if (death != null) binder.unlinkToDeath(death, 0);
            if (connections == null) return;
            for (ConnectedServiceRecord connection : connections.values()) {
                connection.mRecord.mBindCount.updateAndGet(count -> Math.max(0, count - 1));
            }
        }
    }

    public void stopServiceToken(ComponentName className, IBinder token, int userId) {
        stopServiceTokenIfCurrent(className, token, -1, userId);
    }

    public boolean stopServiceTokenIfCurrent(ComponentName className, IBinder token, int startId, int userId) {
        RunningServiceRecord runningServiceByToken = findRunningServiceByToken(token);
        if (runningServiceByToken == null || className == null
                || findRunningServiceRecord(runningServiceByToken.mIntent) != runningServiceByToken
                || !className.equals(runningServiceByToken.mIntent.getComponent())
                || runningServiceByToken.mStartId.get() == 0
                || (startId >= 0 && startId != runningServiceByToken.mStartId.get())) return false;
        return stopService(runningServiceByToken.mIntent, null, userId) == 1;
    }

    public void stopServiceToken(ComponentName className, IBinder token, int userId,
            ProcessRecord caller) {
        if (caller != null) requireGuestServiceOwner(className, token, userId, caller);
        stopServiceToken(className, token, userId);
    }

    public boolean stopServiceTokenIfCurrent(ComponentName className, IBinder token, int startId,
            int userId, ProcessRecord caller) {
        if (caller != null) requireGuestServiceOwner(className, token, userId, caller);
        return stopServiceTokenIfCurrent(className, token, startId, userId);
    }

    private void requireGuestServiceOwner(ComponentName component, IBinder token, int userId,
            ProcessRecord caller) {
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord running = findRunningServiceByToken(token);
            if (running == null || component == null || running.mIntent == null
                    || !component.equals(running.mIntent.getComponent())
                    || running.mServiceInfo == null || running.mServiceInfo.applicationInfo == null) {
                throw new SecurityException("Service token is not registered for this component");
            }
            int serviceAppId = BUserHandle.getAppId(running.mServiceInfo.applicationInfo.uid);
            int callerAppId = BUserHandle.getAppId(caller.buid);
            if (!ProxyServiceCallbackPolicy.canStopService(
                    caller.uid, NexBoxCore.getHostUid(), caller.userId, caller.userGeneration,
                    caller.userId >= 0 && caller.userId == userId,
                    running.mOwnerUserId, running.mOwnerGeneration,
                    callerAppId, serviceAppId,
                    BProcessManagerService.get().isPackageHostedByProcess(
                            caller, running.mServiceInfo.packageName),
                    component.getPackageName(), running.mServiceInfo.packageName,
                    component.getClassName(), running.mServiceInfo.name)) {
                throw new SecurityException("Service token belongs to another guest owner");
            }
        }
    }

    public void onStartCommand(Intent proxyIntent, int userId, ProcessRecord caller) {
        requireGuestServiceProcess(proxyIntent, userId, caller);
    }

    Bundle foregroundOperation(String action, Bundle request, ProcessRecord caller) {
        Intent proxyIntent = request.getParcelable("proxyIntent");
        requireGuestServiceProcess(proxyIntent, caller.userId, caller);
        ProxyServiceRecord payload = ProxyServiceRecord.create(proxyIntent);
        RunningServiceRecord running = findRunningServiceByToken(payload.mToken);
        BActivityManagerService.requirePreparedProcess(caller, running.mServiceInfo,
                caller.userId, caller.userGeneration);
        ServiceInfo currentInfo = BPackageManagerService.get().getServiceInfo(payload.mServiceIntent.getComponent(), 0, caller.userId);
        if (currentInfo == null || !currentInfo.enabled || currentInfo.applicationInfo == null
                || !currentInfo.applicationInfo.enabled || currentInfo.applicationInfo.uid != caller.getVirtualUid()
                || !java.util.Objects.equals(currentInfo.processName, caller.processName)
                || !java.util.Objects.equals(currentInfo.applicationInfo.sourceDir, caller.info.sourceDir)
                || !java.util.Arrays.equals(currentInfo.applicationInfo.splitSourceDirs, caller.info.splitSourceDirs)) {
            throw new SecurityException("Foreground service code lifetime changed");
        }
        if ("attach".equals(action)) {
            IBinder proxy = request.getBinder("proxyToken");
            if (proxy == null || proxy.equals(payload.mToken) || proxy.equals(caller)
                    || !proxy.isBinderAlive() || running.mProxyToken != null && !running.mProxyToken.equals(proxy)) {
                throw new SecurityException("Foreground framework service token mismatch");
            }
            for (RunningServiceRecord other : mRunningServiceRecords.values()) {
                if (other.mOwnerProcessToken == caller && other.mProxyToken != null && !other.mProxyToken.equals(proxy)) {
                    throw new SecurityException("Foreground proxy process token changed");
                }
            }
            running.mProxyToken = proxy;
            Bundle result = new Bundle();
            result.putBoolean("foregroundRequired", running.mForegroundRequired && !running.mForeground);
            return result;
        }
        if (running.mProxyToken == null || !running.mProxyToken.isBinderAlive()) {
            throw new SecurityException("Foreground framework service is not attached");
        }
        if ("queryType".equals(action)) {
            if (!running.mForegroundConfirmed) throw new IllegalStateException("Foreground system state is unconfirmed");
            boolean anyForeground = false;
            for (RunningServiceRecord other : mRunningTokens.values()) {
                if (other.mOwnerProcessToken == caller && other.mForeground) anyForeground = true;
            }
            requireSystemForegroundType(caller, running.mProxyToken,
                    anyForeground ? VirtualForegroundServicePolicy.DATA_SYNC : 0);
            Bundle result = new Bundle();
            result.putInt("type", running.mForeground ? VirtualForegroundServicePolicy.DATA_SYNC : 0);
            return result;
        }
        if ("prepare".equals(action)) {
            if (running.mForegroundReceipt != null) throw new IllegalStateException("Foreground operation is already pending");
            int id = request.getInt("id");
            if (id != 0) for (RunningServiceRecord other : mRunningTokens.values()) {
                if (other.mOwnerProcessToken == caller && !other.mForegroundConfirmed) {
                    throw new IllegalStateException("Foreground proxy state must be resolved by teardown");
                }
            }
            int flags = request.getInt("flags");
            VirtualForegroundServicePolicy.requireStopFlags(flags);
            Notification notification = request.getParcelable("notification");
            if (id != 0 && flags != 0 || id == 0 && notification != null) {
                throw new IllegalArgumentException("Malformed foreground promotion/demotion");
            }
            int type = 0;
            Notification mapped = null;
            if (id != 0) {
                if (running.mStopping) throw new SecurityException("A stopping service cannot become foreground");
                if (notification == null) throw new IllegalArgumentException("Foreground notification is required");
                type = requireForegroundPermissions(caller, currentInfo, request.getInt("type"));
                com.nexbox.core.core.system.notification.BNotificationManagerService.get().requireForegroundCapacity();
                mapped = com.nexbox.core.core.system.notification.BNotificationManagerService.get()
                        .prepareForegroundNotification(caller, notification);
                if (running.mForegroundNotificationId == 0) {
                    for (RunningServiceRecord other : mRunningTokens.values()) {
                        if (other.mOwnerProcessToken == caller && other.mForegroundNotificationId != 0) {
                            running.mForegroundNotificationId = other.mForegroundNotificationId;
                            break;
                        }
                    }
                }
                if (running.mForegroundNotificationId == 0) {
                    int candidate;
                    do {
                        candidate = NEXT_FOREGROUND_ID.incrementAndGet();
                        if (candidate <= 0) throw new IllegalStateException("Foreground notification IDs exhausted");
                    } while (com.nexbox.core.core.system.notification.BNotificationManagerService.get()
                            .isUntaggedNotificationIdInUse(candidate));
                    running.mForegroundNotificationId = candidate;
                }
            }
            running.mForegroundReceipt = new Binder();
            running.mPendingForeground = id != 0;
            running.mPendingGuestNotificationId = id;
            Bundle result = new Bundle();
            result.putBinder("receipt", running.mForegroundReceipt);
            result.putInt("notificationId", running.mForegroundNotificationId);
            result.putInt("type", type);
            result.putParcelable("notification", mapped);
            return result;
        }
        if ("commit".equals(action) || "abort".equals(action)) {
            if ("abort".equals(action) && request.getBoolean("uncertain")) {
                for (RunningServiceRecord other : mRunningTokens.values()) {
                    if (other.mOwnerProcessToken == caller) other.mForegroundConfirmed = false;
                }
                if (running.mForegroundReceipt != null && running.mForegroundReceipt.equals(request.getBinder("receipt"))) {
                    running.mForegroundReceipt = null;
                }
                com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=setForeground stage=unconfirmed package=" + caller.getPackageName()
                        + " userId=" + caller.userId + " generation=" + caller.userGeneration);
                return new Bundle();
            }
            if (running.mForegroundReceipt == null
                    || !running.mForegroundReceipt.equals(request.getBinder("receipt"))) {
                throw new SecurityException("Foreground completion receipt is stale");
            }
            if ("commit".equals(action)) {
                IBinder representativeToken = request.getBinder("representativeToken");
                RunningServiceRecord representative = representativeToken == null ? null : findRunningServiceByToken(representativeToken);
                if (representativeToken != null && (representative == null || representative.mOwnerProcessToken != caller
                        || !(representative == running ? running.mPendingForeground : representative.mForeground))) {
                    throw new SecurityException("Foreground notification representative is not owned");
                }
                if (representative == null) for (RunningServiceRecord other : mRunningTokens.values()) {
                    if (other.mOwnerProcessToken == caller && (other == running ? running.mPendingForeground : other.mForeground)) {
                        throw new SecurityException("Foreground completion omitted an active service");
                    }
                }
                // AOSP may return from setServiceForeground without promoting (AppOps /
                // background admission). A client receipt alone is not a system state check.
                requireSystemForegroundType(caller, running.mProxyToken,
                        representative == null ? 0 : VirtualForegroundServicePolicy.DATA_SYNC);
                running.mForeground = running.mPendingForeground;
                for (RunningServiceRecord other : mRunningTokens.values()) {
                    if (other.mOwnerProcessToken == caller) other.mForegroundConfirmed = true;
                }
                if (running.mForeground) {
                    running.mForegroundRequired = false;
                    cancelForegroundDeadline(running);
                    running.mGuestNotificationId = running.mPendingGuestNotificationId;
                }
                if (representative != null) {
                    com.nexbox.core.core.system.notification.BNotificationManagerService.get().rememberForeground(
                            caller, representative.mForegroundNotificationId, representative.mGuestNotificationId, false);
                } else {
                    com.nexbox.core.core.system.notification.BNotificationManagerService.get().finishForeground(
                            caller, running.mForegroundNotificationId, request.getInt("flags"));
                    if (request.getInt("flags") == android.app.Service.STOP_FOREGROUND_DETACH) {
                        int detachedId = running.mForegroundNotificationId;
                        for (RunningServiceRecord other : mRunningTokens.values()) {
                            if (other.mOwnerProcessToken == caller && other.mForegroundNotificationId == detachedId) {
                                other.mForegroundNotificationId = 0;
                            }
                        }
                    }
                }
                com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=setForeground stage=systemReturned package=" + caller.getPackageName()
                        + " userId=" + caller.userId + " generation=" + caller.userGeneration
                        + " foreground=" + running.mForeground + " systemTypeVerified=true");
            }
            running.mForegroundReceipt = null;
            return new Bundle();
        }
        throw new UnsupportedOperationException("Unknown foreground service operation");
    }

    private void requireSystemForegroundType(ProcessRecord owner, IBinder proxyToken, int expected) {
        int actual;
        try {
            actual = readSystemForegroundType(owner, proxyToken);
        } catch (RuntimeException failure) {
            markForegroundUnconfirmed(owner);
            throw failure;
        }
        if (actual != expected) {
            markForegroundUnconfirmed(owner);
            com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=verifySystemType stage=mismatch package="
                    + owner.getPackageName() + " userId=" + owner.userId + " generation=" + owner.userGeneration
                    + " expectedType=" + expected + " actualType=" + actual);
            throw new IllegalStateException("System foreground service type was not confirmed");
        }
    }

    private void markForegroundUnconfirmed(ProcessRecord owner) {
        for (RunningServiceRecord other : mRunningTokens.values()) {
            if (other.mOwnerProcessToken == owner) other.mForegroundConfirmed = false;
        }
    }

    private static int readSystemForegroundType(ProcessRecord owner, IBinder proxyToken) {
        try {
            java.lang.reflect.Method method = systemForegroundType;
            if (method == null) {
                Class<?> contract = Class.forName("android.app.IActivityManager", false, IBinder.class.getClassLoader());
                method = org.lsposed.hiddenapibypass.HiddenApiBypass.getDeclaredMethod(contract,
                        "getForegroundServiceType", ComponentName.class, IBinder.class);
                if (method.getReturnType() != int.class || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                    throw new NoSuchMethodException("Unsupported system foreground type contract");
                }
                method.setAccessible(true);
                systemForegroundType = method;
            }
            long identity = Binder.clearCallingIdentity();
            try {
                Object platform = black.android.app.BRActivityManagerNative.get().getDefault();
                if (platform == null) throw new IllegalStateException("System activity manager unavailable");
                return (Integer) method.invoke(platform, new ComponentName(NexBoxCore.getHostPkg(),
                        ProxyManifest.getProxyService(owner.bpid)), proxyToken);
            } finally { Binder.restoreCallingIdentity(identity); }
        } catch (java.lang.reflect.InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new IllegalStateException("System foreground type query failed", cause);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("System foreground type contract unavailable", failure);
        }
    }

    private static int requireForegroundPermissions(ProcessRecord owner, ServiceInfo info, int requestedType) {
        if (owner == null || info == null || info.applicationInfo == null || !info.enabled || !info.applicationInfo.enabled) {
            throw new SecurityException("Foreground service owner is unavailable");
        }
        int type = VirtualForegroundServicePolicy.resolveType(requestedType, info.getForegroundServiceType());
        if (!BActivityManagerService.get().hasVirtualPermission(owner, "android.permission.FOREGROUND_SERVICE")
                || info.applicationInfo.targetSdkVersion >= 34 && !BActivityManagerService.get()
                        .hasVirtualPermission(owner, "android.permission.FOREGROUND_SERVICE_DATA_SYNC")) {
            com.nexbox.core.fake.service.ServiceContractDiagnostics.record("ForegroundService", "authorize", "rejected",
                    "guest_foreground_permission_not_granted");
            throw new SecurityException("Foreground service permission is not granted to this guest");
        }
        return type;
    }

    public void onServiceDestroy(Intent proxyIntent, int userId, ProcessRecord caller) {
        requireGuestServiceProcess(proxyIntent, userId, caller);
        if (proxyIntent == null)
            return;
        ProxyServiceRecord proxyServiceRecord = ProxyServiceRecord.create(proxyIntent);
        if (proxyServiceRecord.mServiceIntent == null || proxyServiceRecord.mToken == null) return;
        proxyIntent = proxyServiceRecord.mServiceIntent;
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord current = findRunningServiceByToken(proxyServiceRecord.mToken);
            if (current != proxyServiceRecord.mToken) return;
            mRunningServiceRecords.remove(proxyIntent.getComponent(), current);
            mRunningTokens.remove(current);
            cancelForegroundDeadline(current);
            boolean stillUsed = false;
            for (RunningServiceRecord other : mRunningTokens.values()) {
                if (other.mOwnerProcessToken == caller) { stillUsed = true; break; }
            }
            if (!stillUsed) {
                com.nexbox.core.core.system.notification.BNotificationManagerService.get().cleanupForegroundProcess(caller);
                long identity = Binder.clearCallingIdentity();
                try {
                    NexBoxCore.getContext().stopService(new Intent().setComponent(new ComponentName(
                            NexBoxCore.getHostPkg(), ProxyManifest.getProxyService(caller.bpid))));
                } finally { Binder.restoreCallingIdentity(identity); }
            }
        }
    }

    public UnbindRecord onServiceUnbind(Intent proxyIntent, int userId, ProcessRecord caller) throws RemoteException {
        requireGuestServiceProcess(proxyIntent, userId, caller);
        if (proxyIntent == null)
            return null;
        ProxyServiceRecord proxyServiceRecord = ProxyServiceRecord.create(proxyIntent);
        if (proxyServiceRecord.mServiceIntent == null || proxyServiceRecord.mToken == null) return null;
        ComponentName component = proxyServiceRecord.mServiceIntent.getComponent();

        RunningServiceRecord runningServiceRecord = findRunningServiceRecord(proxyServiceRecord.mServiceIntent);
        if (runningServiceRecord == null || runningServiceRecord != proxyServiceRecord.mToken)
            return null;
        UnbindRecord record = new UnbindRecord();
        record.setComponentName(component);
        record.setBindCount(runningServiceRecord.mBindCount.get());
        record.setStartId(runningServiceRecord.mStartId.get());
        return record;
    }

    private void requireGuestServiceProcess(Intent proxyIntent, int userId, ProcessRecord caller) {
        if (caller == null || proxyIntent == null) {
            throw new SecurityException("A live guest service process is required");
        }
        ProxyServiceRecord payload = ProxyServiceRecord.create(proxyIntent);
        ComponentName payloadComponent = payload.mServiceIntent == null
                ? null : payload.mServiceIntent.getComponent();
        if (payloadComponent == null || payload.mServiceInfo == null
                || payload.mServiceInfo.applicationInfo == null) {
            throw new SecurityException("Service lifecycle metadata is unavailable");
        }
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord owner = findRunningServiceByToken(payload.mToken);
            if (owner == null || owner != payload.mToken || owner.mServiceInfo == null
                    || owner.mServiceInfo.applicationInfo == null || owner.mIntent == null
                    || !owner.mStopping && findRunningServiceRecord(payload.mServiceIntent) != owner) {
                throw new SecurityException("Service lifecycle token is stale");
            }
            boolean processStillRegistered = BProcessManagerService.get()
                    .findProcessByPid(Binder.getCallingPid()) == caller;
            boolean clientBinderAlive = caller.bActivityThread != null
                    && caller.bActivityThread.asBinder().isBinderAlive();
            int payloadUserId = BUserHandle.getUserId(payload.mServiceInfo.applicationInfo.uid);
            int ownerUserId = BUserHandle.getUserId(owner.mServiceInfo.applicationInfo.uid);
            if (!ProxyServiceCallbackPolicy.isCurrentServiceProcess(
                    Binder.getCallingUid(), NexBoxCore.getHostUid(), Binder.getCallingPid(),
                    caller.uid, caller.pid, processStillRegistered, clientBinderAlive,
                    caller.userId, caller.userGeneration, payload.mUserId,
                    payload.mUserGeneration, owner.mOwnerUserId, owner.mOwnerGeneration,
                    caller, payload.mProcessToken, owner.mOwnerProcessToken,
                    BUserHandle.getAppId(caller.buid),
                    BUserHandle.getAppId(owner.mServiceInfo.applicationInfo.uid),
                    BProcessManagerService.get().isPackageHostedByProcess(
                            caller, owner.mServiceInfo.packageName),
                    payload.mServiceInfo.packageName, owner.mServiceInfo.packageName,
                    payload.mServiceInfo.name, owner.mServiceInfo.name,
                    payload.mServiceInfo.processName, owner.mServiceInfo.processName)
                    || payloadUserId != userId || ownerUserId != userId
                    || !payloadComponent.equals(owner.mIntent.getComponent())) {
                throw new SecurityException("Service lifecycle callback owner mismatch");
            }
        }
    }

    private Intent createStubServiceIntent(Intent targetIntent, ServiceInfo serviceInfo, ProcessRecord processRecord, RunningServiceRecord runningServiceRecord) {
        runningServiceRecord.mOwnerProcessToken = processRecord;
        runningServiceRecord.mOwnerUserId = processRecord.userId;
        runningServiceRecord.mOwnerGeneration = processRecord.userGeneration;
        Intent stub = new Intent();
        ComponentName stubComp = new ComponentName(NexBoxCore.getHostPkg(), ProxyManifest.getProxyService(processRecord.bpid));
        stub.setComponent(stubComp);
        stub.setAction(UUID.randomUUID().toString());
        ProxyServiceRecord.saveStub(stub, targetIntent, serviceInfo, runningServiceRecord, processRecord.userId,
                runningServiceRecord.mStartId.get(), processRecord.userGeneration, processRecord);
        return stub;
    }

    private RunningServiceRecord getOrCreateRunningServiceRecord(Intent intent) {
        RunningServiceRecord runningServiceRecord = findRunningServiceRecord(intent);
        if (runningServiceRecord == null || runningServiceRecord.mStopping) {
            runningServiceRecord = new RunningServiceRecord();
            runningServiceRecord.mIntent = intent;
            mRunningServiceRecords.put(intent.getComponent(), runningServiceRecord);
            mRunningTokens.put(runningServiceRecord, runningServiceRecord);
        }
        return runningServiceRecord;
    }

    void processRetired(ProcessRecord owner) {
        synchronized (mRunningServiceRecords) {
            for (RunningServiceRecord record : new ArrayList<>(mRunningTokens.values())) {
                if (record.mOwnerProcessToken != owner) continue;
                mRunningTokens.remove(record);
                mRunningServiceRecords.remove(record.mIntent.getComponent(), record);
                cancelForegroundDeadline(record);
            }
        }
    }

    private RunningServiceRecord findRunningServiceRecord(Intent intent) {
        return intent == null ? null : mRunningServiceRecords.get(intent.getComponent());
    }

    private static Intent explicitServiceIntent(Intent intent, ServiceInfo info) {
        return new Intent(intent).setComponent(new ComponentName(info.packageName, info.name));
    }

    private RunningServiceRecord findRunningServiceByToken(IBinder token) {
        return mRunningTokens.get(token);
    }

    public RunningServiceInfo getRunningServiceInfo(String callerPackage, int userId, long userGeneration) {
        Map<ComponentName, RunningServiceRecord> snapshot;
        List<ServiceInfo> services = new ArrayList<>();
        synchronized (this) {
            snapshot = new HashMap<>(mRunningServiceRecords);
            for (RunningServiceRecord record : snapshot.values()) services.add(new ServiceInfo(record.mServiceInfo));
        }
        RunningServiceInfo info = new RunningServiceInfo();
        info.mRunningServiceInfoList = BProcessManagerService.get()
                .getRunningServicesAsUser(callerPackage, userId, userGeneration, services);
        synchronized (this) {
            info.mRunningServiceInfoList.removeIf(service -> mRunningServiceRecords.get(service.service) != snapshot.get(service.service));
            for (android.app.ActivityManager.RunningServiceInfo service : info.mRunningServiceInfoList) {
                RunningServiceRecord record = snapshot.get(service.service);
                service.foreground = record != null && record.mForeground && record.mForegroundConfirmed;
            }
        }
        return info;
    }

    public IBinder peekService(Intent intent, String resolvedType, int userId) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return null;
        return peekService(intent, userId, resolveInfo.serviceInfo);
    }

    IBinder peekService(Intent intent, int userId, ServiceInfo serviceInfo) {
        if (intent == null || serviceInfo == null) return null;
        Intent explicit = explicitServiceIntent(intent, serviceInfo);
        ProcessRecord processRecord =
                BProcessManagerService.get().findProcessRecord(serviceInfo.packageName, serviceInfo.processName, userId);
        if (processRecord == null)
            return null;
        try {
            return processRecord.bActivityThread.peekService(explicit);
        } catch (RemoteException e) {
            Slog.e("ActiveServices", "Container operation failed", e);
        }
        return null;
    }

    private ResolveInfo resolveService(Intent intent, String resolvedType, int userId) {
        return BPackageManagerService.get().resolveService(intent, 0, resolvedType, userId);
    }

    public static class RunningServiceRecord extends IEmpty.Stub {
        
        private final AtomicInteger mStartId = new AtomicInteger(0);
        private final AtomicInteger mNextStartId = new AtomicInteger(0);
        private final AtomicInteger mBindCount = new AtomicInteger(0);
        

        private ServiceInfo mServiceInfo;
        private Intent mIntent;
        private IBinder mOwnerProcessToken;
        private int mOwnerUserId = -1;
        private long mOwnerGeneration;
        private IBinder mProxyToken;
        private boolean mForegroundRequired;
        private boolean mForeground;
        private int mForegroundNotificationId;
        private IBinder mForegroundReceipt;
        private boolean mPendingForeground;
        private boolean mForegroundConfirmed = true;
        private boolean mStopping;
        private int mGuestNotificationId;
        private int mPendingGuestNotificationId;
        private Runnable mForegroundDeadline;

        public int decrementBindCountAndGet() {
            return mBindCount.decrementAndGet();
        }

        public int incrementBindCountAndGet() {
            return mBindCount.incrementAndGet();
        }
    }

    public static class ConnectedServiceRecord {
        private RunningServiceRecord mRecord;
    }

    private static final class ConnectionOwner {
        final int appId;
        final int userId;
        final long generation;
        final boolean systemManaged;

        static ConnectionOwner from(ProcessRecord process, int expectedUserId) {
            if (process == null || process.buid < 0 || process.userId != expectedUserId
                    || process.userGeneration <= 0L) {
                throw new SecurityException("Invalid service connection owner");
            }
            return new ConnectionOwner(process.buid, process.userId, process.userGeneration, false);
        }

        boolean matches(ProcessRecord process, int expectedUserId) {
            if (systemManaged) {
                return process == null && userId == expectedUserId;
            }
            return process != null && ServiceConnectionOwnerPolicy.matches(
                    appId, userId, generation, process.buid, process.userId,
                    process.userGeneration, expectedUserId);
        }

        private ConnectionOwner(int appId, int userId, long generation, boolean systemManaged) {
            this.appId = appId;
            this.userId = userId;
            this.generation = generation;
            this.systemManaged = systemManaged;
        }

        static ConnectionOwner system(int userId) {
            return new ConnectionOwner(-1, userId, 0L, true);
        }
    }
}
