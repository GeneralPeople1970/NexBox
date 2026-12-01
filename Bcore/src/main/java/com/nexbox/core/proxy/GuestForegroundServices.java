package com.nexbox.core.proxy;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.app.BActivityThread;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.proxy.record.ProxyServiceRecord;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** One real dataSync FGS per guest process, representing its live foreground services. */
public final class GuestForegroundServices {
    private static final Map<IBinder, Target> TARGETS = new LinkedHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static long sequence;
    private static ProxyService unconfirmedProxy;

    private GuestForegroundServices() { }

    static void attach(ProxyService proxy, Intent intent) {
        requireMain();
        ProxyServiceRecord payload = ProxyServiceRecord.create(intent);
        AppConfig owner = BActivityThread.getAppConfig();
        if (owner == null || payload.mToken == null || payload.mProcessToken == null
                || !payload.mProcessToken.equals(owner.token) || payload.mUserId != owner.userId
                || payload.mUserGeneration != owner.userGeneration) {
            throw new SecurityException("Foreground proxy intent owner mismatch");
        }
        try {
            IBinder frameworkToken = (IBinder) FrameworkMemberAccess.Member.SERVICE_TOKEN.read(proxy);
            if (frameworkToken == null || frameworkToken.equals(payload.mToken)) {
                throw new SecurityException("Foreground proxy requires a real framework token");
            }
            Bundle request = request(intent);
            request.putBinder("proxyToken", frameworkToken);
            call("attach", request);
            Target target = TARGETS.get(payload.mToken);
            if (target == null) {
                if (TARGETS.size() >= 128) throw new IllegalStateException("Guest service capacity reached");
                target = new Target(proxy, frameworkToken, intent);
                TARGETS.put(payload.mToken, target);
            } else if (target.proxy != proxy || !target.frameworkToken.equals(frameworkToken)) {
                throw new SecurityException("Foreground proxy instance changed");
            }
            target.intent = new Intent(intent);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Foreground framework token unavailable", failure);
        }
    }

    public static Object setForeground(Object platform, Method method, Object[] args) throws Throwable {
        if (Looper.myLooper() == Looper.getMainLooper()) return update(platform, method, args);
        FutureTask<Object> task = new FutureTask<>(() -> {
            try { return update(platform, method, args); }
            catch (RuntimeException | Error failure) { throw failure; }
            catch (Throwable failure) { throw new IllegalStateException("Foreground system operation failed", failure); }
        });
        if (!MAIN.post(task)) throw new IllegalStateException("Foreground main queue is unavailable");
        try { return task.get(10, TimeUnit.SECONDS); }
        catch (ExecutionException failure) { throw failure.getCause(); }
        catch (InterruptedException failure) { task.cancel(false); Thread.currentThread().interrupt(); throw failure; }
        catch (java.util.concurrent.TimeoutException failure) {
            task.cancel(false);
            com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=setForeground stage=unconfirmed reason=main_queue_timeout");
            throw failure;
        }
    }

    private static Object update(Object platform, Method method, Object[] args) throws Throwable {
        requireMain();
        ComponentName component = (ComponentName) args[0];
        IBinder virtualToken = (IBinder) args[1];
        Target target = TARGETS.get(virtualToken);
        if (target == null || !component.equals(ProxyServiceRecord.create(target.intent).mServiceIntent.getComponent())) {
            throw new SecurityException("Foreground service token is not attached to this component");
        }
        if (unconfirmedProxy == target.proxy && (Integer) args[2] != 0) {
            throw new IllegalStateException("Foreground proxy state is unconfirmed");
        }
        AppConfig owner = BActivityThread.getAppConfig();
        ProxyServiceRecord payload = ProxyServiceRecord.create(target.intent);
        if (owner == null || !owner.token.equals(payload.mProcessToken) || owner.userGeneration != payload.mUserGeneration) {
            throw new SecurityException("Foreground service process lifetime expired");
        }
        Bundle request = request(target.intent);
        request.putInt("id", (Integer) args[2]);
        request.putParcelable("notification", (Notification) args[3]);
        request.putInt("flags", (Integer) args[4]);
        request.putInt("type", (Integer) args[5]);
        Bundle prepared = call("prepare", request);
        request.putBinder("receipt", prepared.getBinder("receipt"));
        boolean committed = false;
        boolean attempted = false;
        try {
            State next = (Integer) args[2] == 0 ? null : new State(prepared.getInt("notificationId"),
                    prepared.getInt("type"), prepared.getParcelable("notification"), ++sequence);
            State selected = next;
            Target representative = next == null ? null : target;
            if (selected == null) for (Target other : TARGETS.values()) {
                if (other != target && other.state != null && (selected == null || other.state.sequence > selected.sequence)) {
                    selected = other.state;
                    representative = other;
                }
            }
            if (next == null) com.nexbox.core.core.system.am.VirtualForegroundServicePolicy
                    .requireSharedStop(selected != null, (Integer) args[4]);
            // The real proxy is kept foreground while any of its virtual services remains foreground.
            target.platform = platform;
            target.method = method;
            attempted = true;
            invokePlatform(platform, method, target, selected, (Integer) args[4]);
            if (representative != null) request.putBinder("representativeToken",
                    ProxyServiceRecord.create(representative.intent).mToken);
            call("commit", request);
            target.state = next;
            if (unconfirmedProxy == target.proxy) unconfirmedProxy = null;
            committed = true;
            return null;
        } catch (Throwable failure) {
            com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=setForeground stage=failed reason=" + failure.getClass().getSimpleName());
            throw failure;
        } finally {
            if (!committed) {
                if (attempted) { unconfirmedProxy = target.proxy; request.putBoolean("uncertain", true); }
                try { call("abort", request); }
                catch (RuntimeException failure) {
                    com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=setForeground stage=unconfirmed reason=completion_failed");
                }
            }
        }
    }

