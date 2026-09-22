package com.nexbox.fixture.xposedtarget;

import android.app.AppComponentFactory;
import android.content.pm.ApplicationInfo;

public final class ProbeFactory extends AppComponentFactory {
    public ProbeFactory() { ProbeState.factoryObservedHook = ProbeState.factoryHooked; }
    @Override public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo info) {
        return new ClassLoader(cl) {};
    }
}
