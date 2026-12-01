package com.nexbox.core;

import com.nexbox.core.core.system.ServiceManager;

/** Thread-bound proof that NexBoxCore is making its synchronous provider bootstrap call. */
public final class CoreServiceRequestPermit {
    private static final ThreadLocal<Request> ACTIVE_REQUEST = new ThreadLocal<>();

    private CoreServiceRequestPermit() { }

    /** Package-private so callers outside Bcore cannot create a provider-call scope. */
    static Scope enter(String expectedAuthority, String authority, String serviceName) {
        if (expectedAuthority == null || !expectedAuthority.equals(authority)
                || !ServiceManager.isSupportedServiceName(serviceName)) {
            throw new SecurityException("Invalid NexBox core provider request scope");
        }
        Request previous = ACTIVE_REQUEST.get();
        Request current = new Request(authority, serviceName);
        ACTIVE_REQUEST.set(current);
        return new Scope(current, previous, Thread.currentThread());
    }

    public static boolean matches(String authority, String serviceName) {
        Request request = ACTIVE_REQUEST.get();
        return request != null && request.ownerThread == Thread.currentThread()
                && request.authority.equals(authority) && request.serviceName.equals(serviceName);
    }

    static final class Scope implements AutoCloseable {
        private final Request request;
        private final Request previous;
        private final Thread ownerThread;
        private boolean closed;

        private Scope(Request request, Request previous, Thread ownerThread) {
            this.request = request;
            this.previous = previous;
            this.ownerThread = ownerThread;
        }

        @Override
        public void close() {
            if (closed) return;
            if (Thread.currentThread() != ownerThread || ACTIVE_REQUEST.get() != request) {
                ACTIVE_REQUEST.remove();
                closed = true;
                throw new IllegalStateException("Core provider request scope closed out of order");
            }
            closed = true;
            if (previous == null) ACTIVE_REQUEST.remove();
            else ACTIVE_REQUEST.set(previous);
        }
    }

    private static final class Request {
        final String authority;
        final String serviceName;
        final Thread ownerThread = Thread.currentThread();

        Request(String authority, String serviceName) {
            this.authority = authority;
            this.serviceName = serviceName;
        }
    }
}
