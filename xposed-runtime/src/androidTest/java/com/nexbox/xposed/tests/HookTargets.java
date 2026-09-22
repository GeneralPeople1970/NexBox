package com.nexbox.xposed.tests;

public class HookTargets {
    public static String fromModule(String value) { return value; }
    public static int increment(int value) { return value + 1; }
    public static String mixed() { return "origin"; }
    public static String replacement() { return "origin"; }
    public static String snapshot() { return "origin"; }
    public static class InitTracking { public static int initialized; }
    public static class InitTarget {
        public static int value;
        static { InitTracking.initialized++; value = 5; }
    }
    public static class Parent {
        public int value;
        public Parent(int value) { this.value = value; }
        public String name() { return "parent"; }
        public long widen(long value, char suffix) { return value + suffix; }
    }
    public static class Child extends Parent {
        public Child() { super(-1); }
        @Override public String name() { return "child"; }
    }
}
