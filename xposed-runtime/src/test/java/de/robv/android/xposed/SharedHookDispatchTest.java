package de.robv.android.xposed;

import java.lang.reflect.Member;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class SharedHookDispatchTest {
    public static String target() { return "origin"; }
    @Test public void legacyBeforeAndAfterWrapModernContinuation() throws Throwable {
        List<String> sequence = new ArrayList<>();
        var legacy = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) { sequence.add("before"); }
            @Override protected void afterHookedMethod(MethodHookParam param) { sequence.add("after"); param.setResult("legacy:" + param.getResult()); }
        };
        var modern = new XposedBridge.Interceptor(50) {
            @Override public Object intercept(Member member, Object receiver, Object[] args, XposedBridge.OriginalCall next) throws Throwable {
                sequence.add("modern"); return "modern:" + next.invoke(receiver, args);
            }
        };
        assertEquals("legacy:modern:origin", XposedBridge.dispatch(getClass().getMethod("target"), null, new Object[0],
                new Object[]{legacy, modern}, (self, args) -> { sequence.add("original"); return "origin"; }));
        assertEquals(List.of("before", "modern", "original", "after"), sequence);
    }
    @Test public void outerLegacyAfterCanHandleAnInnerModernException() throws Throwable {
        var legacy = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) { if (param.hasThrowable()) param.setResult("recovered"); }
        };
        var modern = new XposedBridge.Interceptor(50) {
            @Override public Object intercept(Member member, Object receiver, Object[] args, XposedBridge.OriginalCall next) {
                throw new IllegalStateException("modern");
            }
        };
        assertEquals("recovered", XposedBridge.dispatch(getClass().getMethod("target"), null, new Object[0],
                new Object[]{legacy, modern}, (self, args) -> { throw new AssertionError("must not call original"); }));
    }

    @Test public void nestedModernContinuationsOnlyUnwindTheirOwnLegacyRange() throws Throwable {
        List<String> sequence = new ArrayList<>();
        XC_MethodHook outer = recordingLegacy("outer", sequence);
        XC_MethodHook middle = recordingLegacy("middle", sequence);
        XC_MethodHook inner = recordingLegacy("inner", sequence);
        XposedBridge.Interceptor first = recordingModern("first", sequence);
        XposedBridge.Interceptor second = recordingModern("second", sequence);
        assertEquals("origin", XposedBridge.dispatch(getClass().getMethod("target"), null, new Object[0],
                new Object[]{outer, first, middle, second, inner}, (self, args) -> {
                    sequence.add("original");
                    return "origin";
                }));
        assertEquals(List.of("outer-before", "first-before", "middle-before", "second-before",
                "inner-before", "original", "inner-after", "second-after", "middle-after",
                "first-after", "outer-after"), sequence);
    }

    @Test public void repeatedContinuationHasIndependentResultAndExceptionState() throws Throwable {
        List<XC_MethodHook.MethodHookParam> params = new ArrayList<>();
        var repeated = new XposedBridge.Interceptor(50) {
            @Override public Object intercept(Member member, Object receiver, Object[] args,
                                              XposedBridge.OriginalCall next) throws Throwable {
                assertEquals("recovered", next.invoke(receiver, new Object[]{"fail"}));
                return next.invoke(receiver, new Object[]{"ok"});
            }
        };
        var legacy = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                assertFalse(param.hasThrowable());
                assertNull(param.getResult());
                params.add(param);
            }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable()) param.setResult("recovered");
            }
        };
        assertEquals("ok", XposedBridge.dispatch(getClass().getMethod("target"), null, new Object[]{"unused"},
                new Object[]{repeated, legacy}, (self, args) -> {
                    if ("fail".equals(args[0])) throw new IllegalStateException("first call");
                    return args[0];
                }));
        assertEquals(2, params.size());
        assertNotSame(params.get(0), params.get(1));
    }

    @Test public void continuationKeepsSnapshotWhenCallbacksAreReplaced() throws Throwable {
        var callbacks = new XposedBridge.CopyOnWriteSortedSet<XC_MethodHook>();
        var oldHook = new XC_MethodHook(10) {
            @Override protected void afterHookedMethod(MethodHookParam param) { param.setResult("old"); }
        };
        var replacement = new XC_MethodHook(10) {
            @Override protected void afterHookedMethod(MethodHookParam param) { param.setResult("new"); }
        };
        var modern = new XposedBridge.Interceptor(50) {
            @Override public Object intercept(Member member, Object receiver, Object[] args,
                                              XposedBridge.OriginalCall next) throws Throwable {
                callbacks.replace(oldHook, replacement);
                return next.invoke(receiver, args);
            }
        };
        callbacks.add(modern);
        callbacks.add(oldHook);
        Member target = getClass().getMethod("target");
        assertEquals("old", XposedBridge.dispatch(target, null, new Object[0], callbacks.getSnapshot(),
                (self, args) -> "original"));
        assertEquals("new", XposedBridge.dispatch(target, null, new Object[0], callbacks.getSnapshot(),
                (self, args) -> "original"));
    }

    @Test public void recursiveDispatchDoesNotReuseOuterLegacyParam() throws Throwable {
        List<XC_MethodHook.MethodHookParam> params = new ArrayList<>();
        var legacy = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) { params.add(param); }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                param.setResult("[" + param.getResult() + "]");
            }
        };
        Member target = getClass().getMethod("target");
        Object[] snapshot = {legacy, recordingModern("modern", new ArrayList<>())};
        assertEquals("[[inner]]", XposedBridge.dispatch(target, null, new Object[0], snapshot,
                (self, args) -> XposedBridge.dispatch(target, self, args, snapshot,
                        (innerSelf, innerArgs) -> "inner")));
        assertEquals(2, params.size());
        assertNotSame(params.get(0), params.get(1));
    }

    private static XC_MethodHook recordingLegacy(String name, List<String> sequence) {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) { sequence.add(name + "-before"); }
            @Override protected void afterHookedMethod(MethodHookParam param) { sequence.add(name + "-after"); }
        };
    }

    private static XposedBridge.Interceptor recordingModern(String name, List<String> sequence) {
        return new XposedBridge.Interceptor(50) {
            @Override public Object intercept(Member member, Object receiver, Object[] args,
                                              XposedBridge.OriginalCall next) throws Throwable {
                sequence.add(name + "-before");
                Object result = next.invoke(receiver, args);
                sequence.add(name + "-after");
                return result;
            }
        };
    }
}
