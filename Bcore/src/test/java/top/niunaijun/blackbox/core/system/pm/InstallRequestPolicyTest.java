package top.niunaijun.blackbox.core.system.pm;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class InstallRequestPolicyTest {
    @Test public void newUserRequiresActualAbsenceNotAMatchingNumber() {
        assertNull(InstallRequestPolicy.targetError(0, 0, null));
        assertNotNull(InstallRequestPolicy.targetError(0, 0, 123L));
        assertNotNull(InstallRequestPolicy.targetError(0, 0, 0L));
    }

    @Test public void existingUserRequiresExactPositiveGeneration() {
        assertNull(InstallRequestPolicy.targetError(3, 123, 123L));
        assertNotNull(InstallRequestPolicy.targetError(3, 123, 124L));
        assertNotNull(InstallRequestPolicy.targetError(3, 123, null));
        assertNotNull(InstallRequestPolicy.targetError(3, 123, 0L));
    }

    @Test public void invalidIdsAndGenerationsAreNeverWildcards() {
        assertNotNull(InstallRequestPolicy.targetError(-1, 0, null));
        assertNotNull(InstallRequestPolicy.targetError(0, -1, null));
        assertNotNull(InstallRequestPolicy.targetError(0, -1, -1L));
    }

    @Test public void parsedPackageMustMatchWhatTheUserConfirmed() {
        assertNull(InstallRequestPolicy.packageError("com.example.one", "com.example.one", false));
        assertNotNull(InstallRequestPolicy.packageError("com.example.one", "com.example.two", false));
        assertNotNull(InstallRequestPolicy.packageError(null, "com.example.one", false));
        assertNotNull(InstallRequestPolicy.packageError(" ", "com.example.one", false));
    }

    @Test public void duplicateAtCommitTimeIsNotAnImplicitUpdate() {
        assertNotNull(InstallRequestPolicy.packageError("com.example.one", "com.example.one", true));
    }

    @Test public void hiddenOrUnrenderableInstalledPackagePreventsEmptyUserDeletion() {
        BPackageSettings settings = new BPackageSettings();
        settings.pkg = null; // ApplicationInfo generation would fail for this record.
        settings.setInstalled(true, 7);
        settings.setHidden(true, 7);
        assertTrue(InstallRequestPolicy.hasInstalledPackages(Collections.singletonList(settings), 7));
    }

    @Test public void otherUsersAndUninstalledStateDoNotMakeAUserNonempty() {
        BPackageSettings first = new BPackageSettings();
        first.setInstalled(true, 8);
        BPackageSettings second = new BPackageSettings();
        second.setInstalled(false, 7);
        assertFalse(InstallRequestPolicy.hasInstalledPackages(Arrays.asList(first, second), 7));
        assertFalse(InstallRequestPolicy.hasInstalledPackages(Collections.emptyList(), 7));
    }
}
