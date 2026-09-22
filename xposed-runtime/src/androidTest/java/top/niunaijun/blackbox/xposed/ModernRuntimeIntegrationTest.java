package top.niunaijun.blackbox.xposed;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexbox.xposed.tests.HookTargets;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.libxposed.api.XposedInterface;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ModernRuntimeIntegrationTest {
    @BeforeClass public static void nativeReady() {
        boolean ready = NativeBridge.initializeGuest();
        assertTrue(NativeBridge.getError(), ready);
    }
    private File copyModule() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getContext();
        File apk = File.createTempFile("modern-module-", ".apk", context.getCacheDir());
        try (var input = context.getAssets().open("modern-module.apk"); var output = Files.newOutputStream(apk.toPath())) {
            assertTrue(apk.setReadOnly()); // Mark read-only before writing for Android 14 dynamic loading.
            input.transferTo(output);
        }
        return apk;
    }
    @Test public void realApi102ApkLoadsWithoutLegacyManifestAndHooksTarget() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getContext();
        File apk = copyModule();
        ApplicationInfo module = new ApplicationInfo(context.getApplicationInfo());
        module.packageName = "com.nexbox.fixture.xposed";
        module.sourceDir = module.publicSourceDir = apk.getPath();
        module.splitSourceDirs = null;
        List<String> results = new ArrayList<>();
        XposedRuntime.loadModules(context, getClass().getClassLoader(), context.getPackageName(), "test", 0,
                context.getApplicationInfo(), List.of(new XposedRuntime.ModuleSpec(module)),
                (name, loaded, detail) -> results.add(loaded + ":" + detail));
        assertEquals(results.toString(), 1, results.size());
        assertTrue(results.toString(), results.get(0).startsWith("true:"));
        assertEquals("fixture:hello", HookTargets.class.getMethod("fromModule", String.class).invoke(null, "hello"));
        // The ART hook does not require the module APK to be installed as a real host app.
    }
    @Test public void priorityAndLegacyHooksShareOneChain() throws Exception {
        var target = HookTargets.class.getMethod("mixed");
        ModernHooks hooks = new ModernHooks(true);
        var legacy = XposedBridge.hookMethod(target, new XC_MethodHook(50) {
            @Override protected void afterHookedMethod(MethodHookParam param) { param.setResult("legacy:" + param.getResult()); }
        });
        try {
            hooks.builder(target).setPriority(100).intercept(chain -> "modern:" + chain.proceed());
            assertEquals("modern:legacy:origin", target.invoke(null));
        } finally { hooks.clear(); legacy.unhook(); }
        assertEquals("origin", target.invoke(null));
    }
    @Test public void sameIdIsAtomicAndIsolatedPerModule() throws Exception {
        var target = HookTargets.class.getMethod("replacement");
        ModernHooks first = new ModernHooks(true), second = new ModernHooks(true);
        try {
            var old = first.builder(target).setId("id").intercept(chain -> "old");
            var next = first.builder(target).setId("id").intercept(chain -> "new:" + chain.proceed());
            second.builder(target).setId("id").intercept(chain -> "other");
            old.unhook();
            assertThrows(IllegalStateException.class, () -> old.replaceHook(chain -> "invalid"));
            assertEquals("new:other", target.invoke(null));
            var last = next.replaceHook(chain -> "replaced");
            next.unhook();
            assertEquals("replaced", target.invoke(null));
            last.unhook(); last.unhook();
            assertEquals("other", target.invoke(null));
        } finally { first.clear(); second.clear(); }
    }
    @Test public void replacementDoesNotChangeAnInflightSnapshot() throws Exception {
        var target = HookTargets.class.getMethod("snapshot");
        ModernHooks hooks = new ModernHooks(false);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Object> result = new AtomicReference<>();
        Thread worker = null;
        try {
            var handle = hooks.builder(target).intercept(chain -> {
                entered.countDown(); assertTrue(release.await(5, TimeUnit.SECONDS)); return "old:" + chain.proceed();
            });
            worker = new Thread(() -> { try { result.set(target.invoke(null)); } catch (Throwable e) { result.set(e); } });
            worker.start();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            handle.replaceHook(chain -> "new");
            release.countDown(); worker.join(5000);
            assertEquals("old:origin", result.get());
            assertEquals("new", target.invoke(null));
        } finally { release.countDown(); if (worker != null) worker.join(5000); hooks.clear(); }
    }
    @Test public void invokersSupportOriginPrioritySpecialAndConstructors() throws Exception {
        File apk = copyModule();
        ModernXposedInterface api = new ModernXposedInterface(new ApplicationInfo(), ModuleMetadata.read(apk.getPath()));
        var target = HookTargets.class.getMethod("increment", int.class);
        try {
            api.hook(target).setPriority(100).intercept(chain -> 10 + (int) chain.proceed());
            api.hook(target).setPriority(10).intercept(chain -> 100 + (int) chain.proceed());
            assertEquals(112, api.getInvoker(target).invoke(null, 1));
            assertEquals(102, api.getInvoker(target).setType(new XposedInterface.Invoker.Type.Chain(10)).invoke(null, 1));
            assertEquals(2, api.getInvoker(target).setType(XposedInterface.Invoker.Type.ORIGIN).invoke(null, 1));
            var name = HookTargets.Parent.class.getMethod("name");
            var child = new HookTargets.Child();
            assertEquals("parent", api.getInvoker(name).invokeSpecial(child));
            assertEquals("child", api.getInvoker(name).invoke(child));
            assertEquals(68L, api.getInvoker(HookTargets.Parent.class.getMethod("widen", long.class, char.class)).invokeSpecial(child, 3, 'A'));
            var ctor = api.getInvoker(HookTargets.Parent.class.getConstructor(int.class));
            assertEquals(7, ctor.newInstance(7).value);
            assertEquals(9, ctor.newInstanceSpecial(HookTargets.Child.class, 9).value);
        } finally { api.hooks.clear(); }
    }

    @Test public void classInitializerHooksDoNotInitializeTheClassDuringRegistration() throws Exception {
        File apk = copyModule();
        ModernXposedInterface api = new ModernXposedInterface(new ApplicationInfo(), ModuleMetadata.read(apk.getPath()));
        Class<?> type = Class.forName("com.nexbox.xposed.tests.HookTargets$InitTarget", false, getClass().getClassLoader());
        assertEquals(0, HookTargets.InitTracking.initialized);
        try {
            api.hookClassInitializer(type).intercept(chain -> {
                assertEquals("<clinit>", chain.getExecutable().getName());
                assertNull(chain.getThisObject());
                assertTrue(chain.getArgs().isEmpty());
                assertNull(chain.proceed());
                type.getField("value").setInt(null, 17);
                return null;
            });
            assertEquals(0, HookTargets.InitTracking.initialized);
            Class.forName(type.getName(), true, type.getClassLoader());
            assertEquals(1, HookTargets.InitTracking.initialized);
            assertEquals(17, type.getField("value").getInt(null));
        } finally { api.hooks.clear(); }
    }
}
