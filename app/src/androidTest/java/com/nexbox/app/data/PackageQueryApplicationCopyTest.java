package com.nexbox.app.data;

import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import black.android.content.pm.BRApplicationInfoL;
import com.nexbox.core.core.system.pm.PackageQueryContext;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Value-only copy checks; no real packages, virtual users, or persistent state are modified. */
@RunWith(AndroidJUnit4.class)
public class PackageQueryApplicationCopyTest {
    @Test public void applicationMetadataAndResourceArraysAreDetached() {
        ApplicationInfo source = new ApplicationInfo();
        source.packageName = "fixture.app";
        source.uid = 12345;
        source.sourceDir = "/fixture/base.apk";
        source.nativeLibraryDir = "/fixture/lib";
        source.splitSourceDirs = new String[]{"/fixture/split.apk"};
        source.splitPublicSourceDirs = new String[]{"/fixture/public.apk"};
        source.splitNames = new String[]{"feature"};
        String[] resourceDirs = new String[]{"/fixture/overlay.apk"};
        BRApplicationInfoL.getWithException(source)._set_resourceDirs(resourceDirs);
        source.sharedLibraryFiles = new String[]{"/fixture/lib.jar"};
        source.metaData = new Bundle();
        source.metaData.putString("key", "old");

        ApplicationInfo copy = PackageQueryContext.copyApplication(source);
        source.splitSourceDirs[0] = "changed";
        source.splitPublicSourceDirs[0] = "changed";
        source.splitNames[0] = "changed";
        resourceDirs[0] = "changed";
        source.sharedLibraryFiles[0] = "changed";
        source.metaData.putString("key", "changed");

        assertEquals("fixture.app", copy.packageName);
        assertEquals(12345, copy.uid);
        assertEquals("/fixture/base.apk", copy.sourceDir);
        assertEquals("/fixture/lib", copy.nativeLibraryDir);
        assertEquals("/fixture/split.apk", copy.splitSourceDirs[0]);
        assertEquals("/fixture/public.apk", copy.splitPublicSourceDirs[0]);
        assertEquals("feature", copy.splitNames[0]);
        assertEquals("/fixture/overlay.apk", BRApplicationInfoL.getWithException(copy).resourceDirs()[0]);
        assertEquals("/fixture/lib.jar", copy.sharedLibraryFiles[0]);
        assertEquals("old", copy.metaData.getString("key"));
    }
}
