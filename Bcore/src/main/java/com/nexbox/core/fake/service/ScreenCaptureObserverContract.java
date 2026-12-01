package com.nexbox.core.fake.service;

import android.app.Activity;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.system.am.IBActivityManagerService;
import com.nexbox.core.entity.AppConfig;
import com.nexbox.core.fake.frameworks.BActivityManager;
import com.nexbox.core.utils.Slog;
import com.nexbox.core.utils.compat.FrameworkMemberAccess;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/** Keep the platform's real per-Activity observer; only ownership and cleanup are local. */
public final class ScreenCaptureObserverContract {
    private static final String REGISTER = "registerScreenCaptureObserver";
    private static final String UNREGISTER = "unregisterScreenCaptureObserver";
    private static final String PERMISSION = "android.permission.DETECT_SCREEN_CAPTURE";
    private static final Object LOCK = new Object();
    // Values hold neither weak observer key nor Activity. A registered local Binder is kept
    // alive by system_server's remote reference; the token capability itself must stay usable
    // until unregister returns, even if an app releases its Activity reference first.
    private static final Map<IBinder, List<Registration>> REGISTRATIONS = new WeakHashMap<>();
    private static final Map<IBinder, ActivityLifetime> ACTIVITY_LIFETIMES = new WeakHashMap<>();
    private static long diagnosticWindow;
    private static int diagnosticCount;

    private ScreenCaptureObserverContract() { }

    static boolean handles(Method method) {
        return REGISTER.equals(method.getName()) || UNREGISTER.equals(method.getName());
    }

    static Object invoke(Object service, Method method, Object[] args) throws Throwable {
        if (!NexBoxCore.get().isGuestProcess()) return original(service, method, args);
        Class<?> observerType = requireSignature(method, args);
        IBinder token = (IBinder) args[0];
        IInterface observer = (IInterface) args[1];
        IBinder observerBinder = observer.asBinder();
        if (token == null || observerBinder == null) throw new IllegalArgumentException("Missing screen capture endpoint");
        if (!(observerBinder instanceof Binder) || observerBinder != observer) {
            throw new SecurityException("Screen capture callback must belong to this guest process");
        }
        AppConfig config = NexBoxCore.getAppConfig();
        if (config == null) throw new SecurityException("Screen capture requires a bound guest");
        Object[] request = new Object[]{token, observer};
        boolean register = REGISTER.equals(method.getName());
        Registration entry;
        ActivityLifetime lifetime;
        boolean knownRegistration;
        synchronized (LOCK) {
            lifetime = ACTIVITY_LIFETIMES.get(token);
            if (register && (lifetime == null || lifetime.destroyed || lifetime.activity.get() == null)) {
                throw new SecurityException("Screen capture Activity instance is not live");
            }
            entry = find(observerBinder, token, config);
            knownRegistration = entry != null && entry.mayBeRegistered;
        }
        try {
            // Releasing an already validated resource must survive Activity destruction or a
            // later declaration/lifetime failure. Unknown endpoints must still prove ownership.
            if (register || !knownRegistration) {
                GuestPermissionChecks.requireDeclaredAny(PERMISSION);
                IBActivityManagerService activities = BActivityManager.get().getService();
                if (activities == null) throw new IllegalStateException("Activity ownership service unavailable");
                activities.validateScreenCaptureActivity(token);
            }
            Method unregister = register ? unregisterMethod(method, observerType) : method;
            synchronized (LOCK) {
                if (register && (lifetime != ACTIVITY_LIFETIMES.get(token) || lifetime.destroyed)) {
                    throw new SecurityException("Screen capture Activity was destroyed while validating");
                }
                entry = find(observerBinder, token, config);
                if (entry != null && entry.busy) throw new IllegalStateException("Screen capture operation is in progress");
                if (register && entry != null && entry.retired) {
                    throw new IllegalStateException("Previous screen capture cleanup is unconfirmed");
                }
                if (register && entry != null && entry.lifetime != lifetime) {
                    throw new IllegalStateException("Screen capture observer belongs to an earlier Activity instance");
                }
                if (entry == null) {
                    entry = new Registration(config, token, observer, service, unregister, lifetime);
                    REGISTRATIONS.computeIfAbsent(observerBinder, ignored -> new ArrayList<>()).add(entry);
                }
                entry.busy = true;
            }
        } catch (Throwable failure) {
            diagnostic(config, method.getName(), "rejected", failure.getClass().getSimpleName());
            throw failure;
        }
        Object result;
        try {
            result = original(service, method, request);
        } catch (Throwable failure) {
            boolean clean;
            synchronized (LOCK) {
                entry.busy = false;
                if (register) {
                    // Binder failure can follow a committed registration. Attempt only its
                    // exact inverse, never replay the registration or invent a successful result.
                    entry.mayBeRegistered = true;
                    entry.retired = true;
                }
                clean = register || entry.retired;
            }
            if (clean) cleanup(entry, "operationFailed");
            diagnostic(config, method.getName(), "failed", failure.getClass().getSimpleName());
            throw failure;
        }
        boolean clean;
        synchronized (LOCK) {
            entry.busy = false;
            entry.mayBeRegistered = register;
            clean = register && entry.retired;
            if (!register) remove(entry);
        }
        diagnostic(config, method.getName(), "systemReturned", "void_result");
        if (clean) cleanup(entry, "activityDestroyedDuringRegister");
        return result;
    }

