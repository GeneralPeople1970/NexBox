package com.nexbox.core.fake.service;

final class AudioServiceRecoveryPolicy {
    private AudioServiceRecoveryPolicy() { }

    static boolean needsRebind(boolean platformBinderAlive, boolean serviceCacheOwnsProxy,
            boolean frameworkCacheOwnsProxy) {
        return !platformBinderAlive || !serviceCacheOwnsProxy || !frameworkCacheOwnsProxy;
    }
}
