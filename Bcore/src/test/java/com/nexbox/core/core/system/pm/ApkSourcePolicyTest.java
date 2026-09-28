package com.nexbox.core.core.system.pm;

import java.io.File;
import java.io.FileOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ApkSourcePolicyTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void googleServicesApkWithEmbeddedDynamiteModulesIsNotABundle() throws Exception {
        File source = archive("base.apk", "AndroidManifest.xml", "classes.dex",
                "assets/ChimeraModules/CronetDynamite.apk", "assets/ChimeraModules/MapsDynamite.apk");
        assertFalse(ApkSourcePolicy.isApksBundle(source));
    }

    @Test public void rootManifestWinsEvenWhenProviderRenamesApkToApks() throws Exception {
        assertFalse(ApkSourcePolicy.isApksBundle(archive("renamed.apks", "AndroidManifest.xml", "assets/module.apk")));
    }

    @Test public void splitBundleWithoutRootManifestIsRecognized() throws Exception {
        assertTrue(ApkSourcePolicy.isApksBundle(archive("download.bin", "splits/base-master.apk", "splits/base-arm64_v8a.apk")));
        assertTrue(ApkSourcePolicy.isApksBundle(archive("universal.bin", "universal.apk")));
    }

    @Test public void xapkApkmAndTocOnlyArchivesAreNotTreatedAsInstalledPackageNames() throws Exception {
        assertTrue(ApkSourcePolicy.isApksBundle(archive("download.xapk", "manifest.json", "base.apk")));
        assertTrue(ApkSourcePolicy.isApksBundle(archive("download.apkm", "info.json", "base.apk")));
        assertTrue(ApkSourcePolicy.isApksBundle(archive("metadata.bin", "toc.pb")));
        assertTrue(ApkSourcePolicy.isArchiveFileName("IMPORT.XAPK"));
        assertTrue(ApkSourcePolicy.isArchiveFileName("IMPORT.APKM"));
        assertTrue(ApkSourcePolicy.isArchiveFileName("IMPORT.APKS"));
        assertTrue(ApkSourcePolicy.isArchiveFileName("IMPORT.APK"));
        assertFalse(ApkSourcePolicy.isArchiveFileName("com.example.application"));
    }

    @Test public void installedSourceAndExternalSourceCannotBeCombined() {
        assertNull(ApkSourcePolicy.sourceError(true, false, false));
        assertNull(ApkSourcePolicy.sourceError(false, true, false));
        assertNull(ApkSourcePolicy.sourceError(false, true, true));
        assertNotNull(ApkSourcePolicy.sourceError(true, true, false));
        assertNotNull(ApkSourcePolicy.sourceError(false, false, false));
        assertNotNull(ApkSourcePolicy.sourceError(true, false, true));
    }

    private File archive(String name, String... entries) throws Exception {
        File file = temporary.newFile(name);
        try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(file))) {
            for (String entry : entries) {
                output.putNextEntry(new ZipEntry(entry));
                output.write(1);
                output.closeEntry();
            }
        }
        return file;
    }
}
