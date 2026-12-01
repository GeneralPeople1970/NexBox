package com.nexbox.core.core.system.am;

import com.nexbox.core.utils.Slog;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;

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
        if (requireForeground) {
            Slog.w(TAG, "action=startService stage=rejected reason=foreground_service_lifecycle_unsupported");
            throw new UnsupportedOperationException("Guest foreground services are unsupported");
        }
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
        boolean existed = findRunningServiceRecord(intent) != null;
        RunningServiceRecord runningServiceRecord = getOrCreateRunningServiceRecord(intent);
        runningServiceRecord.mServiceInfo = serviceInfo;
        int previousStartId = runningServiceRecord.mStartId.get();
        runningServiceRecord.mStartId.set(runningServiceRecord.mNextStartId.incrementAndGet());
        final Intent stubServiceIntent = createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord);
        boolean accepted = false;
        long identity = Binder.clearCallingIdentity();
        try {
            ComponentName receipt = NexBoxCore.getContext().startService(stubServiceIntent);
            accepted = receipt != null;
            Slog.d(TAG, "action=startService stage=systemReceipt package=" + serviceInfo.packageName
                    + " service=" + serviceInfo.name + " userId=" + userId + " accepted=" + accepted);
            return accepted ? new ComponentName(serviceInfo.packageName, serviceInfo.name) : null;
        } finally {
            Binder.restoreCallingIdentity(identity);
            if (!accepted) {
                runningServiceRecord.mStartId.set(previousStartId);
                if (!existed) {
                    mRunningServiceRecords.remove(intent.getComponent());
                    mRunningTokens.remove(runningServiceRecord);
                }
            }
        }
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
            runningServiceRecord.mStartId.set(0);
            ProcessRecord processRecord = BProcessManagerService.get().findProcessRecord(
                    serviceInfo.packageName, serviceInfo.processName, userId);
            if (processRecord == null) {
                mRunningServiceRecords.remove(intent.getComponent());
                mRunningTokens.remove(runningServiceRecord);
                return 0;
            }
            if (runningServiceRecord.mBindCount.get() > 0) return 1;
            try {
                Intent stopped = createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord);
                processRecord.bActivityThread.stopService(stopped);
                mRunningServiceRecords.remove(intent.getComponent(), runningServiceRecord);
                mRunningTokens.remove(runningServiceRecord);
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

            RunningServiceRecord existingRecord = findRunningServiceRecord(intent);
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

    public void onServiceDestroy(Intent proxyIntent, int userId, ProcessRecord caller) {
        requireGuestServiceProcess(proxyIntent, userId, caller);
        if (proxyIntent == null)
            return;
        ProxyServiceRecord proxyServiceRecord = ProxyServiceRecord.create(proxyIntent);
        if (proxyServiceRecord.mServiceIntent == null || proxyServiceRecord.mToken == null) return;
        proxyIntent = proxyServiceRecord.mServiceIntent;
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord current = findRunningServiceRecord(proxyIntent);
            if (current != proxyServiceRecord.mToken) return;
            if (mRunningServiceRecords.remove(proxyIntent.getComponent(), current)) {
                mRunningTokens.remove(current);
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
            RunningServiceRecord owner = findRunningServiceRecord(payload.mServiceIntent);
            if (owner == null || owner != payload.mToken || owner.mServiceInfo == null
                    || owner.mServiceInfo.applicationInfo == null || owner.mIntent == null) {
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
        if (runningServiceRecord == null) {
            runningServiceRecord = new RunningServiceRecord();
            runningServiceRecord.mIntent = intent;
            mRunningServiceRecords.put(intent.getComponent(), runningServiceRecord);
            mRunningTokens.put(runningServiceRecord, runningServiceRecord);
        }
        return runningServiceRecord;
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
