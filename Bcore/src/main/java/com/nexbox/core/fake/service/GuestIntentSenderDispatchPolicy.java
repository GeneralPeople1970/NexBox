package com.nexbox.core.fake.service;

final class GuestIntentSenderDispatchPolicy {
    enum Decision {
        ALLOW_VIRTUAL,
        ALLOW_CANCELLED_VIRTUAL,
        ALLOW_UNREGISTERED_SUPPORTED_TYPE,
        ALLOW_UNREGISTERED_ACTIVITY_CONFIRMATION,
        REJECT_UNREGISTERED_TYPE,
        REJECT_UNREGISTERED_NON_ACTIVITY,
        REJECT_UNKNOWN_CLASSIFICATION,
        REJECT_VIRTUAL_TYPE
    }

    private static final int TYPE_BROADCAST = 1;
    private static final int TYPE_ACTIVITY = 2;
    private static final int TYPE_SERVICE = 4;

    private GuestIntentSenderDispatchPolicy() {
    }

    static Decision classify(String classification, int senderType, boolean activityManagerSend) {
        if ("cancelled_virtual".equals(classification)) {
            return activityManagerSend && isSupportedType(senderType)
                    ? Decision.ALLOW_CANCELLED_VIRTUAL : Decision.REJECT_VIRTUAL_TYPE;
        }
        if ("virtual".equals(classification)) {
            return isSupportedType(senderType)
                    ? Decision.ALLOW_VIRTUAL : Decision.REJECT_VIRTUAL_TYPE;
        }
        if (!"unregistered".equals(classification)) {
            return Decision.REJECT_UNKNOWN_CLASSIFICATION;
        }
        if (!isSupportedType(senderType)) return Decision.REJECT_UNREGISTERED_TYPE;
        if (activityManagerSend) return Decision.ALLOW_UNREGISTERED_SUPPORTED_TYPE;
        return senderType == TYPE_ACTIVITY
                ? Decision.ALLOW_UNREGISTERED_ACTIVITY_CONFIRMATION
                : Decision.REJECT_UNREGISTERED_NON_ACTIVITY;
    }

    static boolean isAllowed(Decision decision) {
        return decision == Decision.ALLOW_VIRTUAL
                || decision == Decision.ALLOW_CANCELLED_VIRTUAL
                || decision == Decision.ALLOW_UNREGISTERED_SUPPORTED_TYPE
                || decision == Decision.ALLOW_UNREGISTERED_ACTIVITY_CONFIRMATION;
    }

    private static boolean isSupportedType(int senderType) {
        return senderType == TYPE_BROADCAST || senderType == TYPE_ACTIVITY
                || senderType == TYPE_SERVICE;
    }
}
