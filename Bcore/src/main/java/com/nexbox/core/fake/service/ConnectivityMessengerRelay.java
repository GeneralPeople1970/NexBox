package com.nexbox.core.fake.service;

import android.net.NetworkRequest;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BActivityManager;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

final class ConnectivityMessengerRelay {
    private static final String MESSENGER_DESCRIPTOR = "android.os.IMessenger";
    private static final int MAX_PENDING_MESSAGES = 16;
    private static final int CALLBACK_UNAVAILABLE = 5;
    private static final Object LOCK = new Object();
    private static final Map<Integer, Registration> REGISTRATIONS = new HashMap<>();
    private static final Map<NetworkRequest, Registration> REQUEST_REGISTRATIONS =
            new IdentityHashMap<>();
    private static final Field REQUEST_ID_FIELD = findRequestIdField();
    private static HandlerThread callbackThread;

    enum State { REGISTERING, ACTIVE, CLOSING, CLOSED }

    interface MessageSender {
        void send(Message message) throws RemoteException;
    }

    static final class Registration {
        final Object service;
        final Method releaseMethod;
        final String methodName;
        final Messenger originalMessenger;
        final MessageSender callbackSender;
        final Messenger relayMessenger;
        final ConnectivityCallbackPolicy.OwnerSnapshot owner;
        final ConnectivityCallPolicy.PermissionRequirement permission;
        final ArrayDeque<Message> pendingMessages = new ArrayDeque<>();
        volatile State state = State.REGISTERING;
        NetworkRequest request;
        int requestId = -1;

        Registration(Object service, Method releaseMethod, String methodName,
                Messenger originalMessenger,
                ConnectivityCallbackPolicy.OwnerSnapshot owner,
                ConnectivityCallPolicy.PermissionRequirement permission) {
            this.service = service;
            this.releaseMethod = releaseMethod;
            this.methodName = methodName;
            this.originalMessenger = originalMessenger;
            this.callbackSender = originalMessenger::send;
            this.owner = owner;
            this.permission = permission;
            Handler callbackHandler = new Handler(callbackThread().getLooper(), message -> {
                onMessage(this, message);
                return true;
            });
            this.relayMessenger = new Messenger(callbackHandler);
        }
    }

    static final class Release {
        final Registration registration;

        Release(Registration registration) {
            this.registration = registration;
        }
    }

    private ConnectivityMessengerRelay() { }

    private static HandlerThread callbackThread() {
        synchronized (LOCK) {
            if (callbackThread == null) {
                callbackThread = startCallbackThread();
            }
            return callbackThread;
        }
    }

