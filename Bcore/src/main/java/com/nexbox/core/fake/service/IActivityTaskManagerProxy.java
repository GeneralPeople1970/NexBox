package com.nexbox.core.fake.service;

import android.app.ActivityManager;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;

import black.android.app.BRActivityTaskManager;
import black.android.os.BRServiceManager;
import black.android.util.BRSingleton;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.fake.hook.ScanClass;
import com.nexbox.core.utils.compat.TaskDescriptionCompat;


@ScanClass(ActivityManagerCommonProxy.class)
public class IActivityTaskManagerProxy extends BinderInvocationStub {
    public static final String TAG = "ActivityTaskManager";

    public IActivityTaskManagerProxy() {
        super(BRServiceManager.get().getService("activity_task"));
    }

    @Override
    protected Object getWho() {
        return getServiceInterface("activity_task", "android.app.IActivityTaskManager");
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("activity_task");
        BRActivityTaskManager.get().getService();
        Object o = BRActivityTaskManager.get().IActivityTaskManagerSingleton();
        BRSingleton.getWithException(o)._set_mInstance(proxyInvocation);
        if (BRSingleton.getWithException(o).get() != proxyInvocation) {
            throw new IllegalStateException("ActivityTaskManager cache read-back failed");
        }
    }

    @Override
    public boolean isBadEnv() {
        if (!isServiceCacheReplaced("activity_task")) return true;
        Object singleton = BRActivityTaskManager.get().IActivityTaskManagerSingleton();
        return singleton == null || BRSingleton.get(singleton).get() != getProxyInvocation();
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        boolean guestProcess = com.nexbox.core.NexBoxCore.get().isGuestProcess();
        if ("asBinder".equals(method.getName()) && guestProcess) return this;
        if (guestProcess && ActivityTaskMutationPolicy.isHostTaskMutation(method.getName())) {
            if (!ActivityTaskMutationPolicy.supportsHostTaskMutationSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), parameterTypeNames(method))) {
                ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                        "rejected", "unsupported_host_task_mutation_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest host task mutation signature");
            }
            if (!ActivityTaskMutationPolicy.hasHostTaskMutationArguments(
                    method.getName(), method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                        "rejected", "malformed_host_task_mutation_arguments");
                throw new IllegalArgumentException("Invalid guest host task mutation request");
            }
            ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                    "rejected", "guest_virtual_task_backend_unavailable");
            throw new SecurityException("Guest task mutation is unavailable");
        }
        if (guestProcess
                && ActivityTaskQueryPolicy.isHostTaskQuery(method.getName())) {
            throw new SecurityException("Guest cannot query host task handles");
        }
        if (guestProcess
                && "startActivityIntentSender".equals(method.getName())
                && !hasRegisteredMethodHook(method.getName())) {
            ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                    "rejected", "guest_activity_intent_sender_hook_unavailable");
            throw new UnsupportedOperationException(
                    "Guest activity IntentSender handler is unavailable");
        }
        if (guestProcess && ActivityTaskLaunchPolicy.rejectUnregisteredGuestLaunch(
                method.getName(), hasRegisteredMethodHook(method.getName()))) {
            ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                    "rejected", "guest_activity_launch_signature_unsupported");
            throw new UnsupportedOperationException(
                    "Unsupported guest ActivityTaskManager launch method");
        }
        if (ScreenCaptureObserverContract.handles(method)) {
            return ScreenCaptureObserverContract.invoke(getBase(), method, args);
        }
        return super.invoke(proxy, method, args);
    }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (ActivityTaskRawIpcPolicy.rejectRawTransact(
                com.nexbox.core.NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "ActivityTaskManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest ActivityTaskManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @ProxyMethod("getActivityClientController")
    public static class GetActivityClientController extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Object controller = method.invoke(who, args);
            return IActivityClientProxy.wrapGuestController(controller);
        }
    }
    
    @ProxyMethod("setTaskDescription")
    public static class SetTaskDescription extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ActivityManager.TaskDescription td = (ActivityManager.TaskDescription) args[1];
            args[1] = TaskDescriptionCompat.fix(td);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("updateConfiguration")
    public static class UpdateConfiguration extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (!com.nexbox.core.NexBoxCore.get().isGuestProcess()) {
                try {
                    return method.invoke(who, args);
                } catch (java.lang.reflect.InvocationTargetException failure) {
                    throw failure.getCause() == null ? failure : failure.getCause();
                }
            }
            if (!ActivityManagerConfigurationPolicy.supportsGlobalUpdateSignature(
                    method.getDeclaringClass().getName(), method.getName(),
                    method.getReturnType().getName(), parameterTypeNames(method))) {
                ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                        "rejected", "unsupported_global_configuration_signature");
                throw new UnsupportedOperationException(
                        "Unsupported guest global configuration signature");
            }
            if (!ActivityManagerConfigurationPolicy.hasArguments(
                    method.getParameterTypes(), args)) {
                ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                        "rejected", "malformed_global_configuration_arguments");
                throw new IllegalArgumentException("Invalid guest global configuration request");
            }
            ServiceContractDiagnostics.record("ActivityTaskManager", method.getName(),
                    "rejected", "guest_global_configuration_backend_unavailable");
            return Boolean.FALSE;
        }
    }

    private static String[] parameterTypeNames(Method method) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        String[] names = new String[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            names[index] = parameterTypes[index].getName();
        }
        return names;
    }
}
