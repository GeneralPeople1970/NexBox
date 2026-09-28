package com.nexbox.core.core.system.pm;

import java.io.File;
import java.io.IOException;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Archive/source checks that do not require querying the host package manager. */
public final class ApkSourcePolicy {
    private ApkSourcePolicy() { }

    public static String sourceError(boolean fromSystem, boolean fromStorage, boolean fromUri) {
        if (fromSystem == fromStorage) return "Select exactly one installed-package or APK-file source";
        if (fromSystem && fromUri) return "A document URI cannot be an installed-package source";
        return null;
    }

    public static boolean isApksBundle(File source) throws IOException {
        try (ZipFile archive = new ZipFile(source)) {
            // Google Play services (and other real APKs) embed Dynamite APK assets. Their
            // root manifest identifies the installable APK; embedded modules are NOT splits.
            ZipEntry manifest = archive.getEntry("AndroidManifest.xml");
            if (manifest != null && !manifest.isDirectory()) return false;
            String fileName = source.getName().toLowerCase(Locale.ROOT);
            if (fileName.endsWith(".apks") || fileName.endsWith(".xapk") || fileName.endsWith(".apkm")) return true;
            if (archive.getEntry("toc.pb") != null) return true;
            // Document providers can strip the bundle extension. Without a root manifest,
            // one or more nested APKs can form a bundle (including a universal APK bundle).
            Enumeration<? extends ZipEntry> entries = archive.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) return true;
            }
            return false;
        }
    }

    public static boolean isArchiveFileName(String source) {
        String name = source.toLowerCase(Locale.ROOT);
        return name.endsWith(".apk") || name.endsWith(".apks")
                || name.endsWith(".xapk") || name.endsWith(".apkm");
    }
}
