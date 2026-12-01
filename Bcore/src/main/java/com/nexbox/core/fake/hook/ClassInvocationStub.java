package com.nexbox.core.fake.hook;

import com.nexbox.core.utils.Slog;

import android.text.TextUtils;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.nexbox.core.utils.MethodParameterUtils;


public abstract class ClassInvocationStub implements InvocationHandler, IInjectHook {
    public static final String TAG = ClassInvocationStub.class.getSimpleName();

    private final Map<String, MethodHook> mMethodHookMap = new ConcurrentHashMap<>();
    private volatile String mInjectionState = "registered";
    private int mBindingFailures;
    private final AtomicLong mNextDelegateWarning = new AtomicLong();
    private volatile Object mBase;
    private volatile Object mProxyInvocation;
    private boolean onlyProxy;

    protected abstract Object getWho();

    protected abstract void inject(Object baseInvocation, Object proxyInvocation);

    protected void onBindMethod() {

    }

    protected Object getProxyInvocation() {
        return mProxyInvocation;
    }

    protected Object getBase() {
        return mBase;
    }

    protected final void replaceBaseInvocation(Object base) {
        if (base == null) throw new IllegalArgumentException("Base invocation is required");
        mBase = base;
    }

    protected void onlyProxy(boolean o) {
        onlyProxy = o;
    }

    @Override
    public void injectHook() {
        mInjectionState = "resolving";
        mBindingFailures = 0;
        try {
            mBase = getWho();
            if (mBase == null) {
                mInjectionState = "unavailable";
                return;
            }
            mProxyInvocation = Proxy.newProxyInstance(mBase.getClass().getClassLoader(),
                    MethodParameterUtils.getAllInterface(mBase.getClass()), this);
            onBindMethod();
            for (Class<?> declaredClass : getClass().getDeclaredClasses()) {
                initAnnotation(declaredClass);
            }
            ScanClass scanClass = getClass().getAnnotation(ScanClass.class);
            if (scanClass != null) {
                for (Class<?> aClass : scanClass.value()) {
                    for (Class<?> declaredClass : aClass.getDeclaredClasses()) {
                        initAnnotation(declaredClass);
                    }
                }
            }
            // Bind handlers before the proxy becomes visible through framework caches.
            if (!onlyProxy) inject(mBase, mProxyInvocation);
            mInjectionState = mBindingFailures == 0 ? (onlyProxy ? "proxy_only" : "injected") : "partial";
        } catch (RuntimeException | LinkageError failure) {
            mInjectionState = "failed";
            throw failure;
        }
    }

    public final String getInjectionState() { return mInjectionState; }
    public final int getRegisteredMethodCount() { return mMethodHookMap.size(); }
    protected final boolean hasRegisteredMethodHook(String methodName) {
        return methodName != null && mMethodHookMap.containsKey(methodName);
    }
    protected final Set<String> getRegisteredMethodHookNames() {
        return new HashSet<>(mMethodHookMap.keySet());
    }
    protected final Set<String> getBaseMethodNames() {
        Object base = mBase;
        if (base == null) return java.util.Collections.emptySet();
        Set<String> names = new HashSet<>();
        for (Method method : base.getClass().getMethods()) names.add(method.getName());
        for (Class<?> interfaceClass : MethodParameterUtils.getAllInterface(base.getClass())) {
            for (Method method : interfaceClass.getMethods()) names.add(method.getName());
        }
        return names;
    }
    public final boolean hasInstalledProxy() {
        return mBase != null && mProxyInvocation != null && "injected".equals(mInjectionState);
    }

    private static MethodHook instantiateMethodHook(Class<?> clazz) throws Throwable {
        try {
            // Invoke here, in the original access-check caller class, without forcing accessibility.
            return (MethodHook) clazz.getDeclaredConstructor().newInstance();
        } catch (NoSuchMethodException missing) {
            throw (InstantiationException) new InstantiationException(clazz.getName()).initCause(missing);
        } catch (InvocationTargetException wrapped) {
            // Keep the original constructor failure reaching the existing logging boundary.
            throw wrapped.getTargetException();
        }
    }

    protected void initAnnotation(Class<?> clazz) {
        ProxyMethod proxyMethod = clazz.getAnnotation(ProxyMethod.class);
        if (proxyMethod != null) {
            final String name = proxyMethod.value();
            if (!TextUtils.isEmpty(name)) {
                try {
                    addMethodHook(name, instantiateMethodHook(clazz));
                } catch (Throwable t) {
                    mBindingFailures++;
                    Slog.e("ClassInvocationStub", "Container operation failed", t);
                }
            }
        }
        ProxyMethods proxyMethods = clazz.getAnnotation(ProxyMethods.class);
        if (proxyMethods != null) {
            String[] value = proxyMethods.value();
            for (String name : value) {
                try {
                    addMethodHook(name, instantiateMethodHook(clazz));
                } catch (Throwable t) {
                    mBindingFailures++;
                    Slog.e("ClassInvocationStub", "Container operation failed", t);
                }
            }
        }
    }

    protected void addMethodHook(MethodHook methodHook) {
        mMethodHookMap.put(methodHook.getMethodName(), methodHook);
    }

    protected void addMethodHook(String name, MethodHook methodHook) {
        mMethodHookMap.put(name, methodHook);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {











        MethodHook methodHook = mMethodHookMap.get(method.getName());
        if (methodHook == null || !methodHook.isEnable()) {
            try {
                return method.invoke(mBase, args);
            } catch (InvocationTargetException e) {
                if (e.getCause() instanceof SecurityException) logDelegateDenied(method);
                throw e.getCause() == null ? e : e.getCause();
            }
        }

        try {
            Object result = methodHook.beforeHook(mBase, method, args);
            if (result != null) {
                return result;
            }
            result = methodHook.hook(mBase, method, args);
            result = methodHook.afterHook(result);
            return result;
        } catch (InvocationTargetException failure) {
            // Hook implementations also call reflected platform methods. Keep the same
            // exception type as the direct path without replaying a possibly committed call.
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }

    private void logDelegateDenied(Method method) {
        try {
            long now = android.os.SystemClock.elapsedRealtime();
            long next = mNextDelegateWarning.get();
            if (now < next || !mNextDelegateWarning.compareAndSet(next, now + 5000)) return;
            Slog.w("HookContract", "action=delegate hook=" + getClass().getSimpleName()
                    + " method=" + method.getName() + " stage=denied reason=SecurityException mapped=false");
        } catch (Throwable ignored) { /* Preserve the platform denial. */ }
    }
}
