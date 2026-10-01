package com.nexbox.core.fake.service;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class MediaPickerMimePolicyTest {
    @Test public void pickImagesDefaultsToBothVisualTypesOnly() {
        assertArrayEquals(new String[]{"image/*", "video/*"}, MediaPickerMimePolicy.resolvePickImages(null));
        assertArrayEquals(new String[]{"image/*", "video/*"}, MediaPickerMimePolicy.resolvePickImages("*/*"));
        // GET_CONTENT still cannot silently discard the document portion of */*.
        assertNull(MediaPickerMimePolicy.resolve("*/*", null));
    }

    @Test public void pickImagesPreservesSpecificVisualTypesAndRejectsOtherTypes() {
        assertArrayEquals(new String[]{"image/*"}, MediaPickerMimePolicy.resolvePickImages("image/*"));
        assertArrayEquals(new String[]{"video/*"}, MediaPickerMimePolicy.resolvePickImages("video/*"));
        assertArrayEquals(new String[]{"image/gif"}, MediaPickerMimePolicy.resolvePickImages("image/gif"));
        assertArrayEquals(new String[]{"video/mp4"}, MediaPickerMimePolicy.resolvePickImages("video/mp4"));
        for (String type : new String[]{"application/pdf", "audio/*", "", "image/", "image/**"}) {
            assertNull(type, MediaPickerMimePolicy.resolvePickImages(type));
        }
    }

    @Test public void pickImagesWithoutMaximumAlwaysRemainsSingleSelection() {
        assertEquals(1, MediaPickerMimePolicy.resolvePickImagesMax(false, 0, 100));
        assertEquals(1, MediaPickerMimePolicy.resolvePickImagesMax(false, 10, 100));
        assertEquals(1, MediaPickerMimePolicy.resolvePickImagesMax(false, 0, 1));
    }

    @Test public void pickImagesMaximumUsesInclusiveRuntimeLimit() {
        assertEquals(2, MediaPickerMimePolicy.resolvePickImagesMax(true, 2, 20));
        assertEquals(20, MediaPickerMimePolicy.resolvePickImagesMax(true, 20, 20));
        assertEquals(0, MediaPickerMimePolicy.resolvePickImagesMax(true, 21, 20));
        assertEquals(0, MediaPickerMimePolicy.resolvePickImagesMax(true, Integer.MAX_VALUE, 20));
    }

    @Test public void pickImagesInvalidOrUnavailableMultipleSelectionIsCanceled() {
        for (int maximum : new int[]{Integer.MIN_VALUE, -1, 0, 1}) {
            assertEquals(0, MediaPickerMimePolicy.resolvePickImagesMax(true, maximum, 100));
        }
        assertEquals(0, MediaPickerMimePolicy.resolvePickImagesMax(true, 2, 1));
        assertEquals(0, MediaPickerMimePolicy.resolvePickImagesMax(true, 2, 0));
    }

    @Test public void imageAndVideoRequestsPreserveTheirTypes() {
        assertArrayEquals(new String[]{"image/*"}, MediaPickerMimePolicy.resolve("image/*", null));
        assertArrayEquals(new String[]{"video/mp4"}, MediaPickerMimePolicy.resolve("video/mp4", new String[0]));
        assertArrayEquals(new String[]{"image/svg+xml"}, MediaPickerMimePolicy.resolve("image/svg+xml", null));
    }

    @Test public void extraTypesNarrowTheBaseInsteadOfReplacingIt() {
        assertArrayEquals(new String[]{"image/png"}, MediaPickerMimePolicy.resolve("image/*",
                new String[]{"video/mp4", "image/png"}));
        assertArrayEquals(new String[]{"image/png"}, MediaPickerMimePolicy.resolve("image/png",
                new String[]{"image/*"}));
        assertNull(MediaPickerMimePolicy.resolve("image/png", new String[]{"image/jpeg"}));
    }

    @Test public void wildcardExtrasCannotBroadenTheBase() {
        assertArrayEquals(new String[]{"image/*"}, MediaPickerMimePolicy.resolve("image/*",
                new String[]{"*/*"}));
        assertArrayEquals(new String[]{"video/mp4"}, MediaPickerMimePolicy.resolve("video/mp4",
                new String[]{"*/*", "video/*"}));
    }

    @Test public void mixedMediaIsSupportedButMixedDocumentsAreNotSilentlyDropped() {
        assertArrayEquals(new String[]{"image/*", "video/*"}, MediaPickerMimePolicy.resolve("*/*",
                new String[]{"image/*", "video/*"}));
        assertNull(MediaPickerMimePolicy.resolve("*/*", new String[]{"image/*", "application/pdf"}));
        assertNull(MediaPickerMimePolicy.resolve("*/*", new String[]{"image/*", "*/*"}));
        assertNull(MediaPickerMimePolicy.resolve("application/pdf", new String[]{"image/*"}));
        assertNull(MediaPickerMimePolicy.resolve("*/*", null));
    }

    @Test public void malformedAndUnknownBaseTypesAreRejected() {
        String[] malformed = {null, "", "image", "image/", "/png", "image/png/extra",
                "image/**", "image/p*ng", "*/png", "im*ge/png", "image/png; charset=utf-8",
                " image/png", "image/png ", "image/\npng"};
        for (String value : malformed) {
            assertNull(value, MediaPickerMimePolicy.resolve(value, new String[]{"image/png"}));
            assertNull(value, MediaPickerMimePolicy.resolve("image/*", new String[]{"image/png", value}));
        }
    }
}