    private static Class<?> requireSignature(Method method, Object[] args) {
        Class<?>[] types = method.getParameterTypes();
        if (!"android.app.IActivityTaskManager".equals(method.getDeclaringClass().getName())
                || method.getDeclaringClass().getClassLoader() != IBinder.class.getClassLoader()
                || Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class
                || types.length != 2 || types[0] != IBinder.class
                || !"android.app.IScreenCaptureObserver".equals(types[1].getName())
                || types[1].getClassLoader() != IBinder.class.getClassLoader()
                || args == null || args.length != 2 || !(args[0] instanceof IBinder)
                || !(args[1] instanceof IInterface) || !types[1].isInstance(args[1])) {
            ServiceContractDiagnostics.record("ScreenCapture", method.getName(), "rejected", "unknown_signature");
            throw new UnsupportedOperationException("Unsupported screen capture observer signature");
        }
        return types[1];
    }

    private static Method unregisterMethod(Method register, Class<?> observer) throws ReflectiveOperationException {
        Method method;
        try { method = register.getDeclaringClass().getDeclaredMethod(UNREGISTER, IBinder.class, observer); }
        catch (NoSuchMethodException | SecurityException filtered) {
            method = HiddenApiBypass.getDeclaredMethod(register.getDeclaringClass(), UNREGISTER, IBinder.class, observer);
        }
        if (method.getDeclaringClass() != register.getDeclaringClass() || method.getReturnType() != void.class
                || Modifier.isStatic(method.getModifiers())) throw new IllegalStateException("Invalid screen capture cleanup signature");
        method.setAccessible(true);
        return method;
    }

    private static Object original(Object service, Method method, Object[] args) throws Throwable {
        try { return method.invoke(service, args); }
        catch (InvocationTargetException wrapped) { throw wrapped.getCause() == null ? wrapped : wrapped.getCause(); }
    }

    private static final class Registration {
        final AppConfig config;
        final IBinder token;
        final WeakReference<IInterface> observer;
        final Object service;
        final Method unregister;
        final ActivityLifetime lifetime;
        boolean busy, mayBeRegistered, retired;
        Registration(AppConfig config, IBinder token, IInterface observer, Object service, Method unregister,
                     ActivityLifetime lifetime) {
            this.config = config;
            this.token = token;
            this.observer = new WeakReference<>(observer);
            this.service = service;
            this.unregister = unregister;
            this.lifetime = lifetime;
        }
    }

    private static final class ActivityLifetime {
        final WeakReference<Activity> activity;
        boolean destroyed;
        ActivityLifetime(Activity activity) { this.activity = new WeakReference<>(activity); }
    }

    /** HCallback synchronously binds the core ActivityRecord before app onCreate is entered. */
    public static void activityCreated(Activity activity) {
        if (!NexBoxCore.get().isGuestProcess() || android.os.Build.VERSION.SDK_INT < 34) return;
        try {
            IBinder token = (IBinder) FrameworkMemberAccess.Member.ACTIVITY_TOKEN.read(activity);
            if (token == null) throw new IllegalStateException("Screen capture Activity token unavailable");
            synchronized (LOCK) {
                ActivityLifetime previous = ACTIVITY_LIFETIMES.get(token);
                if (previous != null && previous.activity.get() == activity && !previous.destroyed) return;
                ACTIVITY_LIFETIMES.put(token, new ActivityLifetime(activity));
            }
        } catch (Throwable failure) {
            // Unavailable optional metadata must not crash every Activity. A later screenshot
            // registration still fails closed because it has no validated live instance.
            ServiceContractDiagnostics.record("ScreenCapture", "activityCreated", "unavailable", failure.getClass().getSimpleName());
        }
    }

