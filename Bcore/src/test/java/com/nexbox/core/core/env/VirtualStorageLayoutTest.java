package com.nexbox.core.core.env;

import org.junit.Rule;
import org.junit.Test;
import org.junit.Before;
import org.junit.Assume;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.channels.FileChannel;

import static org.junit.Assert.*;

/** Pure filesystem regressions; intentionally not run as part of the implementation. */
public class VirtualStorageLayoutTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Before public void requireDirectorySyncAndSymlinkSupport() throws Exception {
        try {
            try (FileChannel directory = FileChannel.open(temporary.getRoot().toPath(), StandardOpenOption.READ)) {
                directory.force(true);
            }
            File link = new File(temporary.getRoot(), "alias-probe");
            Files.createSymbolicLink(link.toPath(), temporary.getRoot().toPath());
            Files.delete(link.toPath());
        } catch (IOException | UnsupportedOperationException unavailable) {
            Assume.assumeNoException("Filesystem needs directory fsync and private symlink support", unavailable);
        }
    }

    @Test public void movesWholeTreesAndKeepsUserBytesAndHistoricalPaths() throws Exception {
        File parent = temporary.newFolder("app-data");
        File externalParent = temporary.newFolder("external-files");
        File previous = legacyInternal(parent, "previous-private");
        File previousExternal = new File(externalParent, "previous-public");
        Files.createDirectories(new File(previousExternal, "storage/emulated/2/DCIM").toPath());
        File userData = new File(previous, "data/user/2/example.app/files/session");
        Files.createDirectories(userData.getParentFile().toPath());
        byte[] bytes = {4, 8, 15, 16, 23, 42};
        Files.write(userData.toPath(), bytes);

        VirtualStorageLayout layout = VirtualStorageLayout.open(parent, externalParent);
        assertEquals("nexbox", layout.internalRoot().getName());
        assertEquals("nexbox", layout.externalRoot().getName());
        assertTrue(Files.isSymbolicLink(previous.toPath()));
        assertEquals(layout.internalRoot(), previous.getCanonicalFile());
        assertFalse(previousExternal.exists());
        assertArrayEquals(bytes, Files.readAllBytes(new File(layout.relocate(userData.getAbsolutePath())).toPath()));
        assertEquals(previous.getAbsolutePath() + "-other/file",
                layout.relocate(previous.getAbsolutePath() + "-other/file"));

        VirtualStorageLayout reopened = VirtualStorageLayout.open(parent, externalParent);
        assertEquals(layout.historicalRoots(), reopened.historicalRoots());
        assertArrayEquals(bytes, Files.readAllBytes(new File(reopened.relocate(userData.getAbsolutePath())).toPath()));
    }

    @Test public void refusesToMergeAnExistingDestinationAndLegacyTree() throws Exception {
        File parent = temporary.newFolder("app-data");
        File previous = legacyInternal(parent, "previous-private");
        File current = legacyInternal(parent, "nexbox");
        expectFailure(parent);
        assertTrue(new File(previous, "system/user.conf").isFile());
        assertTrue(new File(current, "system/user.conf").isFile());
    }

    @Test public void refusesAmbiguousHistoricalRootsWithoutMovingEither() throws Exception {
        File parent = temporary.newFolder("app-data");
        File first = legacyInternal(parent, "first-layout");
        File second = legacyInternal(parent, "second-layout");
        expectFailure(parent);
        assertTrue(first.isDirectory());
        assertTrue(second.isDirectory());
        assertFalse(new File(parent, "nexbox").exists());
    }

    @Test public void aJournaledMoveResumesWithoutChangingGuestFiles() throws Exception {
        File parent = temporary.newFolder("app-data");
        File previous = legacyInternal(parent, "previous-private");
        Files.write(new File(parent, ".nexbox-storage-layout").toPath(),
                "version=1\ninternal.source=previous-private\n".getBytes(StandardCharsets.UTF_8));
        VirtualStorageLayout layout = VirtualStorageLayout.open(parent, null);
        assertTrue(Files.isSymbolicLink(previous.toPath()));
        assertTrue(new File(layout.internalRoot(), "system/user.conf").isFile());
        assertEquals(new File(parent, "nexbox/system/user.conf").getAbsolutePath(),
                layout.relocate(new File(previous, "system/user.conf").getAbsolutePath()));
    }

    @Test public void anInvalidJournalCannotSelectAParentOrSiblingDirectory() throws Exception {
        File parent = temporary.newFolder("app-data");
        File previous = legacyInternal(parent, "previous-private");
        Files.write(new File(parent, ".nexbox-storage-layout").toPath(),
                "version=1\ninternal.source=../outside\n".getBytes(StandardCharsets.UTF_8));
        expectFailure(parent);
        assertTrue(previous.isDirectory());
        assertFalse(new File(parent, "nexbox").exists());
    }

    private File legacyInternal(File parent, String name) throws IOException {
        File root = new File(parent, name);
        Files.createDirectories(new File(root, "system").toPath());
        Files.createDirectories(new File(root, "data/user").toPath());
        Files.write(new File(root, "system/user.conf").toPath(), new byte[]{1, 2, 3, 4});
        return root;
    }

    private void expectFailure(File parent) throws Exception {
        try {
            VirtualStorageLayout.open(parent, null);
            fail("Ambiguous or unsafe layout must be retained for recovery");
        } catch (IOException expected) {
            // No destructive fallback is allowed.
        }
    }
}
