package com.nexbox.fixture.xposed;

import io.github.libxposed.api.XposedModule;

public class DetachedEntry extends XposedModule {
    @Override public void onModuleLoaded(ModuleLoadedParam param) { detach(); detach(); }
    @Override public void onPackageLoaded(PackageLoadedParam param) { throw new AssertionError("Detached entry was called"); }
    @Override public void onPackageReady(PackageReadyParam param) { throw new AssertionError("Detached entry was called"); }
}
