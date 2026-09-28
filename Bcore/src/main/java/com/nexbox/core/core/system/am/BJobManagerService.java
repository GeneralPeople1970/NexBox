package com.nexbox.core.core.system.am;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Parcel;
import android.os.PersistableBundle;
import android.os.RemoteException;
import android.text.TextUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import black.android.app.job.BRJobInfo;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.GmsCompat;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ISystemService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserInfo;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.user.UserResourceNamespace;
import com.nexbox.core.entity.JobRecord;
import com.nexbox.core.proxy.ProxyManifest;


public class BJobManagerService extends IBJobManagerService.Stub implements ISystemService {
    private static final BJobManagerService sService = new BJobManagerService();
    public static final String EXTRA_JOB_OWNER = "nexbox.virtual.job.owner";
    public static final String EXTRA_JOB_USER_ID = "nexbox.virtual.job.userId";
    public static final String EXTRA_JOB_USER_GENERATION = "nexbox.virtual.job.userGeneration";

    
    private final Map<String, JobRecord> mJobRecords = new java.util.concurrent.ConcurrentHashMap<>();

    public static BJobManagerService get() {
        return sService;
    }

    @Override
    public JobInfo schedule(JobInfo info, int userId) throws RemoteException {
        ComponentName componentName = info.getService();
        Intent intent = new Intent();
        intent.setComponent(componentName);
        ResolveInfo resolveInfo = BPackageManagerService.get().resolveService(intent, PackageManager.GET_META_DATA, null, userId);
        if (resolveInfo == null) {
            return info;
        }
        ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        ProcessRecord processRecord = BProcessManagerService.get().findProcessRecord(serviceInfo.packageName, serviceInfo.processName, userId);
        if (processRecord == null || GmsCompat.isCorePackage(serviceInfo.packageName)) {
            processRecord = BProcessManagerService.get().
                    startProcessLocked(serviceInfo.packageName, serviceInfo.processName, userId, -1, Binder.getCallingPid());
            if (processRecord == null) {
                if (GmsCompat.isCorePackage(serviceInfo.packageName)) return null;
                throw new RuntimeException(
                        "Unable to create Process " + serviceInfo.processName);
            }
        }
        return scheduleJob(processRecord, info, serviceInfo);
    }

    @Override
    public JobRecord queryJobRecord(String processName, int jobId, int userId) throws RemoteException {
        String key = formatKey(processName, jobId, userId);
        JobRecord record = mJobRecords.get(key);
        BUserInfo user = BUserManagerService.get().getUserInfo(userId);
        if (record == null || user == null || !isOwnedProxyJob(record.mJobInfo, userId) ||
                record.mJobInfo.getExtras().getLong(EXTRA_JOB_USER_GENERATION, 0L) != user.createTime) {
            if (record != null) mJobRecords.remove(key, record);
            return null;
        }
        return record;
    }

    public JobInfo scheduleJob(ProcessRecord processRecord, JobInfo info, ServiceInfo serviceInfo) {
        BUserInfo user = BUserManagerService.get().getUserInfo(processRecord.userId);
        if (user == null || user.createTime <= 0 || user.id < 0) {
            throw new IllegalStateException("Virtual job user no longer exists");
        }
        // Parcel-copy all constraints and the PersistableBundle, rather than mutating the
        // application's extras or rebuilding a JobInfo and losing newer OS constraints.
        JobInfo proxyInfo = copyJobInfo(info);
        if (GmsCompat.isCorePackage(serviceInfo.packageName) && proxyInfo.getId() != info.getId()) {
            throw new IllegalStateException("Google JobInfo parcel copy changed the job ID");
        }
        PersistableBundle ownedExtras = proxyInfo.getExtras();
        ownedExtras.putString(EXTRA_JOB_OWNER, NexBoxCore.getHostPkg());
        ownedExtras.putInt(EXTRA_JOB_USER_ID, user.id);
        ownedExtras.putLong(EXTRA_JOB_USER_GENERATION, user.createTime);
        BRJobInfo.get(proxyInfo)._set_service(new ComponentName(NexBoxCore.getHostPkg(),
                ProxyManifest.getProxyJobService(processRecord.bpid)));
        if (!isOwnedProxyJob(proxyInfo, user.id) ||
                proxyInfo.getExtras().getLong(EXTRA_JOB_USER_GENERATION, 0L) != user.createTime) {
            throw new IllegalStateException("Could not attach virtual job ownership");
        }
        JobRecord jobRecord = new JobRecord();
        jobRecord.mJobInfo = proxyInfo;
        jobRecord.mServiceInfo = serviceInfo;

        mJobRecords.put(formatKey(processRecord.processName, info.getId(), processRecord.userId), jobRecord);
        return proxyInfo;
    }

    @Override
    public void cancelAll(String processName, int userId) throws RemoteException {
        if (TextUtils.isEmpty(processName)) return;
        for (String key : mJobRecords.keySet()) {
            if (key.startsWith(userId + ":" + processName + "_")) {
                JobRecord jobRecord = mJobRecords.get(key);
                
            }
        }
    }

    @Override
    public int cancel(String processName, int jobId, int userId) throws RemoteException {
        return jobId;
    }

    private String formatKey(String processName, int jobId, int userId) {
        return userId + ":" + processName + "_" + jobId;
    }

    public void removeUser(int userId) {
        if (userId < 0) return;
        JobScheduler scheduler = Objects.requireNonNull(
                NexBoxCore.getContext().getSystemService(JobScheduler.class));
        // OS jobs survive the backend process. Only ownership stored with the actual OS
        // job is authoritative: bare/legacy job IDs can collide with another user's job.
        for (JobInfo info : Objects.requireNonNull(scheduler.getAllPendingJobs())) {
            if (isOwnedProxyJob(info, userId)) scheduler.cancel(info.getId());
        }
        mJobRecords.keySet().removeIf(key -> key.startsWith(userId + ":"));
    }

    private static JobInfo copyJobInfo(JobInfo info) {
        Parcel parcel = Parcel.obtain();
        try {
            info.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return JobInfo.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private static boolean isOwnedProxyJob(JobInfo info, int userId) {
        if (info == null || info.getService() == null) return false;
        String hostPackage = NexBoxCore.getHostPkg();
        if (!hostPackage.equals(info.getService().getPackageName())) return false;
        boolean proxyService = false;
        for (int index = 0; index < ProxyManifest.FREE_COUNT; index++) {
            if (ProxyManifest.getProxyJobService(index).equals(info.getService().getClassName())) {
                proxyService = true;
                break;
            }
        }
        if (!proxyService) return false;
        PersistableBundle extras = info.getExtras();
        return extras != null && hostPackage.equals(extras.getString(EXTRA_JOB_OWNER)) &&
                UserResourceNamespace.validOwner(extras.getInt(EXTRA_JOB_USER_ID, -1),
                        extras.getLong(EXTRA_JOB_USER_GENERATION, 0L), userId);
    }

    @Override
    public void systemReady() {

    }
}
