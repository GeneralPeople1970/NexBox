package com.nexbox.core.fake.service;

final class DevicePolicyInvocationPolicy {
    enum Route {
        HOST_OR_SERVER,
        UNBOUND_GUEST,
        BOUND_GUEST
    }

    private DevicePolicyInvocationPolicy() { }

    static Route classify(boolean guestProcess, boolean appConfigBound) {
        if (!guestProcess) return Route.HOST_OR_SERVER;
        return appConfigBound ? Route.BOUND_GUEST : Route.UNBOUND_GUEST;
    }
}
