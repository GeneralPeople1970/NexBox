package com.nexbox.core.core.system.accounts;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AccountWritePolicyTest {
    @Test public void unchangedValuesDoNotRequestPersistence() {
        assertFalse(AccountWritePolicy.changesValue(true, "value", "value"));
        assertFalse(AccountWritePolicy.changesValue(false, null, null));
        assertTrue(AccountWritePolicy.changesValue(true, "before", "after"));
        assertTrue(AccountWritePolicy.changesValue(false, null, "value"));
    }

    @Test public void removingAStoredNullIsStillAChange() {
        assertTrue(AccountWritePolicy.changesValue(true, null, null));
        assertTrue(AccountWritePolicy.changesValue(true, "value", null));
    }
}
