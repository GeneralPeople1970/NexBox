package com.nexbox.core.core.system.user;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

public class UserIdAllocatorTest {
    @Test public void orphanFilesReserveAnIdWithoutInventingARegisteredUser() {
        Set<Integer> stored = new HashSet<>(Collections.singleton(0));
        assertEquals(1, UserIdAllocator.nextAvailable(Collections.emptyList(), stored::contains));
        assertEquals(Collections.singleton(0), stored);
    }

    @Test public void registeredUsersAndUnindexedPackageStateAreBothExcluded() {
        assertEquals(3, UserIdAllocator.nextAvailable(Arrays.asList(0, 2, 4), id -> id == 1));
    }

    @Test public void existingUsersDoNotRequireAStorageWalk() {
        List<Integer> inspected = new ArrayList<>();
        assertEquals(3, UserIdAllocator.nextAvailable(Arrays.asList(0, 2), id -> {
            inspected.add(id);
            return id == 1;
        }));
        assertEquals(Arrays.asList(1, 3), inspected);
    }

    @Test public void unavailableStorageIsNotTreatedAsAnEmptyId() {
        IllegalStateException failure = new IllegalStateException("Storage cannot be inspected");
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> UserIdAllocator.nextAvailable(Collections.emptyList(), id -> { throw failure; })));
    }

    @Test public void selectionIsReadOnlyAndObservesLaterReservations() {
        Set<Integer> stored = new HashSet<>();
        assertEquals(0, UserIdAllocator.nextAvailable(Collections.emptyList(), stored::contains));
        assertEquals(0, UserIdAllocator.nextAvailable(Collections.emptyList(), stored::contains));
        stored.add(0);
        assertEquals(1, UserIdAllocator.nextAvailable(Collections.emptyList(), stored::contains));
    }

    @Test public void internalNegativeUsersDoNotConsumeUserZero() {
        assertEquals(0, UserIdAllocator.nextAvailable(Collections.singleton(-1), id -> false));
    }
}
