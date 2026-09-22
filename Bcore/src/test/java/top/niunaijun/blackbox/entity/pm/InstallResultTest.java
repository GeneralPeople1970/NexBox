package top.niunaijun.blackbox.entity.pm;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class InstallResultTest {
    @Test
    public void allocatingAResultDoesNotConfirmInstallation() {
        InstallResult result = new InstallResult();
        assertFalse(result.success);
        assertEquals(-1, result.userId);
        assertEquals(0, result.userCreateTime);
    }

    @Test
    public void parsingAPackageNameDoesNotConfirmInstallation() {
        InstallResult result = new InstallResult();
        result.packageName = "com.example.app";

        assertFalse(result.success);
    }

    @Test
    public void failureAfterParsingKeepsThePackageButNeverReportsSuccess() {
        InstallResult result = new InstallResult();
        result.packageName = "com.example.app";
        result.installError("Could not persist the installed package");

        assertFalse(result.success);
        assertEquals("com.example.app", result.packageName);
        assertEquals("Could not persist the installed package", result.msg);
    }

    @Test
    public void explicitCommittedCompletionMarksSuccessAndClearsAnEarlierError() {
        InstallResult result = new InstallResult().installError("Previous attempt failed");

        assertSame(result, result.installSuccess("com.example.app"));
        assertTrue(result.success);
        assertEquals("com.example.app", result.packageName);
        assertNull(result.msg);
    }

    @Test
    public void missingPackageCannotBeMarkedComplete() {
        for (String packageName : new String[]{null, "", "   "}) {
            InstallResult result = new InstallResult().installSuccess(packageName);
            assertFalse(result.success);
        }
    }

    @Test
    public void failureAlwaysRevokesAnEarlierSuccess() {
        InstallResult result = new InstallResult().installSuccess("com.example.app");

        result.installError("com.example.app", "Verification failed");

        assertFalse(result.success);
        assertEquals("Verification failed", result.msg);
    }

    @Test
    public void strictCompletionBindsBothTheIdAndItsGeneration() {
        InstallResult result = new InstallResult().installSuccess("com.example.app", 0, 1234L);
        assertTrue(result.success);
        assertEquals(0, result.userId);
        assertEquals(1234L, result.userCreateTime);
    }

    @Test
    public void eitherFailureOverloadRevokesAStrictReceipt() {
        InstallResult first = new InstallResult().installSuccess("com.example.app", 2, 1234L);
        first.installError("Disk failed");
        assertFalse(first.success);
        assertEquals(-1, first.userId);
        assertEquals(0, first.userCreateTime);

        InstallResult second = new InstallResult().installSuccess("com.example.app", 2, 1234L);
        second.installError("com.example.app", "Verification failed");
        assertFalse(second.success);
        assertEquals(-1, second.userId);
        assertEquals(0, second.userCreateTime);
    }

    @Test
    public void legacyCompletionNeverReusesAnEarlierStrictIdentity() {
        InstallResult result = new InstallResult().installSuccess("com.example.app", 2, 1234L);
        result.installSuccess("com.example.other");
        assertTrue(result.success);
        assertEquals(-1, result.userId);
        assertEquals(0, result.userCreateTime);
    }

    @Test
    public void invalidIdentityCannotBeIssuedAsAStrictReceipt() {
        for (long generation : new long[]{0, -1}) {
            InstallResult result = new InstallResult().installSuccess("com.example.app", 0, generation);
            assertFalse(result.success);
            assertEquals(-1, result.userId);
            assertEquals(0, result.userCreateTime);
        }
        assertFalse(new InstallResult().installSuccess("com.example.app", -1, 1234L).success);
        assertFalse(new InstallResult().installSuccess("", 0, 1234L).success);
    }
}
