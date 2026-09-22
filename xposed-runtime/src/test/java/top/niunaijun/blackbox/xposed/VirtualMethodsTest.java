package top.niunaijun.blackbox.xposed;

import org.junit.Test;
import static org.junit.Assert.*;

public class VirtualMethodsTest {
    static class Parent {
        public String method() { return "parent"; }
        private String privateMethod() { return "parent"; }
        public static String staticMethod() { return "parent"; }
    }
    static class Child extends Parent {
        @Override public String method() { return "child"; }
        public String privateMethod() { return "child"; }
        public static String staticMethod() { return "child"; }
    }
    @Test public void virtualInvocationSelectsOverride() throws Exception {
        assertEquals(Child.class, VirtualMethods.resolve(Parent.class.getDeclaredMethod("method"), new Child()).getDeclaringClass());
    }
    @Test public void privateAndStaticMethodsAreNotOverrides() throws Exception {
        assertEquals(Parent.class, VirtualMethods.resolve(Parent.class.getDeclaredMethod("privateMethod"), new Child()).getDeclaringClass());
        assertEquals(Parent.class, VirtualMethods.resolve(Parent.class.getDeclaredMethod("staticMethod"), new Child()).getDeclaringClass());
    }
}
