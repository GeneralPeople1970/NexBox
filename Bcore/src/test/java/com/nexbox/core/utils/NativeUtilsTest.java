package com.nexbox.core.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class NativeUtilsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void apkBackedLibrariesDoNotSearchOldExtractedCopies() throws Exception {
        File root = temporary.newFolder("lib");
        File oldLibrary = new File(root, "libexample.so");
        assertTrue(oldLibrary.createNewFile());

        File directory = NativeUtils.nativeLibraryDirectory(root, "arm64-v8a", false);
        assertEquals(new File(root, "arm64"), directory);
        assertNotEquals(root, directory);
        assertFalse(new File(directory, oldLibrary.getName()).exists());
        assertTrue(oldLibrary.exists());
    }

    @Test public void extractedLibrariesKeepTheExistingDirectory() throws Exception {
        File root = temporary.newFolder("lib");
        assertEquals(root, NativeUtils.nativeLibraryDirectory(root, "arm64-v8a", true));
        assertEquals(root, NativeUtils.nativeLibraryDirectory(root, "armeabi-v7a", true));
    }

    @Test public void packagesWithoutNativeCodeDoNotGetAnInstructionSetDirectory() throws Exception {
        File root = temporary.newFolder("lib");
        assertEquals(root, NativeUtils.nativeLibraryDirectory(root, null, false));
    }

    @Test public void apkBackedDirectoriesUseTheAbiInstructionSet() throws Exception {
        File root = temporary.newFolder("lib");
        assertEquals(new File(root, "arm"), NativeUtils.nativeLibraryDirectory(root, "armeabi-v7a", false));
        assertEquals(new File(root, "arm"), NativeUtils.nativeLibraryDirectory(root, "armeabi", false));
        assertEquals(new File(root, "x86"), NativeUtils.nativeLibraryDirectory(root, "x86", false));
        assertEquals(new File(root, "x86_64"), NativeUtils.nativeLibraryDirectory(root, "x86_64", false));
        assertEquals(new File(root, "riscv64"), NativeUtils.nativeLibraryDirectory(root, "riscv64", false));
    }

    @Test public void updateLibrariesStayInsideTheirCodeGeneration() throws Exception {
        File root = new File(temporary.newFolder("versions"), "generation/lib");
        assertEquals(new File(root, "arm64"), NativeUtils.nativeLibraryDirectory(root, "arm64-v8a", false));
        assertEquals(root, NativeUtils.nativeLibraryDirectory(root, "arm64-v8a", true));
    }

    @Test public void selectedSupportedAbiIsNotReplacedWithDevicePreference() {
        assertEquals("armeabi", NativeUtils.selectRuntimeAbi("armeabi", new String[]{"armeabi-v7a", "armeabi"}));
    }

    @Test public void oldDeviceAbiIsCorrectedForTheContainerProcess() {
        assertEquals("armeabi-v7a", NativeUtils.selectRuntimeAbi("arm64-v8a", new String[]{"armeabi-v7a", "armeabi"}));
        assertEquals("arm64-v8a", NativeUtils.selectRuntimeAbi("armeabi-v7a", new String[]{"arm64-v8a"}));
    }

    @Test public void uninitializedMetadataUsesTheProcessAbi() {
        assertEquals("arm64-v8a", NativeUtils.selectRuntimeAbi(null, new String[]{"arm64-v8a"}));
    }

    @Test(expected = IllegalStateException.class)
    public void missingRuntimeAbiIsNotReportedAsUsable() {
        NativeUtils.selectRuntimeAbi(null, new String[0]);
    }
}
