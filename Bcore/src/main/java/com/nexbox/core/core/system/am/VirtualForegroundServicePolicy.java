package com.nexbox.core.core.system.am;

/** Supported types must have both real proxy declarations and virtual permission checks. */
public final class VirtualForegroundServicePolicy {
    public static final int DATA_SYNC = 1;
    private VirtualForegroundServicePolicy() { }

    public static int startType(int declared) {
        // Starting does not choose the service's full manifest bitmask. The guest's
        // later startForeground call still selects and validates its actual type.
        return resolveType(DATA_SYNC, declared);
    }

    public static int resolveType(int requested, int declared) {
        int type = requested == -1 ? declared : requested;
        if (type == 0 || (type & ~declared) != 0) {
            throw new IllegalArgumentException("Foreground service type is not declared");
        }
        if (type != DATA_SYNC) {
            throw new UnsupportedOperationException("Virtual foreground service type is unsupported");
        }
        return type;
    }

    public static void requireStopFlags(int flags) {
        if (flags < 0 || flags > 2) throw new IllegalArgumentException("Unsupported foreground stop flags");
    }

    public static void requireSharedStop(boolean anotherForegroundService, int flags) {
        requireStopFlags(flags);
        if (anotherForegroundService && flags != 1) {
            throw new UnsupportedOperationException("Retaining one notification while another service is foreground is unsupported");
        }
    }
}
