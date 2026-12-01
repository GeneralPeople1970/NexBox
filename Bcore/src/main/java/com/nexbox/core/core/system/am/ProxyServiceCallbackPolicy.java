package com.nexbox.core.core.system.am;

import android.os.IBinder;

final class ProxyServiceCallbackPolicy {
    private ProxyServiceCallbackPolicy() { }

    static boolean isCurrentServiceProcess(int callerUid, int hostUid, int callerPid,
            int processUid, int processPid, boolean processRegistered, boolean clientAlive,
            int callerUserId, long callerGeneration, int payloadUserId,
            long payloadGeneration, int ownerUserId, long ownerGeneration,
            IBinder callerToken, IBinder payloadProcessToken, IBinder ownerProcessToken,
            int callerAppId, int serviceAppId, boolean callerHostsServicePackage,
            String payloadPackage, String ownerPackage, String payloadService,
            String ownerService, String payloadProcess, String ownerProcess) {
        return hostUid >= 0 && callerUid == hostUid && callerPid > 0
                && processUid == hostUid && processPid == callerPid
                && processRegistered && clientAlive
                && callerUserId >= 0 && callerUserId == payloadUserId
                && callerUserId == ownerUserId
                && callerGeneration > 0L && callerGeneration == payloadGeneration
                && callerGeneration == ownerGeneration
                && callerToken != null && payloadProcessToken == callerToken
                && ownerProcessToken == callerToken
                && callerAppId >= 0 && callerAppId == serviceAppId
                && callerHostsServicePackage
                && same(payloadPackage, ownerPackage)
                && same(payloadService, ownerService)
                && same(payloadProcess, ownerProcess);
    }

    static boolean canStopService(int callerUid, int hostUid, int callerUserId,
            long callerGeneration, boolean callerEnabled, int targetUserId,
            long targetGeneration, int callerAppId, int serviceAppId, boolean callerHostsServicePackage,
            String requestedPackage, String servicePackage, String requestedClass,
            String serviceClass) {
        return hostUid >= 0 && callerUid == hostUid
                && callerUserId >= 0 && callerUserId == targetUserId
                && callerGeneration > 0L && callerGeneration == targetGeneration
                && callerEnabled && callerAppId >= 0 && callerAppId == serviceAppId
                && callerHostsServicePackage
                && same(requestedPackage, servicePackage)
                && same(requestedClass, serviceClass);
    }

    private static boolean same(String left, String right) {
        return left != null && left.equals(right);
    }
}
