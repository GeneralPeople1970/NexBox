package com.nexbox.core.core.system.pm;

import org.junit.Test;
import static org.junit.Assert.*;

public class ApplicationLocaleStoreTest {
    @Test public void preservesScriptRegionAndPreferenceOrder() {
        assertEquals("zh-Hant-TW,en-US", ApplicationLocaleStore.canonicalTags("zh-Hant-TW,en-US"));
    }

    @Test public void canonicalDuplicatesDoNotBecomeDifferentPreferences() {
        assertEquals("en-US,fr-CA", ApplicationLocaleStore.canonicalTags("en-us,en-US,fr-ca"));
    }

    @Test public void emptyListClearsTheAppOverride() {
        assertEquals("", ApplicationLocaleStore.canonicalTags(""));
    }

    @Test public void rejectsMalformedAndOversizedInput() {
        for (String tags : new String[]{"en-US,", ",en-US", "en_US", "../", "en-US, fr", "x".repeat(4097)}) {
            try {
                ApplicationLocaleStore.canonicalTags(tags);
                fail("Accepted malformed locale input");
            } catch (IllegalArgumentException expected) { }
        }
    }
}
