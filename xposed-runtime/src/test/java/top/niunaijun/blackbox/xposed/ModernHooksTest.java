package top.niunaijun.blackbox.xposed;

import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class ModernHooksTest {
    // Use java.lang.String as a non-framework executable; the in-memory backend never hooks it.
    private final Method target = method();
    private static Method method() {
        try { return String.class.getMethod("trim"); }
        catch (NoSuchMethodException error) { throw new AssertionError(error); }
    }
    static final class Backend implements ModernHooks.Backend {
        final Map<Executable, XposedBridge.CopyOnWriteSortedSet<XposedBridge.Interceptor>> methods = new HashMap<>();
        @Override public void add(Executable target, XposedBridge.Interceptor callback) {
            methods.computeIfAbsent(target, key -> new XposedBridge.CopyOnWriteSortedSet<>()).add(callback);
        }
        @Override public boolean replace(Executable target, XposedBridge.Interceptor previous, XposedBridge.Interceptor next) {
            return methods.get(target).replace(previous, next);
        }
        @Override public void remove(Executable target, XposedBridge.Interceptor callback) { methods.get(target).remove(callback); }
        Object[] snapshot(Executable target) { return methods.get(target).getSnapshot(); }
    }
    private Object call(Object[] hooks, int index) throws Throwable {
        if (index == hooks.length) return "origin";
        return ((XposedBridge.Interceptor) hooks[index]).intercept(target, "receiver", new Object[0],
                (self, args) -> call(hooks, index + 1));
    }
    @Test public void sameIdReplacesAtomicallyAndOldHandlesAreHarmless() throws Throwable {
        Backend backend = new Backend();
        ModernHooks hooks = new ModernHooks(false, backend);
        var old = hooks.builder(target).setId("id").intercept(chain -> "old");
        Object[] before = backend.snapshot(target);
        var replacement = hooks.builder(target).setId("id").intercept(chain -> "new");
        old.unhook();
        assertEquals("old", call(before, 0));
        assertEquals("new", call(backend.snapshot(target), 0));
        assertThrows(IllegalStateException.class, () -> old.replaceHook(chain -> "invalid"));
        replacement.unhook(); replacement.unhook();
        assertEquals("origin", call(backend.snapshot(target), 0));
    }
    @Test public void idsCannotCrossModuleBoundaries() throws Throwable {
        Backend backend = new Backend();
        ModernHooks first = new ModernHooks(false, backend), second = new ModernHooks(false, backend);
        first.builder(target).setId("same").setPriority(100).intercept(chain -> "first:" + chain.proceed());
        second.builder(target).setId("same").intercept(chain -> "second");
        assertEquals(2, backend.snapshot(target).length);
        assertEquals("first:second", call(backend.snapshot(target), 0));
        first.clear();
        assertEquals("second", call(backend.snapshot(target), 0));
    }
    @Test public void replacementRetainsPriorityIdAndExceptionMode() throws Throwable {
        Backend backend = new Backend();
        ModernHooks hooks = new ModernHooks(true, backend);
        var high = hooks.builder(target).setId("high").setPriority(200).intercept(chain -> "old");
        hooks.builder(target).setPriority(10).intercept(chain -> "low");
        var next = high.replaceHook(chain -> { throw new IllegalStateException("protective"); });
        assertEquals("high", next.getId());
        assertEquals(200, ((XposedBridge.Interceptor) backend.snapshot(target)[0]).priority);
        assertEquals("low", call(backend.snapshot(target), 0));
    }
    @Test public void failureRetiresAlreadyCreatedBuilders() {
        Backend backend = new Backend();
        ModernHooks hooks = new ModernHooks(false, backend);
        var builder = hooks.builder(target);
        var handle = builder.intercept(chain -> "value");
        hooks.retire();
        assertEquals(0, backend.snapshot(target).length);
        assertThrows(IllegalStateException.class, () -> builder.intercept(chain -> "new"));
        assertThrows(IllegalStateException.class, () -> handle.replaceHook(chain -> "new"));
    }
    @Test public void replacementKeepsTieOrderEvenWhenAnotherHookIsAddedLater() throws Throwable {
        Backend backend = new Backend();
        ModernHooks first = new ModernHooks(false, backend), second = new ModernHooks(false, backend);
        var original = first.builder(target).intercept(chain -> "old:" + chain.proceed());
        second.builder(target).intercept(chain -> "second");
        var replacement = original.replaceHook(chain -> "replacement:" + chain.proceed());
        first.builder(target).intercept(chain -> "last");
        original.unhook();
        assertEquals("replacement:second", call(backend.snapshot(target), 0));
        replacement.unhook();
        assertEquals("second", call(backend.snapshot(target), 0));
    }
}
