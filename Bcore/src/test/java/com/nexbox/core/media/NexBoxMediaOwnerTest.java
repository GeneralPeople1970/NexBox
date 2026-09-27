package com.nexbox.core.media;

import org.junit.Test;

import static org.junit.Assert.*;

public class NexBoxMediaOwnerTest {
    @Test public void oldUnknownRowsAreNotAssignedToTheViewer() {
        assertNull(NexBoxMediaOwner.fromStored(null, null, null));
        assertNull(NexBoxMediaOwner.fromStored("", null, null));
        assertNull(NexBoxMediaOwner.fromStored(null, 0, 17L));
    }

    @Test public void incompleteGuestProvenanceIsNotReinterpretedAsHost() {
        assertNull(NexBoxMediaOwner.fromStored("com.nexbox.probe", 0, null));
        assertNull(NexBoxMediaOwner.fromStored("com.nexbox.probe", null, 17L));
        assertNull(NexBoxMediaOwner.fromStored("com.nexbox.probe", 0, 0L));
    }

    @Test public void creatorGenerationIsSeparateFromTheSharedLibrary() {
        NexBoxMediaOwner first = NexBoxMediaOwner.guest("com.nexbox.probe", 0, 17L);
        NexBoxMediaOwner replacement = NexBoxMediaOwner.guest("com.nexbox.probe", 0, 29L);
        assertEquals(first.getPackageName(), replacement.getPackageName());
        assertEquals(first.getUserId(), replacement.getUserId());
        assertNotEquals(first.getUserGeneration(), replacement.getUserGeneration());
        assertTrue(first.isGuest());
    }

    @Test public void hostImportRecordsTheHostWithoutInventingAVirtualUser() {
        NexBoxMediaOwner owner = NexBoxMediaOwner.host("com.nexbox.app");
        assertEquals("com.nexbox.app", owner.getPackageName());
        assertFalse(owner.isGuest());
        assertEquals(0L, owner.getUserGeneration());
        assertFalse(NexBoxMediaOwner.fromStored("com.nexbox.app", null, null).isGuest());
    }

    @Test(expected = IllegalArgumentException.class)
    public void guestOwnerRequiresARealGeneration() {
        NexBoxMediaOwner.guest("com.nexbox.probe", 0, 0L);
    }
}
