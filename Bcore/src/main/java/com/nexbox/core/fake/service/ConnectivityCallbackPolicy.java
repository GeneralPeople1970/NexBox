package com.nexbox.core.fake.service;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import com.nexbox.core.entity.AppConfig;

import java.util.Objects;

final class ConnectivityCallbackPolicy {
    static final class OwnerSnapshot {
        final int ownerPid;
        final String packageName;
        final int buid;
        final int userId;
        final long userGeneration;
        final android.os.IBinder processToken;

        OwnerSnapshot(int ownerPid, AppConfig owner) {
            this.ownerPid = ownerPid;
            this.packageName = owner == null ? null : owner.packageName;
            this.buid = owner == null ? -1 : owner.buid;
            this.userId = owner == null ? -1 : owner.userId;
            this.userGeneration = owner == null ? -1L : owner.userGeneration;
            this.processToken = owner == null ? null : owner.token;
        }
    }

    static final class MessengerLayout {
        final int messengerIndex;
        final int callbackTokenIndex;

        MessengerLayout(int messengerIndex, int callbackTokenIndex) {
            this.messengerIndex = messengerIndex;
            this.callbackTokenIndex = callbackTokenIndex;
        }
    }

    private ConnectivityCallbackPolicy() { }

    static boolean isNetworkActivityListenerMethod(String name, String[] types, String returnType) {
        return ("registerNetworkActivityListener".equals(name)
                || "unregisterNetworkActivityListener".equals(name))
                && "void".equals(returnType) && types != null && types.length == 1
                && "android.net.INetworkActivityListener".equals(types[0]);
    }

    static boolean isNetworkActivityListenerLocal(String name, String[] types,
            String returnType, Object[] args) {
        if (!isNetworkActivityListenerMethod(name, types, returnType)
                || args == null || args.length != 1 || !(args[0] instanceof IInterface)) {
            return false;
        }
        IInterface callback = (IInterface) args[0];
        try {
            IBinder binder = callback.asBinder();
            String descriptor = "android.net.INetworkActivityListener";
            return binder != null && binder.isBinderAlive()
                    && descriptor.equals(binder.getInterfaceDescriptor())
                    && binder.queryLocalInterface(descriptor) == callback;
        } catch (RemoteException | RuntimeException failure) {
            return false;
        }
    }

    static MessengerLayout messengerLayout(String name, String[] types, String returnType) {
        if (!"android.net.NetworkRequest".equals(returnType) || types == null) return null;
        if ("requestNetwork".equals(name)
                && (types.length == 10 || types.length == 11)
                && is(types, 0, "int")
                && is(types, 1, "android.net.NetworkCapabilities")
                && is(types, 2, "int")
                && is(types, 3, "android.os.Messenger")
                && is(types, 4, "int")
                && is(types, 5, "android.os.IBinder")
                && is(types, 6, "int")
                && is(types, 7, "int")
                && is(types, 8, "java.lang.String")
                && is(types, 9, "java.lang.String")
                && (types.length == 10 || is(types, 10, "int"))) {
            return new MessengerLayout(3, 5);
        }
        if ("listenForNetwork".equals(name)
                && (types.length == 6 || types.length == 7)
                && is(types, 0, "android.net.NetworkCapabilities")
                && is(types, 1, "android.os.Messenger")
                && is(types, 2, "android.os.IBinder")
                && is(types, 3, "int")
                && is(types, 4, "java.lang.String")
                && is(types, 5, "java.lang.String")
                && (types.length == 6 || is(types, 6, "int"))) {
            return new MessengerLayout(1, 2);
        }
        return null;
    }

    static boolean isNetworkRequestRelease(String name, String[] types, String returnType) {
        return "releaseNetworkRequest".equals(name) && types != null && types.length == 1
                && is(types, 0, "android.net.NetworkRequest") && "void".equals(returnType);
    }

    static boolean isRequestIdField(String name, Class<?> type, int modifiers) {
        return "requestId".equals(name) && type == int.class
                && java.lang.reflect.Modifier.isPublic(modifiers)
                && java.lang.reflect.Modifier.isFinal(modifiers)
                && !java.lang.reflect.Modifier.isStatic(modifiers);
    }

    static Object replaceMessenger(Object[] arguments, int messengerIndex, Object relayMessenger) {
        if (arguments == null || messengerIndex < 0 || messengerIndex >= arguments.length
                || arguments[messengerIndex] == null || relayMessenger == null) {
            throw new IllegalArgumentException("Invalid Connectivity callback relay");
        }
        Object original = arguments[messengerIndex];
        arguments[messengerIndex] = relayMessenger;
        return original;
    }

    static boolean matchesOwner(OwnerSnapshot expected, int actualPid, AppConfig actual) {
        return expected != null && expected.ownerPid > 0 && expected.ownerPid == actualPid
                && actual != null && expected.processToken != null
                && Objects.equals(expected.processToken, actual.token)
                && expected.userId >= 0 && expected.userId == actual.userId
                && expected.userGeneration > 0L
                && expected.userGeneration == actual.userGeneration
                && expected.buid > 0 && expected.buid == actual.buid
                && !empty(expected.packageName) && expected.packageName.equals(actual.packageName);
    }

    private static boolean is(String[] types, int index, String expected) {
        return index >= 0 && index < types.length && expected.equals(types[index]);
    }

    private static boolean empty(String value) {
        return value == null || value.isEmpty();
    }
}
