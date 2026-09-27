package com.nexbox.core.media;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class SharedMediaFilesTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void migratingCopiesBytesWithoutRemovingTheOriginal() throws Exception {
        File legacy = temporary.newFile("legacy.jpg");
        byte[] bytes = {1, 2, 3, 4, 5};
        Files.write(legacy.toPath(), bytes);
        File root = temporary.newFolder("shared-media");
        File target = new File(root, "DCIM/NexBox/photo.jpg");
        try (InputStream input = new FileInputStream(legacy)) { copy(input, root, target); }
        assertArrayEquals(bytes, Files.readAllBytes(target.toPath()));
        assertArrayEquals(bytes, Files.readAllBytes(legacy.toPath()));
        assertTrue(SharedMediaFiles.sameContent(legacy, target));
    }

    @Test public void collidingNamesNeverOverwriteExistingMedia() throws Exception {
        File root = temporary.newFolder("shared-media");
        File target = new File(root, "existing.jpg");
        Files.write(target.toPath(), new byte[]{7});
        try {
            copy(new ByteArrayInputStream(new byte[]{9}), root, target);
            fail("An existing image must not be overwritten");
        } catch (IOException expected) { assertArrayEquals(new byte[]{7}, Files.readAllBytes(target.toPath())); }
    }

    @Test public void interruptedCopyNeverPublishesAPartialImage() throws Exception {
        File root = temporary.newFolder("shared-media");
        File target = new File(root, "photo.jpg");
        InputStream failing = new InputStream() {
            @Override public int read() throws IOException { throw new IOException("Disconnected provider"); }
        };
        try {
            copy(failing, root, target);
            fail("Provider read error must propagate");
        } catch (IOException expected) {
            assertFalse(target.exists());
            assertArrayEquals(new String[0], root.list());
        }
    }

    @Test public void traversalAndSiblingPrefixesCannotReachTheRealGallery() throws Exception {
        File root = temporary.newFolder("shared-media");
        for (File rejected : new File[]{new File(root, "../real-gallery/photo.jpg"),
                new File(root.getParentFile(), "shared-media-other/photo.jpg"), root}) {
            try { SharedMediaFiles.requireInside(root, rejected); fail("Accepted " + rejected); }
            catch (IOException expected) { /* strict directory boundary */ }
        }
    }

    @Test public void equalityChecksBytesNotJustLengthOrTimestamp() throws Exception {
        File original = temporary.newFile("original");
        File changed = temporary.newFile("changed");
        Files.write(original.toPath(), new byte[]{1, 2, 3});
        Files.write(changed.toPath(), new byte[]{1, 9, 3});
        assertFalse(SharedMediaFiles.sameContent(original, changed));
    }

    @Test public void destinationIsAbsentUntilTheCompleteByteCopyIsPublished() throws Exception {
        File root = temporary.newFolder("shared-media");
        File target = new File(root, "photo.jpg");
        byte[] bytes = {2, 4, 6, 8};
        SharedMediaFiles.copyAtomically(new ByteArrayInputStream(bytes), root, target, (pending, destination) -> {
            assertFalse(destination.exists());
            assertEquals(destination.getParentFile(), pending.getParentFile());
            assertArrayEquals(bytes, Files.readAllBytes(pending.toPath()));
            Files.move(pending.toPath(), destination.toPath());
        });
        assertArrayEquals(bytes, Files.readAllBytes(target.toPath()));
        assertArrayEquals(new String[]{"photo.jpg"}, root.list());
    }

    @Test public void publicationFailurePreservesConcurrentMediaAndRemovesOnlyPendingCopy() throws Exception {
        File root = temporary.newFolder("shared-media");
        File target = new File(root, "photo.jpg");
        try {
            SharedMediaFiles.copyAtomically(new ByteArrayInputStream(new byte[]{9}), root, target, (pending, destination) -> {
                Files.write(destination.toPath(), new byte[]{3});
                throw new IOException("Destination already exists");
            });
            fail("A publication failure must propagate");
        } catch (IOException expected) {
            assertArrayEquals(new byte[]{3}, Files.readAllBytes(target.toPath()));
            assertArrayEquals(new String[]{"photo.jpg"}, root.list());
        }
    }

    @Test public void unsupportedAtomicPublicationDoesNotLeaveAnImportedFile() throws Exception {
        File root = temporary.newFolder("shared-media");
        File target = new File(root, "photo.jpg");
        try {
            SharedMediaFiles.copyAtomically(new ByteArrayInputStream(new byte[]{9}), root, target, (pending, destination) -> {
                throw new IOException("Atomic publication is unsupported");
            });
            fail("Unsupported storage must not silently accept an import");
        } catch (IOException expected) {
            assertFalse(target.exists());
            assertArrayEquals(new String[0], root.list());
        }
    }

    @Test public void accessDeniedIsNotReplacedWithAFallbackOrSilentSuccess() throws Exception {
        File root = temporary.newFolder("shared-media");
        File target = new File(root, "photo.jpg");
        AccessDeniedException denied = new AccessDeniedException(target.getPath());
        try {
            SharedMediaFiles.copyAtomically(new ByteArrayInputStream(new byte[]{9}), root, target,
                    (pending, destination) -> { throw denied; });
            fail("Storage permission failures must propagate unchanged");
        } catch (AccessDeniedException expected) {
            assertSame(denied, expected);
            assertFalse(target.exists());
            assertArrayEquals(new String[0], root.list());
        }
    }

    private static void copy(InputStream input, File root, File target) throws IOException {
        // JVM tests exercise copy/cleanup; the Android instrumentation test covers the native publisher.
        SharedMediaFiles.copyAtomically(input, root, target,
                (pending, destination) -> Files.move(pending.toPath(), destination.toPath()));
    }
}
