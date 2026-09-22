package top.niunaijun.blackbox.core.env;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class UserDataFilesTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void removesNestedUserDataButPreservesASiblingUser() throws Exception {
        File deleted = temporary.newFolder("user-0");
        File nested = new File(deleted, "app/files");
        UserDataFiles.createDirectory(nested);
        Files.write(new File(nested, "old-state").toPath(), new byte[]{1, 2, 3});
        File sibling = temporary.newFile("user-1-marker");
        UserDataFiles.deleteTree(deleted);
        assertFalse(deleted.exists());
        assertTrue(sibling.exists());
    }

    @Test public void missingDataCanBeCleanedIdempotently() throws Exception {
        File missing = new File(temporary.getRoot(), "never-created");
        UserDataFiles.deleteTree(missing);
        UserDataFiles.deleteTree(missing);
        assertFalse(missing.exists());
    }

    @Test public void removesAFileWhereADirectoryWasExpected() throws Exception {
        File obstruction = temporary.newFile("blocked-user");
        UserDataFiles.deleteTree(obstruction);
        UserDataFiles.createDirectory(obstruction);
        assertTrue(obstruction.isDirectory());
    }

    @Test public void directoryCreationFailureIsNotReportedAsSuccess() throws Exception {
        File obstruction = temporary.newFile("not-a-directory");
        try {
            UserDataFiles.createDirectory(new File(obstruction, "child"));
            fail("Creating through a regular file must fail");
        } catch (IOException expected) {
            assertTrue(obstruction.isFile());
        }
    }
}
