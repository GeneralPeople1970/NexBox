package com.nexbox.fixture.xposedtarget;

public final class ProbeState {
    public static boolean factoryHooked;
    public static boolean factoryObservedHook;
    public static boolean customLoaderReady;
    public static String value() { return "original"; }
}
