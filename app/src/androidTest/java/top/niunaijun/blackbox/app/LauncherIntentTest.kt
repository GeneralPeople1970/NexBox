package top.niunaijun.blackbox.app

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LauncherIntentTest {
    @Test fun explicitComponentDoesNotNeedPackageRestriction() {
        val intent = Intent().setClassName("com.example.module", "com.example.module.Settings")
            .putExtra("probe_token", "preserved")
        assertNull(intent.`package`)
        assertEquals("com.example.module", LauncherActivity.getLaunchPackage(intent))
        assertNull("Resolution must not mutate the caller's intent", intent.`package`)
        assertEquals("preserved", intent.getStringExtra("probe_token"))
    }

    @Test fun explicitComponentTakesPrecedenceOverPackageRestriction() {
        val intent = Intent().setPackage("com.example.restriction")
            .setClassName("com.example.module", "com.example.module.Settings")
        assertEquals("com.example.module", LauncherActivity.getLaunchPackage(intent))
    }

    @Test fun packageRestrictedIntentStillWorks() {
        assertEquals("com.example.module",
            LauncherActivity.getLaunchPackage(Intent(Intent.ACTION_MAIN).setPackage("com.example.module")))
        assertNull(LauncherActivity.getLaunchPackage(Intent()))
        assertNull(LauncherActivity.getLaunchPackage(null))
    }
}
