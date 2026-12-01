package com.nexbox.core.core.system.pm;

final class InstallerEventDeliveryPolicy {
    private InstallerEventDeliveryPolicy() { }

    static boolean isCurrent(boolean callbackRegistered, boolean callbackActive,
            boolean callbackBinderAlive, boolean sameLiveSession, boolean sessionNotCancelled,
            boolean callbackOwnsSession, boolean generationIsLive, boolean ownerPackageInstalled) {
        return callbackRegistered && callbackActive && callbackBinderAlive
                && sameLiveSession && sessionNotCancelled && callbackOwnsSession
                && generationIsLive && ownerPackageInstalled;
    }
}
