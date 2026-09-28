package com.nexbox.core.fake.service;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.GmsCompat;
import com.nexbox.core.core.system.am.IBJobManagerService;
import com.nexbox.core.proxy.ProxyManifest;
import com.nexbox.core.utils.Slog;

/** Keep Android 15's namespace separate from jobId, and never submit a raw Google service. */
final class GoogleJobCompat {
    private GoogleJobCompat() { }

    static boolean isGoogleGuest() { return GmsCompat.isCorePackage(BActivityThread.getAppPackageName()); }

    static Object schedule(Object service, Method method, Object[] args, int jobIndex) throws Throwable {
        if (args == null || jobIndex < 0 || jobIndex >= args.length) return JobScheduler.RESULT_FAILURE;
        JobInfo original = (JobInfo) args[jobIndex];
        if (original.getService() == null || !BActivityThread.getAppPackageName().equals(
                original.getService().getPackageName())) return JobScheduler.RESULT_FAILURE;
        final JobInfo wrapped;
        try {
            wrapped = NexBoxCore.getBJobManager().schedule(original);
        } catch (RuntimeException failure) {
            Slog.w("GoogleJobCompat", "Google job could not be wrapped", failure);
            return JobScheduler.RESULT_FAILURE;
        }
        if (wrapped == null || wrapped.getId() != original.getId() || !isProxyJob(wrapped)) {
            return JobScheduler.RESULT_FAILURE;
        }
        Object[] request = args.clone();
        request[jobIndex] = wrapped;
        // Includes the untouched namespace (nullable) and JobWorkItem. Invoke exactly once.
        return invoke(service, method, request);
    }

    static Object cancel(Object service, Method method, Object[] args) throws Throwable {
        Class<?>[] types = method.getParameterTypes();
        int index = cancelJobIdIndex(types);
        if (index < 0 || args == null || args.length != types.length || !(args[index] instanceof Integer)) {
            return invoke(service, method, args);
        }
        Object[] request = args.clone();
        IBJobManagerService jobs = NexBoxCore.getBJobManager().getService();
        if (jobs == null) return null;
        int mapped = jobs.cancel(BActivityThread.getAppProcessName(), (Integer) args[index], BActivityThread.getUserId());
        // The current server preserves IDs. Use the checked service, not a failure sentinel
        // that could collide with a legitimate negative job ID.
        if (mapped != (Integer) args[index]) return null;
        request[index] = mapped;
        return invoke(service, method, request);
    }

    static int cancelJobIdIndex(Class<?>[] types) {
        if (types.length == 1 && types[0] == int.class) return 0;
        if (types.length == 2 && types[0] == String.class && types[1] == int.class) return 1;
        return -1;
    }

    private static boolean isProxyJob(JobInfo info) {
        if (info.getService() == null || !NexBoxCore.getHostPkg().equals(info.getService().getPackageName())) return false;
        for (int slot = 0; slot < ProxyManifest.FREE_COUNT; slot++) {
            if (ProxyManifest.getProxyJobService(slot).equals(info.getService().getClassName())) return true;
        }
        return false;
    }

    private static Object invoke(Object service, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(service, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }
}
