package com.nexbox.fixture.xposed;

import io.github.libxposed.api.XposedModule;

/** Deliberately compiled against the published API, with no runtime implementation dependency. */
public class Entry extends XposedModule {
    private boolean loaded;
    private final java.util.Set<String> packages = new java.util.HashSet<>();
    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        if (getApiVersion() != 102 || param.isSystemServer()) throw new AssertionError("Wrong framework identity");
        if ((getFrameworkProperties() & PROP_CAP_REMOTE) != 0) throw new AssertionError("False remote capability");
        try {
            Class.forName("de.robv.android.xposed.XposedBridge", false, getClass().getClassLoader());
            throw new AssertionError("API 102 leaked legacy APIs");
        } catch (ClassNotFoundException expected) { }
        loaded = true;
    }
    @Override public void onPackageLoaded(PackageLoadedParam param) {
        if (!loaded || !packages.add(param.getPackageName())) throw new AssertionError("Lifecycle order/duplicate package");
        if (param.getPackageName().startsWith("com.nexbox.fixture.xposedtarget")) {
            try {
                ClassLoader loader = param.getDefaultClassLoader();
                Class<?> state = loader.loadClass("com.nexbox.fixture.xposedtarget.ProbeState");
                Class<?> factory = loader.loadClass("com.nexbox.fixture.xposedtarget.ProbeFactory");
                hook(factory.getDeclaredConstructor()).intercept(chain -> {
                    state.getField("factoryHooked").setBoolean(null, true);
                    return chain.proceed();
                });
            } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        }
    }
    @Override public void onPackageReady(PackageReadyParam param) {
        if (!packages.contains(param.getPackageName()) || param.getAppComponentFactory() == null) throw new AssertionError("Lifecycle order");
        try {
            if (param.getPackageName().startsWith("com.nexbox.fixture.xposedtarget")) {
                Class<?> state = param.getClassLoader().loadClass("com.nexbox.fixture.xposedtarget.ProbeState");
                state.getField("customLoaderReady").setBoolean(null,
                        param.getClassLoader() != param.getDefaultClassLoader()
                                && param.getAppComponentFactory().getClass().getName().endsWith("ProbeFactory"));
                hook(state.getMethod("value")).intercept(chain -> "api102:" + chain.proceed());
                return;
            }
            Class<?> target = param.getClassLoader().loadClass("com.nexbox.xposed.tests.HookTargets");
            var handle = hook(target.getMethod("fromModule", String.class)).setId("fixture")
                    .intercept(chain -> "old");
            hook(target.getMethod("fromModule", String.class)).setId("fixture")
                    .intercept(chain -> "fixture:" + chain.proceed());
            handle.unhook(); // Stale handles must not unhook the replacement.
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }
}
