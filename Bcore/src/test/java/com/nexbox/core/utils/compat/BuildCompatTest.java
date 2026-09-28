package com.nexbox.core.utils.compat;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Checks release boundaries without changing Android's static Build fields. */
public class BuildCompatTest {
    @Test public void android12And12LKeepThePrecreatedActivityRecordPath() {
        assertFalse(BuildCompat.isTiramisu(31, "REL"));
        assertFalse(BuildCompat.isTiramisu(32, "REL"));
    }

    @Test public void android13AndLaterUseTheLaunchItemAndReceiverFlags() {
        for (int api = 33; api <= 37; api++) {
            assertTrue("API " + api, BuildCompat.isTiramisu(api, "REL"));
        }
    }

    @Test public void namedAndroid13PreviewIsRecognizedOnItsBaseSdk() {
        assertTrue(BuildCompat.isTiramisu(32, "Tiramisu"));
    }

    @Test public void olderPreviewsAreNotConfusedWithAndroid13() {
        assertFalse(BuildCompat.isTiramisu(30, "S"));
        assertFalse(BuildCompat.isTiramisu(31, "Sv2"));
        assertFalse(BuildCompat.isTiramisu(32, "Sv2"));
    }

    @Test public void unknownOrMismatchedPreviewIdentityDoesNotOptIn() {
        assertFalse(BuildCompat.isTiramisu(32, null));
        assertFalse(BuildCompat.isTiramisu(32, ""));
        assertFalse(BuildCompat.isTiramisu(32, "Unknown"));
        assertFalse(BuildCompat.isTiramisu(31, "Tiramisu"));
    }
}
