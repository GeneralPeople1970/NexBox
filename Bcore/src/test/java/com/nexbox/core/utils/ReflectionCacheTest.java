package com.nexbox.core.utils;

import com.nexbox.reflection.NexReflection;
import com.nexbox.reflection.annotation.BClass;
import com.nexbox.reflection.annotation.BConstructor;
import com.nexbox.reflection.annotation.BField;
import com.nexbox.reflection.annotation.BFieldCheckNotProcess;
import com.nexbox.reflection.annotation.BFieldSetNotProcess;
import com.nexbox.reflection.annotation.BMethodCheckNotProcess;
import com.nexbox.reflection.annotation.BParamClass;
import com.nexbox.reflection.utils.Reflector;

import org.junit.Before;
import org.junit.Test;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.Assert.*;

public class ReflectionCacheTest {
    @Before public void clearCaches() {
        NexReflection.clearCaches();
    }

    @Test public void equalReceiversDoNotShareABoundProxy() throws Exception {
        Receiver first = new Receiver("first");
        Receiver second = new Receiver("second");
        Mirror firstMirror = NexReflection.create(Mirror.class, first, false);
        Mirror secondMirror = NexReflection.create(Mirror.class, second, false);
        assertSame(firstMirror, NexReflection.create(Mirror.class, first, false));
        assertNotSame(firstMirror, secondMirror);
        assertEquals("first!", firstMirror.echo("!"));
        assertEquals("second!", secondMirror.echo("!"));
        firstMirror._set_value("changed");
        assertEquals("changed", firstMirror.value());
        assertEquals("second", secondMirror.value());
    }

    @Test public void metadataAndMemberLookupsAreReusedWithoutBindingACaller() throws Exception {
        Receiver receiver = new Receiver("value");
        Mirror mirror = NexReflection.create(Mirror.class, receiver, true);
        Field field = mirror._check_value();
        assertSame(field, mirror._check_value());
        field.setAccessible(false);
        assertEquals("value", mirror.value());
        assertSame(mirror._check_echo(""), mirror._check_echo(""));
        Reflector first = Reflector.on(Receiver.class).method("echo", String.class);
        Reflector second = Reflector.on(Receiver.class).method("echo", String.class);
        assertSame(first.getMethod(), second.getMethod());
        assertEquals("value-a", first.callByCaller(receiver, "-a"));
        assertEquals("other-b", second.callByCaller(new Receiver("other"), "-b"));
    }

    @Test public void missingProbesStayNullableAndStrictCallsKeepTheirCause() throws Exception {
        Receiver receiver = new Receiver("value");
        Mirror quiet = NexReflection.create(Mirror.class, receiver, false);
        Mirror strict = NexReflection.create(Mirror.class, receiver, true);
        assertNotSame(quiet, strict);
        assertNull(strict._check_missing());
        assertNull(strict._check_missing());
        assertNull(strict._check_missingField());
        assertNull(quiet.missing());
        Exception missing = assertThrows(Exception.class, strict::missing);
        assertTrue(missing.getCause() instanceof NoSuchMethodException);
        Exception invoked = assertThrows(Exception.class, strict::fail);
        assertSame(receiver.failure, invoked.getCause());
    }

    @Test public void constructorsAndOldProxiesStillWorkAfterAnEpochChange() throws Exception {
        Mirror factory = NexReflection.create(Mirror.class, null, true);
        Receiver created = factory.construct("constructed");
        Mirror mirror = NexReflection.create(Mirror.class, created, true);
        Field before = mirror._check_value();
        NexReflection.clearCaches();
        Field after = mirror._check_value();
        assertEquals(before, after);
        assertNotSame(before, after);
        assertEquals("constructed", mirror.value());
        assertEquals("constructed!", mirror.echo("!"));
    }

    @Test public void sameBinaryNameFromDifferentLoadersDoesNotMatchASignature() throws Exception {
        Class<?> first = reloadArgument();
        Class<?> second = reloadArgument();
        assertEquals(first.getName(), second.getName());
        assertNotSame(first, second);
        Reflector valid = Reflector.on(first).method("identity", first);
        Exception failure = assertThrows(Exception.class,
                () -> Reflector.on(first).method("identity", second));
        assertTrue(failure.getCause() instanceof NoSuchMethodException);
        assertSame(valid.getMethod(), Reflector.on(first).method("identity", first).getMethod());
        assertNotSame(valid.getMethod(), Reflector.on(second).method("identity", second).getMethod());
    }

    @Test public void coreAndMirrorHelpersShareMembersButKeepIndependentCallerState() throws Exception {
        Reflector mirrorHelper = Reflector.on(Receiver.class).method("echo", String.class);
        CoreReflector coreHelper = new CoreReflector(Receiver.class);
        coreHelper.method("echo", String.class).bind(new Receiver("core"));
        assertSame(mirrorHelper.getMethod(), coreHelper.selectedMethod());
        assertEquals("core!", coreHelper.call("!"));
        assertEquals("mirror?", mirrorHelper.callByCaller(new Receiver("mirror"), "?"));
        coreHelper.constructor(String.class);
        Receiver created = coreHelper.newInstance("new");
        assertEquals("new", com.nexbox.core.utils.Reflector.with(created).field("value").get());
        var quiet = com.nexbox.core.utils.Reflector.QuietReflector.on(Receiver.class).method("missing");
        assertNull(quiet.call());
        assertTrue(quiet.getIgnored().getCause() instanceof NoSuchMethodException);
        Method first = com.nexbox.core.utils.Reflector.findMethodByFirstName(Receiver.class, "echo");
        assertSame(first, com.nexbox.core.utils.Reflector.findMethodByFirstName(Receiver.class, "echo"));
    }

    private static final class CoreReflector extends com.nexbox.core.utils.Reflector {
        CoreReflector(Class<?> type) { mType = type; }
        Method selectedMethod() { return mMethod; }
    }

    private static Class<?> reloadArgument() throws Exception {
        String name = LoaderArgument.class.getName();
        byte[] bytes;
        try (InputStream input = ReflectionCacheTest.class.getResourceAsStream(
                "/" + name.replace('.', '/') + ".class")) {
            assertNotNull(input);
            bytes = input.readAllBytes();
        }
        return new ClassLoader(ReflectionCacheTest.class.getClassLoader()) {
            Class<?> define() { return defineClass(name, bytes, 0, bytes.length); }
        }.define();
    }

    public static class LoaderArgument {
        public static LoaderArgument identity(LoaderArgument value) { return value; }
    }

    public static class Receiver {
        private String value;
        final IllegalStateException failure = new IllegalStateException("original");

        private Receiver(String value) { this.value = value; }
        private String echo(String suffix) { return value + suffix; }
        private String fail() { throw failure; }
        @Override public boolean equals(Object other) { return other instanceof Receiver; }
        @Override public int hashCode() { return 0; }
    }

    @BClass(Receiver.class)
    public interface Mirror {
        @BField String value();
        @BFieldSetNotProcess void _set_value(Object value);
        @BFieldCheckNotProcess Field _check_value();
        @BFieldCheckNotProcess Field _check_missingField();
        @BMethodCheckNotProcess Method _check_echo(@BParamClass(String.class) Object suffix);
        @BMethodCheckNotProcess Method _check_missing();
        String echo(@BParamClass(String.class) Object suffix);
        String missing() throws Exception;
        String fail() throws Exception;
        @BConstructor Receiver construct(@BParamClass(String.class) Object value);
    }
}
