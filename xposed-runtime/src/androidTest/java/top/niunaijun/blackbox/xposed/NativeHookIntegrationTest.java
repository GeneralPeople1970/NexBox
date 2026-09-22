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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class NativeHookIntegrationTest {
    @BeforeClass public static void nativeReady() {
        boolean ready = NativeBridge.initializeGuest();
        assertTrue(NativeBridge.getError(), ready);
    }
    /** Metadata-only input for the API adapter; no module code, APK or virtual user is loaded. */
    private static ModuleMetadata modernMetadata() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getContext();
        Path archive = Files.createTempFile(context.getCacheDir().toPath(), "hook-metadata-", ".zip");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                zip.putNextEntry(new ZipEntry(ModuleMetadata.MODERN_ENTRY));
                zip.write("com.nexbox.tests.MetadataOnlyEntry\n".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("META-INF/xposed/module.prop"));
                zip.write("minApiVersion=101\ntargetApiVersion=102\nexceptionMode=protective\n"
                        .getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return ModuleMetadata.read(archive.toString());
        } finally {
            Files.deleteIfExists(archive);
        }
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
        ModernXposedInterface api = new ModernXposedInterface(new ApplicationInfo(), modernMetadata());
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
        ModernXposedInterface api = new ModernXposedInterface(new ApplicationInfo(), modernMetadata());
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
