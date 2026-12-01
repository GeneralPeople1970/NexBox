package com.nexbox.core.core.system.am;

import com.nexbox.core.core.system.ProcessRecord;

final class ActivityTokenQueryPolicy {
    private ActivityTokenQueryPolicy() { }

    static boolean canExposeCallingIdentity(ProcessRecord caller, ActivityRecord activity) {
        return ActivityStack.isOwnedActivityRecord(caller, activity);
    }

    static String fallbackPackage(ProcessRecord caller) {
        return caller == null ? null : caller.getPackageName();
    }
}