    private static void invokePlatform(Object platform, Method method, Target target, State state, int stopFlags) throws Throwable {
        IBinder token = (IBinder) FrameworkMemberAccess.Member.SERVICE_TOKEN.read(target.proxy);
        if (!target.frameworkToken.equals(token)) throw new SecurityException("Foreground framework token changed");
        Object[] mapped = {new ComponentName(NexBoxCore.getHostPkg(), target.proxy.getClass().getName()), token,
                state == null ? 0 : state.id, state == null ? null : state.notification,
                state == null ? stopFlags : 0, state == null ? 0 : state.type};
        long identity = Binder.clearCallingIdentity();
        try { method.invoke(platform, mapped); }
        catch (InvocationTargetException failure) { throw failure.getCause() == null ? failure : failure.getCause(); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    public static void destroyed(Intent intent) {
        requireMain();
        ProxyServiceRecord payload = ProxyServiceRecord.create(intent);
        Target target = TARGETS.get(payload.mToken);
        if (target == null) return;
        try {
            if (target.state != null || unconfirmedProxy == target.proxy && target.method != null) update(target.platform, target.method,
                    new Object[]{payload.mServiceIntent.getComponent(), payload.mToken, 0, null, 1, 0});
        } catch (Error failure) {
            throw failure;
        } catch (Throwable failure) {
            com.nexbox.core.utils.ForegroundServiceDiagnostics.record("action=destroy stage=unconfirmed reason=" + failure.getClass().getSimpleName());
        } finally {
            TARGETS.remove(payload.mToken, target);
        }
    }

    static void proxyDestroyed(ProxyService proxy) {
        requireMain();
        for (Target target : new ArrayList<>(TARGETS.values())) if (target.proxy == proxy) {
            ProxyServiceRecord payload = ProxyServiceRecord.create(target.intent);
            TARGETS.remove(payload.mToken, target);
        }
        if (unconfirmedProxy == proxy) unconfirmedProxy = null;
    }

    public static void timeout(int foregroundServiceType) {
        requireMain();
        com.nexbox.core.app.dispatcher.AppServiceDispatcher.get().onForegroundTimeout(foregroundServiceType);
    }

    public static boolean isForeground(Intent intent) {
        requireMain();
        Target target = TARGETS.get(ProxyServiceRecord.create(intent).mToken);
        return target != null && target.state != null;
    }

    public static int getType(ComponentName component, IBinder token) throws Throwable {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            FutureTask<Integer> task = new FutureTask<>(() -> queryType(component, token));
            if (!MAIN.post(task)) throw new IllegalStateException("Foreground main queue unavailable");
            try { return task.get(10, TimeUnit.SECONDS); }
            catch (ExecutionException failure) { throw failure.getCause(); }
            catch (InterruptedException failure) { task.cancel(false); Thread.currentThread().interrupt(); throw failure; }
            catch (java.util.concurrent.TimeoutException failure) { task.cancel(false); throw failure; }
        }
        return queryType(component, token);
    }

    private static int queryType(ComponentName component, IBinder token) {
        Target target = TARGETS.get(token);
        if (target == null || !component.equals(ProxyServiceRecord.create(target.intent).mServiceIntent.getComponent())) {
            throw new SecurityException("Foreground type query does not own the service token");
        }
        return call("queryType", request(target.intent)).getInt("type");
    }

    private static Bundle request(Intent intent) {
        AppConfig owner = BActivityThread.getAppConfig();
        if (owner == null || owner.token == null) throw new SecurityException("Foreground guest owner is unavailable");
        Bundle request = new Bundle();
        request.putBinder("processToken", owner.token);
        request.putLong("generation", owner.userGeneration);
        request.putParcelable("proxyIntent", new Intent(intent));
        return request;
    }

    private static Bundle call(String action, Bundle request) {
        return NexBoxCore.getBActivityManager().foregroundServiceOperation(action, request);
    }

    private static void requireMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new SecurityException("Foreground proxy lifecycle must run on main");
    }

    private static final class State {
        final int id;
        final int type;
        final Notification notification;
        final long sequence;
        State(int id, int type, Notification notification, long sequence) {
            this.id = id; this.type = type; this.notification = notification; this.sequence = sequence;
        }
    }

    private static final class Target {
        final ProxyService proxy;
        final IBinder frameworkToken;
        Intent intent;
        State state;
        Object platform;
        Method method;
        Target(ProxyService proxy, IBinder frameworkToken, Intent intent) {
            this.proxy = proxy; this.frameworkToken = frameworkToken; this.intent = new Intent(intent);
        }
    }
}
