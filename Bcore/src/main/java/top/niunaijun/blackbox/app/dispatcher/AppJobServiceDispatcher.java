package top.niunaijun.blackbox.app.dispatcher;

import top.niunaijun.blackbox.utils.Slog;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.res.Configuration;
import android.os.PersistableBundle;

import java.util.HashMap;
import java.util.Map;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.system.am.BJobManagerService;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.core.system.user.IBUserManagerService;
import top.niunaijun.blackbox.core.system.user.UserResourceNamespace;
import top.niunaijun.blackbox.entity.JobRecord;
import top.niunaijun.blackbox.fake.frameworks.BUserManager;


public class AppJobServiceDispatcher {
    private static final AppJobServiceDispatcher sServiceDispatcher = new AppJobServiceDispatcher();
    private final Map<Integer, JobRecord> mJobRecords = new HashMap<>();

    public static AppJobServiceDispatcher get() {
        return sServiceDispatcher;
    }

    public boolean onStartJob(JobParameters params) {
        try {
            if (!belongsToCurrentUser(params)) return false;
            JobService jobService = getJobService(params.getJobId());
            if (jobService == null)
                return false;
            return jobService.onStartJob(params);
        } catch (Exception e) {
            Slog.e("AppJobServiceDispatcher", "Container operation failed", e);
        }
        return false;
    }

    public boolean onStopJob(JobParameters params) {
        if (!belongsToCurrentUser(params)) return false;
        JobService jobService = getJobService(params.getJobId());
        if (jobService == null)
            return false;
        boolean b = jobService.onStopJob(params);
        jobService.onDestroy();
        synchronized (mJobRecords) {
            mJobRecords.remove(params.getJobId());
        }
        return b;
    }

    public void onConfigurationChanged(Configuration newConfig) {
        for (JobRecord jobRecord : mJobRecords.values()) {
            if (jobRecord.mJobService != null) {
                jobRecord.mJobService.onConfigurationChanged(newConfig);
            }
        }
    }

    public void onDestroy() {





    }

    public void onLowMemory() {
        for (JobRecord jobRecord : mJobRecords.values()) {
            if (jobRecord.mJobService != null) {
                jobRecord.mJobService.onLowMemory();
            }
        }
    }

    public void onTrimMemory(int level) {
        for (JobRecord jobRecord : mJobRecords.values()) {
            if (jobRecord.mJobService != null) {
                jobRecord.mJobService.onTrimMemory(level);
            }
        }
    }

    JobService getJobService(int jobId) {
        synchronized (mJobRecords) {
            JobRecord jobRecord = mJobRecords.get(jobId);
            if (jobRecord != null && jobRecord.mJobService != null) {
                return jobRecord.mJobService;
            }
            try {
                JobRecord record = BlackBoxCore.getBJobManager().queryJobRecord(BlackBoxCore.getAppProcessName(), jobId);
                record.mJobService = BlackBoxCore.currentActivityThread().createJobService(record.mServiceInfo);
                if (record.mJobService == null)
                    return null;
                mJobRecords.put(jobId, record);
                return record.mJobService;
            } catch (Throwable t) {
                Slog.e("AppJobServiceDispatcher", "Container operation failed", t);
            }
            return null;
        }
    }

    /** Check before looking up jobId: an old OS callback must not reuse a new user's cache. */
    private boolean belongsToCurrentUser(JobParameters params) {
        if (params == null) return false;
        try {
            PersistableBundle extras = params.getExtras();
            int userId = BActivityThread.getUserId();
            if (extras == null || !BlackBoxCore.getHostPkg().equals(
                    extras.getString(BJobManagerService.EXTRA_JOB_OWNER))) return false;
            long generation = extras.getLong(BJobManagerService.EXTRA_JOB_USER_GENERATION, 0L);
            if (!UserResourceNamespace.validOwner(extras.getInt(BJobManagerService.EXTRA_JOB_USER_ID, -1),
                    generation, userId)) return false;
            // This code runs in the guest process; only the real user service's snapshot
            // is authoritative, never the guest's empty server-side singleton.
            IBUserManagerService users = BUserManager.get().getService();
            if (users == null) return false;
            BUserInfo current = users.getUserInfo(userId);
            return current != null && current.id == userId && current.createTime == generation;
        } catch (Exception ignored) {
            // A failed identity read cannot authorize dispatch into a possibly reused user.
            return false;
        }
    }
}
