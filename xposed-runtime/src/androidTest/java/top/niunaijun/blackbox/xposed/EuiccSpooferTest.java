package top.niunaijun.blackbox.xposed;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.telephony.TelephonyManager;
import android.telephony.euicc.EuiccManager;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Runs only in the dedicated runtime test process, never in the NexBox host. */
@RunWith(AndroidJUnit4.class)
public class EuiccSpooferTest {
    @Test public void serviceFallbackIsNarrowAndKeepsExistingResults() {
        List<ResolveInfo> empty = Collections.emptyList();
        assertSame(empty, EuiccSpoofer.servicesFor(null, empty));
        assertSame(empty, EuiccSpoofer.servicesFor(new Intent("test.unrelated"), empty));
        Intent euicc = new Intent(EuiccSpoofer.SERVICE_ACTION);
        List<ResolveInfo> real = Collections.singletonList(new ResolveInfo());
        assertSame(real, EuiccSpoofer.servicesFor(euicc, real));
        assertSame(empty, EuiccSpoofer.servicesFor(new Intent(euicc).setPackage("other.lpa"), empty));
        assertSame(empty, EuiccSpoofer.servicesFor(new Intent(euicc).setClassName("other.lpa", "Service"), empty));
        List<?> result = EuiccSpoofer.servicesFor(euicc, empty);
        assertEquals(1, result.size());
        ResolveInfo info = (ResolveInfo) result.get(0);
        assertEquals("android.permission.BIND_EUICC_SERVICE", info.serviceInfo.permission);
        assertTrue(info.serviceInfo.enabled);
        assertNotNull(info.serviceInfo.applicationInfo);
    }

    @Test public void capabilitiesWorkWithoutAnInstalledModuleAndPreserveOtherFeatures() {
        Context context = InstrumentationRegistry.getInstrumentation().getContext();
        PackageManager pm = context.getPackageManager();
        String unrelated = "com.nexbox.test.nonexistent.feature";
        assertFalse(pm.hasSystemFeature(unrelated));
        assertTrue(NativeBridge.getError(), EuiccSpoofer.install());
        assertTrue(EuiccSpoofer.install()); // Repeated binding is idempotent.
        assertTrue(pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_EUICC));
        assertTrue(pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_EUICC, 0));
        assertFalse(pm.hasSystemFeature(unrelated));
        assertFalse(pm.hasSystemFeature(unrelated, 0));
        assertTrue(context.getSystemService(EuiccManager.class).isEnabled());
        assertEquals(0, context.getSystemService(TelephonyManager.class).getCardIdForDefaultEuicc());
        assertFalse(pm.queryIntentServices(new Intent(EuiccSpoofer.SERVICE_ACTION), 0).isEmpty());
        assertTrue(pm.queryIntentServices(new Intent(unrelated), 0).isEmpty());
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            assertFalse(pm.queryIntentServices(new Intent(EuiccSpoofer.SERVICE_ACTION),
                    PackageManager.ResolveInfoFlags.of(0)).isEmpty());
        }
    }
}
