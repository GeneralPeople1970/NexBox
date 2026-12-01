package com.nexbox.core.fake.service;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class ActivityManagerHookReadinessPolicy {
    private static final Set<String> FAIL_CLOSED_GUEST_METHODS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "startActivity",
                    "startActivities",
                    "startIntentSenderForResult",
                    "activityResumed",
                    "activityDestroyed",
                    "finishActivity",
                    "getAppTasks",
                    "getCallingPackage",
                    "getCallingActivity",
                    "getUidProcessState",
                    "getContentProvider",
                    "isBackgroundRestricted",
                    "startService",
                    "stopService",
                    "stopServiceToken",
                    "setActivityLocusContext",
                    "bindService",
                    "bindServiceInstance",
                    "bindIsolatedService",
                    "unbindService",
                    "getRunningAppProcesses",
                    "getMyMemoryState",
                    "getServices",
                    "getIntentSender",
                    "getPackageForIntentSender",
                    "getUidForIntentSender",
                    "getIntentSenderWithSourceToken",
                    "getIntentSenderWithFeature",
                    "broadcastIntentWithFeature",
                    "broadcastIntent",
                    "unregisterReceiver",
                    "finishReceiver",
                    "publishService",
                    "peekService",
                    "sendIntentSender",
                    "registerReceiverWithFeature",
                    "registerReceiver",
                    "setServiceForeground",
                    "getForegroundServiceType",
                    "updateServiceGroup",
                    "getHistoricalProcessExitReasons",
                    "getCurrentUser",
                    "getCurrentUserId",
                    "checkPermission",
                    "checkPermissionForDevice",
                    "setTaskDescription",
                    "setRequestedOrientation",
                    "registerUidObserver",
                    "unregisterUidObserver",
                    "updateConfiguration")));

    private ActivityManagerHookReadinessPolicy() { }

    static boolean hasProxyInfrastructure(boolean hasBase, boolean hasProxy,
            boolean environmentReady) {
        return hasBase && hasProxy && environmentReady;
    }

    static boolean shouldRejectGuestCall(String methodName, boolean handlerRegistered) {
        return !handlerRegistered && FAIL_CLOSED_GUEST_METHODS.contains(methodName);
    }

    static boolean shouldRejectUnregisteredIntentSenderCall(String methodName,
            boolean handlerRegistered) {
        return !handlerRegistered && methodName != null
                && methodName.startsWith("getIntentSender");
    }
}
