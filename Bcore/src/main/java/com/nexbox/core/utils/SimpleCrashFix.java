package com.nexbox.core.utils;

/** Keeps context compatibility initialization separate from the process exception handler. */
public final class SimpleCrashFix {
    private static boolean installed;

    private SimpleCrashFix() { }

    public static synchronized void installSimpleFix() {
        if (installed) return;
        ContextWrapperHook.installHook();
        installed = true;
    }
}
