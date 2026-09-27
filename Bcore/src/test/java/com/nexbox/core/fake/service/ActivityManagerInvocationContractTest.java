package com.nexbox.core.fake.service;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.Test;

import com.nexbox.core.fake.hook.ClassInvocationStub;

import static org.junit.Assert.*;

/** Exercises the outer dispatch contract without Android services, binders or a device. */
public class ActivityManagerInvocationContractTest {
    private static final String[] SINGLE_CALL_METHODS = {
            "getContentProvider", "bindService", "bindServiceInstance", "bindIsolatedService",
            "unbindService", "updateServiceGroup", "checkPermission", "checkPermissionForDevice"
    };

    public static final class Manager {
        final RuntimeException failure;
        final Object provider = new Object();
        int calls;

        Manager(RuntimeException failure) { this.failure = failure; }

        private int call() {
            calls++;
            if (failure != null) throw failure;
            return 7;
        }

        public Object getContentProvider() { call(); return provider; }
        public int bindService() { return call(); }
        public int bindServiceInstance() { return call(); }
        public int bindIsolatedService() { return call(); }
        public boolean unbindService() { call(); return true; }
        public void updateServiceGroup() { call(); }
        public int checkPermission() { return call(); }
        public int checkPermissionForDevice() { return call(); }
    }

    private static IActivityManagerProxy proxyFor(Manager manager) throws Exception {
        IActivityManagerProxy proxy = new IActivityManagerProxy();
        // Deliberately leave the method-hook map empty: this tests IAM's outer exception gate,
        // independently of guest-process setup and individual hook argument transformations.
        Field base = ClassInvocationStub.class.getDeclaredField("mBase");
        base.setAccessible(true);
        base.set(proxy, manager);
        return proxy;
    }

    @Test public void securityFailuresAreNeitherDefaultsNorRetries() throws Throwable {
        assertSingleFailure(new SecurityException("denied"));
    }

    @Test public void otherRuntimeFailuresAreNotRetried() throws Throwable {
        assertSingleFailure(new IllegalStateException("unavailable"));
    }

    private static void assertSingleFailure(RuntimeException expected) throws Throwable {
        for (String methodName : SINGLE_CALL_METHODS) {
            Manager manager = new Manager(expected);
            IActivityManagerProxy proxy = proxyFor(manager);
            try {
                proxy.invoke(proxy, Manager.class.getMethod(methodName), new Object[0]);
                fail(methodName + " swallowed the original failure");
            } catch (RuntimeException actual) {
                assertSame(methodName, expected, actual);
            }
            assertEquals(methodName, 1, manager.calls);
        }
    }

    @Test public void successfulResultsRetainTheirTypesAndValues() throws Throwable {
        for (String methodName : SINGLE_CALL_METHODS) {
            Manager manager = new Manager(null);
            Method method = Manager.class.getMethod(methodName);
            IActivityManagerProxy proxy = proxyFor(manager);
            Object result = proxy.invoke(proxy, method, new Object[0]);
            if (method.getReturnType() == int.class) assertEquals(Integer.valueOf(7), result);
            else if (method.getReturnType() == boolean.class) assertEquals(Boolean.TRUE, result);
            else if (method.getReturnType() == void.class) assertNull(result);
            else assertSame(manager.provider, result);
            assertEquals(methodName, 1, manager.calls);
        }
    }
}