    /** LOCK is held. Collected endpoints cannot authorize a later cleanup call. */
    private static Registration find(IBinder observer, IBinder token, AppConfig config) {
        List<Registration> entries = REGISTRATIONS.get(observer);
        if (entries == null) return null;
        entries.removeIf(entry -> entry.observer.get() == null);
        for (Registration entry : entries) if (entry.config == config && token.equals(entry.token)) return entry;
        return null;
    }

    private static void remove(Registration target) {
        Iterator<List<Registration>> lists = REGISTRATIONS.values().iterator();
        while (lists.hasNext()) {
            List<Registration> entries = lists.next();
            entries.remove(target);
            if (entries.isEmpty()) lists.remove();
        }
    }

    /** Called in instrumentation's finally; cleanup must never replace the app's Throwable. */
    public static void activityDestroyed(Activity activity) {
        try {
            if (!NexBoxCore.get().isGuestProcess() || android.os.Build.VERSION.SDK_INT < 34) return;
            IBinder token = (IBinder) FrameworkMemberAccess.Member.ACTIVITY_TOKEN.read(activity);
            if (token == null) throw new IllegalStateException("Activity token unavailable during screen capture cleanup");
            List<Registration> cleanup = new ArrayList<>();
            synchronized (LOCK) {
                ActivityLifetime lifetime = ACTIVITY_LIFETIMES.get(token);
                if (lifetime == null) {
                    lifetime = new ActivityLifetime(activity);
                    ACTIVITY_LIFETIMES.put(token, lifetime);
                }
                // A late old-instance destroy must not retire a new instance sharing the OS token.
                if (lifetime.activity.get() == activity) lifetime.destroyed = true;
                for (List<Registration> entries : REGISTRATIONS.values()) for (Registration entry : entries) {
                    if (token.equals(entry.token) && entry.lifetime != null
                            && entry.lifetime.activity.get() == activity) {
                        entry.retired = true;
                        cleanup.add(entry);
                    }
                }
            }
            for (Registration entry : cleanup) cleanup(entry, "activityDestroyed");
        } catch (Throwable failure) {
            ServiceContractDiagnostics.record("ScreenCapture", "activityDestroyed", "cleanupUnconfirmed", failure.getClass().getSimpleName());
        }
    }

    private static void cleanup(Registration entry, String reason) {
        try { cleanupInternal(entry, reason); }
        catch (Throwable failure) {
            synchronized (LOCK) { entry.busy = false; }
            diagnostic(entry.config, UNREGISTER, "cleanupUnconfirmed", failure.getClass().getSimpleName());
        }
    }

    private static void cleanupInternal(Registration entry, String reason) {
        IBinder token;
        IInterface observer;
        synchronized (LOCK) {
            if (entry.busy || !entry.mayBeRegistered) return;
            token = entry.token;
            observer = entry.observer.get();
            if (token == null || observer == null) { remove(entry); return; }
            entry.busy = true;
        }
        boolean returned = false;
        try {
            original(entry.service, entry.unregister, new Object[]{token, observer});
            returned = true;
            diagnostic(entry.config, UNREGISTER, "cleanupSystemReturned", reason);
        } catch (Throwable failure) {
            diagnostic(entry.config, UNREGISTER, "cleanupUnconfirmed", failure.getClass().getSimpleName());
        } finally {
            synchronized (LOCK) {
                entry.busy = false;
                if (returned) { entry.mayBeRegistered = false; remove(entry); }
            }
        }
    }

    private static void diagnostic(AppConfig config, String method, String stage, String reason) {
        try {
            synchronized (LOCK) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - diagnosticWindow >= 60_000L) { diagnosticWindow = now; diagnosticCount = 0; }
                if (diagnosticCount++ >= 30) return;
            }
            String message = "method=" + method + " stage=" + stage + " reason=" + reason
                    + " package=" + config.packageName + " userId=" + config.userId
                    + " generation=" + config.userGeneration + " callback=original token=omitted";
            if (stage.endsWith("Returned")) Slog.d("ScreenCapture", message);
            else Slog.w("ScreenCapture", message);
        } catch (Throwable ignored) { /* Optional evidence does not change registration or destruction. */ }
    }
}
