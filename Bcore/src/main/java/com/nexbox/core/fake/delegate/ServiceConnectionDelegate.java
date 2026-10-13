package com.nexbox.core.fake.delegate;

import com.nexbox.core.utils.Slog;

import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import black.android.app.BRIServiceConnectionO;
import com.nexbox.core.fake.service.OaidServiceBinder;


public class ServiceConnectionDelegate extends IServiceConnection.Stub {
    private static final Map<IBinder, ServiceConnectionDelegate> sServiceConnectDelegate = new HashMap<>();
    private final IServiceConnection mConn;
    private final ComponentName mComponentName;
    private final Set<Integer> mVirtualUsers = new HashSet<>();

    private ServiceConnectionDelegate(IServiceConnection mConn, ComponentName targetComponent) {
        this.mConn = mConn;
        this.mComponentName = targetComponent;
    }

    public static synchronized ServiceConnectionDelegate getDelegate(IBinder iBinder) {
        return sServiceConnectDelegate.get(iBinder);
    }

    public static ServiceConnectionDelegate getDelegate(IServiceConnection connection) {
        return connection instanceof ServiceConnectionDelegate ? (ServiceConnectionDelegate) connection
                : getDelegate(connection.asBinder());
    }

    public IBinder getOriginalBinder() {
        return mConn.asBinder();
    }

    public synchronized int[] getVirtualUsers() {
        int[] users = new int[mVirtualUsers.size()];
        int index = 0;
        for (int userId : mVirtualUsers) users[index++] = userId;
        return users;
    }

    public synchronized void clearVirtualUsers() {
        mVirtualUsers.clear();
    }

    public static IServiceConnection createProxy(IServiceConnection base, Intent intent, int virtualUserId) {
        ServiceConnectionDelegate delegate = (ServiceConnectionDelegate) createProxy(base, intent);
        synchronized (delegate) {
            delegate.mVirtualUsers.add(virtualUserId);
        }
        return delegate;
    }

    public static synchronized IServiceConnection createProxy(IServiceConnection base, Intent intent) {
        if (base instanceof ServiceConnectionDelegate) return base;
        final IBinder iBinder = base.asBinder();
        ServiceConnectionDelegate delegate = sServiceConnectDelegate.get(iBinder);
        if (delegate == null) {
            try {
                iBinder.linkToDeath(new IBinder.DeathRecipient() {
                    @Override
                    public void binderDied() {
                        synchronized (ServiceConnectionDelegate.class) {
                            sServiceConnectDelegate.remove(iBinder);
                        }
                        iBinder.unlinkToDeath(this, 0);
                    }
                }, 0);
            } catch (RemoteException e) {
                try {
                    Slog.e("ServiceConnectionDelegate", "Container operation failed", e);
                } catch (Throwable ignored) {
                    // Death-recipient diagnostics cannot change the binding operation.
                }
            }
            delegate = new ServiceConnectionDelegate(base, intent.getComponent());
            sServiceConnectDelegate.put(iBinder, delegate);
        }
        return delegate;
    }

    @Override
    public void connected(ComponentName name, IBinder service) throws RemoteException {
        connected(name, service, false);
    }

    public void connected(ComponentName name, IBinder service, boolean dead) throws RemoteException {
        ComponentName component = mComponentName != null ? mComponentName : name;
        BRIServiceConnectionO.get(mConn).connected(component, OaidServiceBinder.wrap(component, service), dead);
    }

    // Android 16+ signature (added to framework after this project was originally compiled).
    // Intentionally NOT annotated with @Override to keep compatibility with older compile SDKs.
    public void connected(ComponentName name, IBinder service, android.app.IBinderSession session, boolean dead)
            throws RemoteException {
        ComponentName component = mComponentName != null ? mComponentName : name;
        service = OaidServiceBinder.wrap(component, service);
        try {
            Method method = mConn.getClass().getMethod(
                    "connected",
                    ComponentName.class,
                    IBinder.class,
                    android.app.IBinderSession.class,
                    boolean.class
            );
            method.invoke(mConn, component, service, session, dead);
            return;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RemoteException) {
                throw (RemoteException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
        } catch (Throwable ignored) {
            // fall through
        }

        connected(name, service, dead);
    }
}
