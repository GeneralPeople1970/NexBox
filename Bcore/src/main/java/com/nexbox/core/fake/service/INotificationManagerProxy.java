package com.nexbox.core.fake.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.content.Context;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.util.List;

import black.android.app.BRNotificationManager;
import black.android.content.pm.BRParceledListSlice;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.fake.frameworks.BNotificationManager;
import com.nexbox.core.fake.hook.BinderInvocationStub;
import com.nexbox.core.fake.hook.MethodHook;
import com.nexbox.core.fake.hook.ProxyMethod;
import com.nexbox.core.utils.MethodParameterUtils;
import com.nexbox.core.utils.compat.ParceledListSliceCompat;


public class INotificationManagerProxy extends BinderInvocationStub {
    public static final String TAG = "INotificationManagerProxy";

    public INotificationManagerProxy() {
        super(BRNotificationManager.get().getService().asBinder());
    }

    @Override
    protected Object getWho() {
        return BRNotificationManager.get().getService();
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        BRNotificationManager.get()._set_sService(getProxyInvocation());
        replaceSystemService(Context.NOTIFICATION_SERVICE);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        boolean guestProcess = com.nexbox.core.NexBoxCore.get().isGuestProcess();
        if (!guestProcess) {
            try { return method.invoke(getBase(), args); }
            catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
        }
        if ("asBinder".equals(method.getName())
                && NotificationRawIpcPolicy.exposeWrapperBinder(guestProcess)) {
            return this;
        }
        NotificationPackageStatePolicy.Decision packageStateDecision =
                NotificationPackageStatePolicy.classify(method);
        if (packageStateDecision == NotificationPackageStatePolicy.Decision.LOCAL_DEFAULT) {
            ServiceContractDiagnostics.record("Notification", method.getName(),
                    "defaulted", "guest_package_notification_state_not_virtualized");
            return NotificationPackageStatePolicy.localDefault(method);
        }
        if (packageStateDecision
                == NotificationPackageStatePolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            ServiceContractDiagnostics.record("Notification", method.getName(),
                    "rejected", "unsupported_package_notification_state_signature");
            throw new UnsupportedOperationException(
                    "Unsupported guest notification package-state signature");
        }
        NotificationGlobalStatePolicy.Decision globalStateDecision =
                NotificationGlobalStatePolicy.classify(method);
        if (globalStateDecision == NotificationGlobalStatePolicy.Decision.LOCAL_FALSE
                || globalStateDecision == NotificationGlobalStatePolicy.Decision.LOCAL_EMPTY
                || globalStateDecision == NotificationGlobalStatePolicy.Decision.LOCAL_NULL) {
            ServiceContractDiagnostics.record("Notification", method.getName(),
                    "defaulted", NotificationGlobalStatePolicy.reason(
                            method.getName(), globalStateDecision));
            return NotificationGlobalStatePolicy.localResult(method);
        }
        if (globalStateDecision == NotificationGlobalStatePolicy.Decision.REJECT
                || globalStateDecision
                        == NotificationGlobalStatePolicy.Decision.REJECT_UNSUPPORTED_SIGNATURE) {
            ServiceContractDiagnostics.record("Notification", method.getName(),
                    "rejected", NotificationGlobalStatePolicy.reason(
                            method.getName(), globalStateDecision));
            throw new UnsupportedOperationException(
                    "Guest notification global state is not virtualized");
        }
        if (NotificationDelegateCallPolicy.isDelegateMethod(method.getName())) {
            String[] types = new String[method.getParameterTypes().length];
            for (int index = 0; index < types.length; index++) {
                types[index] = method.getParameterTypes()[index].getName();
            }
            NotificationDelegateCallPolicy.Decision decision =
                    NotificationDelegateCallPolicy.classify(method.getName(),
                            method.getReturnType().getName(), types);
            switch (decision) {
                case REJECT_WRITE:
                    ServiceContractDiagnostics.record(
                            "Notification", method.getName(), "rejected", "delegate_write_not_virtualized");
                    throw new SecurityException(
                            "Guest notification delegate settings are not virtualized");
                case EMPTY_DELEGATE:
                    return null;
                case SELF_ONLY: {
                    com.nexbox.core.entity.AppConfig owner = BActivityThread.getAppConfig();
                    if (owner == null || args == null || args.length != 3
                            || !owner.packageName.equals(args[0])
                            || !(args[1] instanceof String)
                            || !(args[2] instanceof Integer)
                            || !NotificationDelegateCallPolicy.isCurrentVirtualUser(
                                    (Integer) args[2], owner.userId, com.nexbox.core.NexBoxCore.getHostUserId())) {
                        ServiceContractDiagnostics.record(
                                "Notification", method.getName(), "rejected", "delegate_query_owner_mismatch");
                        throw new SecurityException(
                                "Notification delegate query does not match the current guest");
                    }
                    return NotificationDelegateCallPolicy.canNotifyAsPackage(
                            (String) args[1], owner.packageName);
                }
                default:
                    ServiceContractDiagnostics.record(
                            "Notification", method.getName(), "unsupported", "unknown_delegate_signature");
                    throw new UnsupportedOperationException(
                            "Unsupported guest notification delegate operation");
            }
        }
        NotificationZenCallPolicy.Decision zenDecision = NotificationZenCallPolicy.classify(method);
        if (zenDecision == NotificationZenCallPolicy.Decision.LOCAL_DEFAULT) {
            ServiceContractDiagnostics.record("Notification", method.getName(),
                    "defaulted", "guest_zen_query_not_virtualized");
            return NotificationZenCallPolicy.localDefault(method);
        }
        if (zenDecision != NotificationZenCallPolicy.Decision.ALLOW) {
            String reason = zenDecision == NotificationZenCallPolicy.Decision.REJECT_ZEN_STATE
                    ? "guest_zen_state_not_virtualized" : "unsupported_zen_signature";
            ServiceContractDiagnostics.record("Notification", method.getName(),
                    "rejected", reason);
            throw new UnsupportedOperationException(
                    "Guest DND and Zen state is not virtualized");
        }
        MethodParameterUtils.replaceAllAppPkg(args);
        return super.invoke(proxy, method, args);
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (NotificationRawIpcPolicy.rejectRawTransact(
                com.nexbox.core.NexBoxCore.get().isGuestProcess())) {
            ServiceContractDiagnostics.record(
                    "NotificationManager", "transact", "rejected", "guest_raw_ipc_unsupported");
            throw new SecurityException("Raw guest NotificationManager transactions are unsupported");
        }
        return super.transact(code, data, reply, flags);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @ProxyMethod("getAppActiveNotifications")
    public static class GetAppActiveNotifications extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) {
            List<android.service.notification.StatusBarNotification> active = BNotificationManager.get().getActiveNotifications();
            if (method.getReturnType().isArray()) return active.toArray(new android.service.notification.StatusBarNotification[0]);
            if (List.class.isAssignableFrom(method.getReturnType())) return active;
            return ParceledListSliceCompat.create(method, active);
        }
    }

    @ProxyMethod("cancelAllNotifications")
    public static class CancelAllNotifications extends MethodHook {
        @Override protected Object hook(Object who, Method method, Object[] args) {
            BNotificationManager.get().cancelAllNotifications();
            return null;
        }
    }

    @ProxyMethod("getNotificationChannel")
    public static class GetNotificationChannel extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            NotificationChannel notificationChannel = BNotificationManager.get().getNotificationChannel((String) args[args.length - 1]);
            return notificationChannel;
        }
    }

    @ProxyMethod("getNotificationChannels")
    public static class GetNotificationChannels extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            List<NotificationChannel> notificationChannels = BNotificationManager.get().getNotificationChannels(BActivityThread.getAppPackageName());
            return ParceledListSliceCompat.create(method, notificationChannels);
        }
    }

    @ProxyMethod("cancelNotificationWithTag")
    public static class CancelNotificationWithTag extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String tag = (String) args[getTagIndex()];
            int id = (int) args[getIdIndex()];
            BNotificationManager.get().cancelNotificationWithTag(id, tag);
            return 0;
        }

        public int getTagIndex() {
            return 2;
        }

        public int getIdIndex() {
            return getTagIndex() + 1;
        }
    }


    @ProxyMethod("enqueueNotificationWithTag")
    public static class EnqueueNotificationWithTag extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String tag = (String) args[getTagIndex()];
            int id = (int) args[getIdIndex()];
            Notification notification = MethodParameterUtils.getFirstParam(args, Notification.class);
            BNotificationManager.get().enqueueNotificationWithTag(id, tag, notification);
            return 0;
        }

        public int getTagIndex() {
            return 2;
        }

        public int getIdIndex() {
            return getTagIndex() + 1;
        }
    }

    @ProxyMethod("createNotificationChannels")
    public static class CreateNotificationChannels extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            List<?> list = BRParceledListSlice.get(args[1]).getList();
            if (list == null)
                return 0;
            for (Object o : list) {
                BNotificationManager.get().createNotificationChannel((NotificationChannel) o);
            }
            return 0;
        }
    }

    @ProxyMethod("deleteNotificationChannel")
    public static class DeleteNotificationChannel extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BNotificationManager.get().deleteNotificationChannel((String) args[1]);
            return 0;
        }
    }

    @ProxyMethod("createNotificationChannelGroups")
    public static class CreateNotificationChannelGroups extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            List<?> list = BRParceledListSlice.get(args[1]).getList();
            for (Object o : list) {
                BNotificationManager.get().createNotificationChannelGroup((NotificationChannelGroup) o);
            }
            return 0;
        }
    }

    @ProxyMethod("deleteNotificationChannelGroup")
    public static class DeleteNotificationChannelGroup extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            BNotificationManager.get().deleteNotificationChannelGroup((String) args[1]);
            return 0;
        }
    }

    @ProxyMethod("getNotificationChannelGroups")
    public static class GetNotificationChannelGroups extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            List<NotificationChannelGroup> notificationChannelGroups = BNotificationManager.get().getNotificationChannelGroups(BActivityThread.getAppPackageName());
            return ParceledListSliceCompat.create(method, notificationChannelGroups);
        }
    }
}
