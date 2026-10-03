package com.nexbox.core.core.system.pm;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/** Pure archive/selection regression cases; Android's actual cluster parser is used at install. */
public class ApkBundleTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void configSplitsAreReadAsManifestsNotStandalonePackages() throws Exception {
        Map<String, ApkBundle.Manifest> manifests = manifests(
                "base", manifest(null), "abi", nativeSplit("config.arm64_v8a", "arm64-v8a"),
                "density", manifest("config.xxhdpi"));
        File cache = temporary.newFolder();
        File archive = archive("provider-document.bin", "unexpected-name.apk", "base",
                "splits/random-1.apk", "abi", "splits/random-2.apk", "density");
        List<String> stages = new ArrayList<>();
        try (ApkBundle.Prepared result = prepare(archive, cache, manifests, stages)) {
            assertEquals("example.app", result.packageName);
            assertEquals(2, result.splitCount);
            assertEquals(3, result.apkCount);
            assertEquals("base", Files.readString(result.baseApk.toPath()));
            assertEquals(3, result.packageDirectory.listFiles().length);
            assertTrue(stages.contains("bundleEntryValidated"));
            assertTrue(stages.contains("bundleSelected"));
        }
        assertEquals(0, cache.listFiles().length);
    }

    @Test public void bundletoolTocSelectsSplitSetWithoutMixingLegacyStandaloneApks() throws Exception {
        File archive = archive("bundle.apks", "toc.pb", "metadata",
                "splits/base-master.apk", "base", "splits/base-arm64_v8a.apk", "abi",
                "standalones/standalone-arm64_v8a.apk", "must-not-parse");
        Map<String, ApkBundle.Manifest> manifests = manifests(
                "base", manifest(null), "abi", nativeSplit("config.arm64_v8a", "arm64-v8a"));
        try (ApkBundle.Prepared result = prepare(archive, temporary.newFolder(), manifests, new ArrayList<>())) {
            assertTrue(result.hasToc);
            assertEquals(1, result.splitCount);
            assertEquals(3, result.apkCount);
        }
    }

    @Test public void featureAndResourceSplitsAreRetainedPerModule() throws Exception {
        Map<String, ApkBundle.Manifest> manifests = manifests(
                "base", manifest(null), "baseAbi", nativeSplit("config.arm64_v8a", "arm64-v8a"),
                "otherAbi", nativeSplit("config.armeabi_v7a", "armeabi-v7a"),
                "en", manifest("config.en"), "zh", manifest("config.zh"),
                "hdpi", manifest("config.hdpi"), "xhdpi", manifest("config.xhdpi"),
                "feature", new ApkBundle.Manifest("example.app", "chat", 7L, true, null, null, false, Collections.emptySet()),
                "featureEn", new ApkBundle.Manifest("example.app", "chat.config.en", 7L, false, "chat", null, false, Collections.emptySet()),
                "featureAbi", new ApkBundle.Manifest("example.app", "chat.config.arm64_v8a", 7L, false, "chat", null, false, Set.of("arm64-v8a")));
        List<String> entries = new ArrayList<>();
        for (String marker : manifests.keySet()) { entries.add(marker + ".apk"); entries.add(marker); }
        try (ApkBundle.Prepared result = prepare(archive("features.apkm", entries.toArray(new String[0])),
                temporary.newFolder(), manifests, new ArrayList<>())) {
            // All 8 compatible splits survive; not just one ABI/density/language globally.
            assertEquals(8, result.splitCount);
        }
    }

    @Test public void universalApkAndApkOnlyXapkAreSupported() throws Exception {
        Map<String, ApkBundle.Manifest> manifests = manifests("base", manifest(null));
        for (String extension : Arrays.asList("apks", "apkm", "xapk")) {
            File archive = archive("universal." + extension, "manifest.json", "metadata", "any/path/universal.apk", "base");
            try (ApkBundle.Prepared result = prepare(archive, temporary.newFolder(), manifests, new ArrayList<>())) {
                assertEquals(0, result.splitCount);
                assertEquals("example.app", result.packageName);
            }
        }
    }

    @Test public void duplicateBaseVariantsAreRejectedInsteadOfGuessingLargest() throws Exception {
        File archive = archive("variants.apks", "toc.pb", "metadata",
                "splits/base-master.apk", "base", "splits/base-master_2.apk", "base");
        assertRejected(archive, manifests("base", manifest(null)), "variants");
    }

    @Test public void duplicateLogicalSplitsAreRejectedEvenWithDifferentZipNames() throws Exception {
        File archive = archive("variants.apkm", "base.apk", "base", "one.apk", "split", "two.apk", "split");
        assertRejected(archive, manifests("base", manifest(null), "split", manifest("config.en")), "variants");
    }

    @Test public void mixedPackagesAndVersionsAreRejectedBeforeInstallation() throws Exception {
        File archive = archive("mixed.apks", "base.apk", "base", "config.apk", "other");
        assertRejected(archive, manifests("base", manifest(null), "other",
                new ApkBundle.Manifest("other.app", "config.en", 7L, false, null, null, false, Collections.emptySet())), "packages");
        assertRejected(archive, manifests("base", manifest(null), "other",
                new ApkBundle.Manifest("example.app", "config.en", 8L, false, null, null, false, Collections.emptySet())), "versions");
    }

    @Test public void missingBaseOrRequiredFeatureReturnsAnExplicitError() throws Exception {
        assertRejected(archive("no-base.apks", "config.apk", "config"),
                manifests("config", manifest("config.en")), "base");
        assertRejected(archive("missing-feature.apks", "base.apk", "base", "config.apk", "config"),
                manifests("base", manifest(null), "config", new ApkBundle.Manifest("example.app", "chat.config.en",
                        7L, false, "chat", null, false, Collections.emptySet())), "missing");
    }

    @Test public void wrongArchitectureIsNotReportedAsASuccessfulClone() throws Exception {
        assertRejected(archive("wrong-abi.apks", "base.apk", "base", "config.apk", "config"),
                manifests("base", manifest(null), "config", nativeSplit("config.armeabi_v7a", "armeabi-v7a")), "abi");
    }

    @Test public void systemAndExpansionBundlesHaveActionableUnsupportedErrors() throws Exception {
        assertRejected(archive("system.apks", "toc.pb", "metadata", "system/system.apk", "base"),
                manifests("base", manifest(null)), "variants");
        assertRejected(archive("expansion.xapk", "base.apk", "base", "Android/obb/example.app/main.obb", "data"),
                manifests("base", manifest(null)), "expansion");
        assertRejected(archive("asset-packs.apks", "base.apk", "base", "asset-slices/pack-master.apk", "pack"),
                manifests("base", manifest(null)), "expansion");
    }

    @Test public void archivePathsNeverBecomeExtractionDestinations() throws Exception {
        File cache = temporary.newFolder();
        try (ApkBundle.Prepared result = prepare(archive("paths.apks", "../../escaped.apk", "base"), cache,
                manifests("base", manifest(null)), new ArrayList<>())) {
            assertTrue(result.baseApk.getCanonicalPath().startsWith(cache.getCanonicalPath() + File.separator));
            assertFalse(new File(cache.getParentFile(), "escaped.apk").exists());
        }
        assertEquals(0, cache.listFiles().length);
    }

    @Test public void unreadableEntryReportsItsStageAndCleansTheOwnedDirectory() throws Exception {
        File archive = archive("broken.apks", "base.apk", "broken");
        File cache = temporary.newFolder();
        try {
            ApkBundle.prepare(archive, cache, new String[]{"arm64-v8a"}, apk -> {
                throw new IOException("malformed binary manifest");
            }, (stage, details) -> { });
            fail("Expected a manifest error");
        } catch (ApkBundle.ImportException error) {
            assertEquals("bundleEntryManifest", error.stage);
            assertTrue(error.getMessage().contains("entry 1"));
            assertTrue(error.getMessage().contains("base.apk"));
        }
        assertEquals(0, cache.listFiles().length);
    }

    @Test public void cancellationStopsInsideOneLargeEntryAndCleansItsDirectory() throws Exception {
        File archive = archive("cancelled.apks", "base.apk", "x".repeat(192 * 1024));
        File cache = temporary.newFolder();
        int[] checks = {0};
        try {
            ApkBundle.prepare(archive, cache, new String[]{"arm64-v8a"}, apk -> {
                throw new AssertionError("A cancelled entry must not reach manifest parsing");
            }, new ApkBundle.Progress() {
                @Override public void step(String stage, String details) { }
                @Override public void checkCancelled() throws IOException {
                    if (++checks[0] == 3) throw new IOException("cancelled");
                }
            });
            fail("Expected cancellation while extracting the first APK");
        } catch (ApkBundle.ImportException error) {
            assertEquals("cancelled", error.getCause().getMessage());
            assertEquals(3, checks[0]);
        }
        assertEquals(0, cache.listFiles().length);
    }

    @Test public void emptyEntryAndEncryptedArchiveAreRejectedAndCleaned() throws Exception {
        assertRejected(archive("empty.apks", "base.apk", ""), manifests(), "entry");
        File encrypted = temporary.newFile("encrypted.apkm");
        Files.writeString(encrypted.toPath(), "not a ZIP archive");
        assertRejected(encrypted, manifests(), "archive");
    }

    private void assertRejected(File source, Map<String, ApkBundle.Manifest> manifests, String reason) throws Exception {
        File cache = temporary.newFolder();
        try (ApkBundle.Prepared ignored = prepare(source, cache, manifests, new ArrayList<>())) {
            fail("Expected error: " + reason);
        } catch (ApkBundle.ImportException error) {
            assertEquals(reason, error.reason);
        }
        assertEquals(0, cache.listFiles().length);
    }

    private static ApkBundle.Prepared prepare(File source, File cache, Map<String, ApkBundle.Manifest> manifests,
                                               List<String> stages) throws IOException {
        return ApkBundle.prepare(source, cache, new String[]{"arm64-v8a"},
                apk -> manifests.get(Files.readString(apk.toPath())), (stage, details) -> stages.add(stage));
    }

    private File archive(String name, String... entriesAndValues) throws IOException {
        File file = temporary.newFile(name);
        try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(file))) {
            for (int index = 0; index < entriesAndValues.length; index += 2) {
                output.putNextEntry(new ZipEntry(entriesAndValues[index]));
                output.write(entriesAndValues[index + 1].getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return file;
    }

    private static ApkBundle.Manifest manifest(String split) {
        return new ApkBundle.Manifest("example.app", split, 7L, false, null, null, false, Collections.emptySet());
    }

    private static ApkBundle.Manifest nativeSplit(String name, String abi) {
        return new ApkBundle.Manifest("example.app", name, 7L, false, null, null, false, Set.of(abi));
    }

    private static Map<String, ApkBundle.Manifest> manifests(Object... entries) {
        Map<String, ApkBundle.Manifest> result = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            result.put((String) entries[index], (ApkBundle.Manifest) entries[index + 1]);
        }
        return result;
    }
}
