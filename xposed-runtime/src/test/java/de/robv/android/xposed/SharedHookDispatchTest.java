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
}