    private static HandlerThread startCallbackThread() {
        HandlerThread thread = new HandlerThread(
                "NexBox-ConnectivityRelay", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        return thread;
    }

    static void forwardCallback(MessageSender sender, Message message) throws RemoteException {
        sender.send(message);
    }

    static Registration prepare(Method method, String[] parameterTypes, Object[] arguments,
            Object service, ConnectivityCallPolicy.PermissionRequirement permission)
            throws Throwable {
        ConnectivityCallbackPolicy.MessengerLayout layout =
                ConnectivityCallbackPolicy.messengerLayout(method.getName(), parameterTypes,
                        method.getReturnType().getName());
        if (layout == null) return null;
        if (REQUEST_ID_FIELD == null) {
            reject(method.getName(), "request_id_unavailable");
            throw new UnsupportedOperationException("Connectivity request identity is unavailable");
        }
        if (arguments == null || arguments.length != parameterTypes.length
                || !(arguments[layout.messengerIndex] instanceof Messenger)
                || !(arguments[layout.callbackTokenIndex] instanceof IBinder)
                || !(arguments[layout.callbackTokenIndex] instanceof Binder)) {
            reject(method.getName(), "callback_not_local");
            throw new SecurityException("Guest Connectivity callbacks must be local to the process");
        }
        AppConfig owner = BActivityThread.getAppConfig();
        ConnectivityCallbackPolicy.OwnerSnapshot ownerSnapshot =
                new ConnectivityCallbackPolicy.OwnerSnapshot(Process.myPid(), owner);
        if (!NexBoxCore.get().isGuestProcess() || ownerSnapshot.processToken == null
                || ownerSnapshot.userId < 0 || ownerSnapshot.userGeneration <= 0L
                || ownerSnapshot.buid <= 0 || ownerSnapshot.packageName == null
                || ownerSnapshot.packageName.isEmpty()) {
            reject(method.getName(), "guest_identity_unavailable");
            throw new SecurityException("A bound guest Connectivity identity is required");
        }
        Messenger messenger = (Messenger) arguments[layout.messengerIndex];
        if (!isLocalMessenger(messenger)) {
            reject(method.getName(), "callback_not_local");
            throw new SecurityException("Guest Connectivity Messenger must be local to the process");
        }
        verifyLiveOwner(ownerSnapshot);
        Method releaseMethod = releaseMethod(service);
        if (releaseMethod == null) {
            reject(method.getName(), "release_signature_unavailable");
            throw new UnsupportedOperationException("Connectivity request release is unavailable");
        }
        Registration registration = new Registration(service, releaseMethod, method.getName(),
                messenger, ownerSnapshot, permission);
        ConnectivityCallbackPolicy.replaceMessenger(
                arguments, layout.messengerIndex, registration.relayMessenger);
        return registration;
    }

    static void commit(Registration registration, Object result) throws Throwable {
        if (registration == null) return;
        if (!(result instanceof NetworkRequest)) {
            abort(registration);
            if (result == null) return;
            reject("requestNetwork", "request_id_unavailable");
            throw new IllegalStateException("Connectivity did not return a valid network request");
        }
        NetworkRequest request = (NetworkRequest) result;
        int requestIdValue;
        try {
            requestIdValue = requestId(request);
        } catch (IllegalStateException unavailable) {
            abort(registration);
            release(registration, request);
            reject("requestNetwork", "request_id_unavailable");
            throw unavailable;
        }
        if (requestIdValue < 0) {
            abort(registration);
            release(registration, request);
            reject("requestNetwork", "request_id_unavailable");
            throw new IllegalStateException("Connectivity did not return a valid network request");
        }
        List<Message> pending = new ArrayList<>();
        List<Message> discarded = new ArrayList<>();
        boolean releaseImmediately = false;
        boolean duplicateRequestId = false;
        synchronized (LOCK) {
            if (registration.state != State.REGISTERING) {
                releaseImmediately = registration.state == State.CLOSED;
                if (releaseImmediately) discarded = drainPendingLocked(registration);
            } else {
                Registration existing = REGISTRATIONS.get(requestIdValue);
                if (existing != null && existing != registration) {
                    duplicateRequestId = true;
                    registration.state = State.CLOSED;
                    discarded = drainPendingLocked(registration);
                } else {
                    registration.request = request;
                    registration.requestId = requestIdValue;
                    registration.state = State.ACTIVE;
                    REGISTRATIONS.put(requestIdValue, registration);
                    REQUEST_REGISTRATIONS.put(request, registration);
                    pending = drainPendingLocked(registration);
                }
            }
        }
        recycleMessages(discarded);
        if (duplicateRequestId) {
            reject("requestNetwork", "duplicate_request_id");
            throw new IllegalStateException("Connectivity returned a conflicting request ID");
        }
        if (releaseImmediately) {
            release(registration, request);
            reject("requestNetwork", "registration_retired_before_activation");
            throw new IllegalStateException("Connectivity callback registration expired before activation");
        }
        for (Message message : pending) deliver(registration, message);
    }

    static void abort(Registration registration) {
        if (registration == null) return;
        List<Message> discarded;
        synchronized (LOCK) {
            registration.state = State.CLOSED;
            discarded = drainPendingLocked(registration);
            if (registration.request != null) {
                REGISTRATIONS.remove(registration.requestId, registration);
                REQUEST_REGISTRATIONS.remove(registration.request, registration);
            }
        }
        recycleMessages(discarded);
    }

    static Release beginRelease(Method method, String[] parameterTypes, Object[] arguments)
            throws SecurityException {
        if (!ConnectivityCallbackPolicy.isNetworkRequestRelease(
                method.getName(), parameterTypes, method.getReturnType().getName())) {
            return null;
        }
        if (arguments == null || arguments.length != 1
                || !(arguments[0] instanceof NetworkRequest)) {
            reject(method.getName(), "invalid_request");
            throw new IllegalArgumentException("Invalid guest Connectivity request");
        }
        NetworkRequest request = (NetworkRequest) arguments[0];
        Registration registration;
        boolean ownedRequest;
        synchronized (LOCK) {
            registration = REQUEST_REGISTRATIONS.get(request);
            ownedRequest = registration != null && registration.request == request
                    && registration.state == State.ACTIVE;
            if (ownedRequest) {
                registration.state = State.CLOSING;
            }
        }
        if (!ownedRequest) {
            reject(method.getName(), "request_not_owned");
            throw new SecurityException("Guest Connectivity request is not owned by this process");
        }
        if (!matchesCurrentProcess(registration)) {
            retireAndRelease(registration, "callback_owner_stale");
            throw new SecurityException("Guest Connectivity request owner is stale");
        }
        return new Release(registration);
    }

    static void finishRelease(Release release, boolean succeeded) {
        if (release == null) return;
        Registration registration = release.registration;
        List<Message> discarded = new ArrayList<>();
        synchronized (LOCK) {
            if (registration.state != State.CLOSING) return;
            if (succeeded) {
                registration.state = State.CLOSED;
                discarded = drainPendingLocked(registration);
                if (registration.request != null) {
                    REGISTRATIONS.remove(registration.requestId, registration);
                    REQUEST_REGISTRATIONS.remove(registration.request, registration);
                }
            } else {
                registration.state = State.ACTIVE;
            }
        }
        recycleMessages(discarded);
    }

    private static void onMessage(Registration registration, Message message) {
        Message copy = Message.obtain(message);
        boolean queued = false;
        boolean overflow = false;
        boolean ignored = false;
        List<Message> discarded = new ArrayList<>();
        synchronized (LOCK) {
            if (registration.state == State.REGISTERING) {
                if (registration.pendingMessages.size() < MAX_PENDING_MESSAGES) {
                    registration.pendingMessages.addLast(copy);
                    queued = true;
                } else {
                    registration.state = State.CLOSED;
                    discarded = drainPendingLocked(registration);
                    overflow = true;
                }
            } else if (!isDeliverableState(registration.state)) {
                ignored = true;
            }
        }
        if (queued) return;
        if (overflow) {
            copy.recycle();
            recycleMessages(discarded);
            reject("requestNetwork", "pending_callback_overflow");
            return;
        }
        if (ignored) {
            copy.recycle();
            return;
        }
        deliver(registration, copy);
    }

    private static void deliver(Registration registration, Message message) {
        String failureReason = null;
        try {
            if (!matchesCurrentProcess(registration)) {
                failureReason = "callback_owner_stale";
            } else {
                IConnectivityManagerProxy.enforceGuestPermission(registration.permission);
            }
        } catch (SecurityException denied) {
            failureReason = "callback_permission_revoked";
        } catch (Throwable unavailable) {
            failureReason = "callback_owner_unavailable";
        }
        boolean active;
        synchronized (LOCK) {
            active = isDeliverableState(registration.state);
        }
        if (!active) {
            message.recycle();
            return;
        }
        if (failureReason != null) {
            message.recycle();
            retireAndRelease(registration, failureReason);
            return;
        }
        boolean requestUnavailable = "requestNetwork".equals(registration.methodName)
                && message.what == CALLBACK_UNAVAILABLE;
        try {
            forwardCallback(registration.callbackSender, message);
            if (requestUnavailable) retireCompleted(registration);
        } catch (RemoteException | RuntimeException failure) {
            recycleIfUnused(message);
            retireAndRelease(registration, "callback_delivery_failed");
        }
    }

    private static void retireCompleted(Registration registration) {
        List<Message> discarded;
        synchronized (LOCK) {
            if (!isDeliverableState(registration.state)) return;
            registration.state = State.CLOSED;
            discarded = drainPendingLocked(registration);
            if (registration.request != null) {
                REGISTRATIONS.remove(registration.requestId, registration);
                REQUEST_REGISTRATIONS.remove(registration.request, registration);
            }
        }
        recycleMessages(discarded);
    }

    private static boolean matchesCurrentProcess(Registration registration) {
        if (!NexBoxCore.get().isGuestProcess() || registration == null
                || registration.owner.ownerPid != Process.myPid()) return false;
        AppConfig current = BActivityThread.getAppConfig();
        if (current == null || !ConnectivityCallbackPolicy.matchesOwner(
                registration.owner, Process.myPid(), current)) {
            return false;
        }
        try {
            IBActivityManagerService service = BActivityManager.get().getService();
            if (service == null) return false;
            AppConfig live = service.resolveProviderCaller(registration.owner.ownerPid,
                    registration.owner.processToken);
            return live != null && ConnectivityCallbackPolicy.matchesOwner(
                    registration.owner, Process.myPid(), live);
        } catch (RemoteException | RuntimeException failure) {
            return false;
        }
    }

    private static void retireAndRelease(Registration registration, String reason) {
        NetworkRequest request;
        List<Message> discarded;
        synchronized (LOCK) {
            if (registration.state == State.CLOSED) return;
            request = registration.request;
            registration.state = State.CLOSED;
            discarded = drainPendingLocked(registration);
            if (request != null) {
                REGISTRATIONS.remove(registration.requestId, registration);
                REQUEST_REGISTRATIONS.remove(registration.request, registration);
            }
        }
        recycleMessages(discarded);
        reject("callback", reason);
        if (request != null) release(registration, request);
    }

    private static List<Message> drainPendingLocked(Registration registration) {
        List<Message> pending = new ArrayList<>(registration.pendingMessages);
        registration.pendingMessages.clear();
        return pending;
    }

    private static boolean isDeliverableState(State state) {
        return state == State.ACTIVE || state == State.CLOSING;
    }

    private static void recycleMessages(List<Message> messages) {
        for (Message message : messages) message.recycle();
    }

    private static void recycleIfUnused(Message message) {
        try {
            message.recycle();
        } catch (IllegalStateException alreadyQueued) { }
    }

    private static int requestId(NetworkRequest request) {
        Field field = REQUEST_ID_FIELD;
        if (field == null) {
            throw new IllegalStateException("Connectivity request identity is unavailable");
        }
        try {
            return field.getInt(request);
        } catch (IllegalAccessException | IllegalArgumentException failure) {
            throw new IllegalStateException("Connectivity request identity is unavailable");
        }
    }

    private static Field findRequestIdField() {
        List<Field> fields = new ArrayList<>();
        try {
            for (Field field : NetworkRequest.class.getDeclaredFields()) fields.add(field);
        } catch (Throwable ignored) { }
        try {
            fields.addAll(HiddenApiBypass.getInstanceFields(NetworkRequest.class));
        } catch (Throwable ignored) { }
        for (Field field : fields) {
            if (field.getDeclaringClass() != NetworkRequest.class
                    || !ConnectivityCallbackPolicy.isRequestIdField(
                            field.getName(), field.getType(), field.getModifiers())) continue;
            try {
                field.setAccessible(true);
                field.getInt(new NetworkRequest.Builder().build());
                return field;
            } catch (Throwable inaccessible) { }
        }
        return null;
    }

    private static void release(Registration registration, NetworkRequest request) {
        try {
            registration.releaseMethod.invoke(registration.service, request);
        } catch (InvocationTargetException failure) {
            reject("releaseNetworkRequest", "system_release_failed");
        } catch (ReflectiveOperationException | RuntimeException failure) {
            reject("releaseNetworkRequest", "system_release_unavailable");
        }
    }

    private static Method releaseMethod(Object service) {
        if (service == null) return null;
        for (Method method : service.getClass().getMethods()) {
            if (ConnectivityCallbackPolicy.isNetworkRequestRelease(
                    method.getName(), parameterTypeNames(method),
                    method.getReturnType().getName())) {
                try {
                    method.setAccessible(true);
                    return method;
                } catch (RuntimeException failure) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String[] parameterTypeNames(Method method) {
        Class<?>[] types = method.getParameterTypes();
        String[] names = new String[types.length];
        for (int index = 0; index < types.length; index++) {
            names[index] = types[index].getName();
        }
        return names;
    }

    private static boolean isLocalMessenger(Messenger messenger) {
        try {
            IBinder binder = messenger == null ? null : messenger.getBinder();
            return binder != null && MESSENGER_DESCRIPTOR.equals(binder.getInterfaceDescriptor())
                    && binder.queryLocalInterface(MESSENGER_DESCRIPTOR) != null;
        } catch (RemoteException | RuntimeException failure) {
            return false;
        }
    }

    private static void verifyLiveOwner(ConnectivityCallbackPolicy.OwnerSnapshot owner)
            throws SecurityException {
        try {
            IBActivityManagerService service = BActivityManager.get().getService();
            AppConfig live = service == null ? null
                    : service.resolveProviderCaller(owner.ownerPid, owner.processToken);
            if (live == null || !ConnectivityCallbackPolicy.matchesOwner(
                    owner, Process.myPid(), live)) {
                throw new SecurityException("Guest Connectivity process lifetime is stale");
            }
        } catch (RemoteException | RuntimeException failure) {
            if (failure instanceof SecurityException) throw (SecurityException) failure;
            throw new SecurityException("Guest Connectivity process lifetime is unavailable");
        }
    }

    private static void reject(String method, String reason) {
        ServiceContractDiagnostics.record("Connectivity", method, "rejected", reason);
    }
}
