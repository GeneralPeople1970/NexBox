package top.niunaijun.blackbox.xposed;

import org.junit.Test;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class ModernHookChainTest {
    public static String target(String value) { return value; }
    public static int countTarget(String value) { return value.length(); }
    private Method target() throws Exception { return getClass().getMethod("target", String.class); }
    @Test public void argumentsAreImmutableAndProceedCanChangeThem() throws Throwable {
        var chain = new ModernHookChain(target(), null, new Object[]{"old"}, (self, args) -> args[0]);
        assertEquals("new", chain.invoke(c -> {
            assertThrows(UnsupportedOperationException.class, () -> c.getArgs().set(0, "bad"));
            return c.proceed(new Object[]{"new"});
        }, true));
        assertThrows(IllegalStateException.class, chain::getArgs);
    }
    @Test public void protectiveFailureBeforeProceedCallsOriginalOnce() throws Throwable {
        AtomicInteger calls = new AtomicInteger();
        var chain = new ModernHookChain(getClass().getMethod("countTarget", String.class), null, new Object[]{"arg"}, (self, args) -> calls.incrementAndGet());
        assertEquals(1, chain.invoke(c -> { throw new IllegalStateException("hook"); }, true));
        assertEquals(1, calls.get());
    }
    @Test public void protectiveFailureAfterProceedDoesNotDuplicateSideEffects() throws Throwable {
        AtomicInteger calls = new AtomicInteger();
        var chain = new ModernHookChain(getClass().getMethod("countTarget", String.class), null, new Object[]{"arg"}, (self, args) -> calls.incrementAndGet());
        assertEquals(1, chain.invoke(c -> { c.proceed(); throw new IllegalStateException("hook"); }, true));
        assertEquals(1, calls.get());
    }
    @Test public void originalExceptionAndPassthroughExceptionKeepIdentity() throws Throwable {
        var failure = new IllegalArgumentException("original");
        var chain = new ModernHookChain(target(), null, new Object[]{"arg"}, (self, args) -> { throw failure; });
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> chain.invoke(c -> c.proceed(), true)));
        var other = new ModernHookChain(target(), null, new Object[]{"arg"}, (self, args) -> "ignored");
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> other.invoke(c -> { throw failure; }, false)));
    }
    @Test public void cannotMoveChainToAnotherThread() throws Throwable {
        var chain = new ModernHookChain(target(), null, new Object[]{"arg"}, (self, args) -> args[0]);
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        chain.invoke(c -> {
            Thread thread = new Thread(() -> { try { c.proceed(); } catch (Throwable e) { failure.set(e); } });
            thread.start(); thread.join(); return c.proceed();
        }, true);
        assertTrue(failure.get() instanceof IllegalStateException);
    }
    @Test public void invalidReturnTypeIsProtectedBeforeReachingTheArtUnboxStub() throws Throwable {
        var chain = new ModernHookChain(getClass().getMethod("countTarget", String.class), null, new Object[]{"abc"}, (self, args) -> 3);
        assertEquals(3, chain.invoke(c -> "not an int", true));
    }
}
