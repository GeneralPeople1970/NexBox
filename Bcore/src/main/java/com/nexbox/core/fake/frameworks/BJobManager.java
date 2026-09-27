package com.nexbox.core.fake.frameworks;

import com.nexbox.core.utils.Slog;

import android.app.job.JobInfo;
import android.os.RemoteException;

import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.ServiceManager;
import com.nexbox.core.core.system.am.IBJobManagerService;
import com.nexbox.core.entity.JobRecord;


public class BJobManager extends CoreServiceManager<IBJobManagerService> {
    private static final BJobManager sJobManager = new BJobManager();

    public static BJobManager get() {
        return sJobManager;
    }

    @Override
    protected String getServiceName() {
        return ServiceManager.JOB_MANAGER;
    }

    public JobInfo schedule(JobInfo info) {
        try {
            return getService().schedule(info, BActivityThread.getUserId());
        } catch (RemoteException e) {
            Slog.e("BJobManager", "Container operation failed", e);
        }
        return null;
    }

    public JobRecord queryJobRecord(String processName, int jobId) {
        try {
            return getService().queryJobRecord(processName, jobId, BActivityThread.getUserId());
        } catch (RemoteException e) {
            Slog.e("BJobManager", "Container operation failed", e);
        }
        return null;
    }

    public void cancelAll(String processName) {
        try {
            getService().cancelAll(processName, BActivityThread.getUserId());
        } catch (RemoteException e) {
            Slog.e("BJobManager", "Container operation failed", e);
        }
    }

    public int cancel(String processName, int jobId) {
        try {
            return getService().cancel(processName, jobId, BActivityThread.getUserId());
        } catch (RemoteException e) {
            Slog.e("BJobManager", "Container operation failed", e);
        }
        return -1;
    }
}
