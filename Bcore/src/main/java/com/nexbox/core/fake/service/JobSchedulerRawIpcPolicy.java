package com.nexbox.core.fake.service;

final class JobSchedulerRawIpcPolicy {
    private JobSchedulerRawIpcPolicy() { }

    static boolean rejectRawTransact(boolean guestProcess) {
        return guestProcess;
    }
}
