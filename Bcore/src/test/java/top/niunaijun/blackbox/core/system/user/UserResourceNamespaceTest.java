package top.niunaijun.blackbox.core.system.user;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class UserResourceNamespaceTest {
    private static final String[] MARKERS = {
            UserResourceNamespace.CHANNEL_MARKER,
            UserResourceNamespace.GROUP_MARKER
    };
    private static final int[] USER_IDS = {0, 1, 10, Integer.MAX_VALUE};
    private static final long[][] VALID_OWNERS = {
            {0, 1}, {1, 1}, {1, 987654321}, {10, 2},
            {Integer.MAX_VALUE, Long.MAX_VALUE}
    };
    private static final long[][] INVALID_OWNERS = {
            {-1, 1}, {Integer.MIN_VALUE, 1}, {0, 0}, {1, 0},
            {1, -1}, {1, Long.MIN_VALUE}
    };
    private static final String[] MALFORMED_SUFFIXES = {
            "", "-1", "-0", "+1", "01", "00", " 1", "1 ", "1\n", "1\r\n",
            "1\t", "1x", "0x1", "1e1", "1_0", "\u0661", "\uff11",
            "2147483648", "4294967297", "9223372036854775807",
            "999999999999999999999999999999",
            ".", ".1", "1.", "1.0", "0.0", "1.-1", "1.-0", "1.+1",
            "1.01", "1.00", "1.0001", "01.1", "00.1", "-1.1", "-0.1", "+1.1",
            "1.1.1", "1..1", "1.1x", "1.0x1", "1.1e1", "1.1_0", "1.1/",
            " 1.1", "1 .1", "1. 1", "1.1 ", "1.1\t", "1.1\n", "1.1\r\n",
            "\u0661.1", "\uff11.1", "1.\u0661", "1.\uff11",
            "2147483648.1", "4294967297.1", "999999999999999999999999999999.1",
            "1.9223372036854775808", "1.18446744073709551617",
            "1.999999999999999999999999999999"
    };

    @Test public void markerConstantsKeepChannelAndGroupNamespacesDistinct() {
        assertEquals("@black-", UserResourceNamespace.CHANNEL_MARKER);
        assertEquals("@black-group-", UserResourceNamespace.GROUP_MARKER);
    }

    @Test public void scopedIdUsesExactOwnerAndGenerationIncludingNumericBounds() {
        for (String marker : MARKERS) {
            for (long[] owner : VALID_OWNERS) {
                int userId = (int) owner[0];
                long generation = owner[1];
                assertEquals("news" + marker + userId + "." + generation,
                        UserResourceNamespace.scopedId("news", marker, userId, generation));
            }
        }
    }

    @Test public void nullOriginalReturnsNullBeforeValidatingAnyOtherArgument() {
        for (String marker : new String[]{MARKERS[0], MARKERS[1], null, ""}) {
            assertNull(UserResourceNamespace.scopedId(null, marker, 1, 2));
            for (long[] owner : INVALID_OWNERS) {
                assertNull(UserResourceNamespace.scopedId(null, marker,
                        (int) owner[0], owner[1]));
            }
        }
    }

    @Test public void scopedIdRejectsInvalidOwners() {
        for (String marker : MARKERS) {
            for (long[] owner : INVALID_OWNERS) {
                assertIllegalArgument(() -> UserResourceNamespace.scopedId(
                        "news", marker, (int) owner[0], owner[1]));
            }
        }
    }

    @Test public void scopedIdRejectsMissingMarkers() {
        for (String marker : new String[]{null, ""}) {
            assertIllegalArgument(() -> UserResourceNamespace.scopedId("news", marker, 1, 2));
        }
    }

    @Test public void rawIdsContainingEitherMarkerRoundTripWithoutLosingContent() {
        String[] originals = {
                "", "news", "news.with.dots", "@black-1", "news@black-10.40",
                "news@black-group-1.5", "news@black-1@black-2", "news@black-invalid",
                "news@black-1.4@black-group-10.5", "news@black-group-1.4@black-10.5"
        };
        for (String marker : MARKERS) {
            for (String original : originals) {
                String scoped = UserResourceNamespace.scopedId(original, marker, 1, 99);
                assertEquals(original, UserResourceNamespace.originalId(scoped, marker));
                assertTrue(scoped, UserResourceNamespace.belongsToUser(scoped, marker, 1));
                assertFalse(scoped, UserResourceNamespace.belongsToUser(scoped, marker, 10));
            }
        }
    }

    @Test public void originalIdRemovesOnlyTheFinalValidLegacyOrGenerationNamespace() {
        String[] suffixes = {
                "0", "1", "10", "2147483647", "0.1", "1.1", "10.23",
                "1.9223372036854775807", "2147483647.9223372036854775807"
        };
        for (String marker : MARKERS) {
            String original = "news" + marker + "10.12";
            for (String suffix : suffixes) {
                assertEquals("news", UserResourceNamespace.originalId("news" + marker + suffix, marker));
                assertEquals(original,
                        UserResourceNamespace.originalId(original + marker + suffix, marker));
            }
        }
    }

    @Test public void originalIdPreservesNullUnscopedAndMissingMarkerValues() {
        for (String marker : new String[]{MARKERS[0], MARKERS[1], null, ""}) {
            assertNull(UserResourceNamespace.originalId(null, marker));
            assertEquals("", UserResourceNamespace.originalId("", marker));
            assertEquals("news", UserResourceNamespace.originalId("news", marker));
        }
        for (String marker : new String[]{null, ""}) {
            assertEquals("news@black-1.2",
                    UserResourceNamespace.originalId("news@black-1.2", marker));
        }
    }

    @Test public void legacyIdsBelongOnlyToTheirExactUserNotAPrefixMatch() {
        for (String marker : MARKERS) {
            for (int userId : USER_IDS) {
                String id = "news" + marker + userId;
                for (int targetUserId : USER_IDS) {
                    assertEquals(id + " target=" + targetUserId, userId == targetUserId,
                            UserResourceNamespace.belongsToUser(id, marker, targetUserId));
                }
            }
        }
    }

    @Test public void oldAndNewGenerationsBelongToTheSameExactUser() {
        long[] generations = {1, 2, 987654321, Long.MAX_VALUE};
        for (String marker : MARKERS) {
            for (int userId : USER_IDS) {
                for (long generation : generations) {
                    String id = "news" + marker + userId + "." + generation;
                    for (int targetUserId : USER_IDS) {
                        assertEquals(id + " target=" + targetUserId, userId == targetUserId,
                                UserResourceNamespace.belongsToUser(id, marker, targetUserId));
                    }
                }
            }
        }
    }

    @Test public void channelsAndGroupsCannotBeMistakenForEachOther() {
        for (int index = 0; index < MARKERS.length; index++) {
            String ownMarker = MARKERS[index];
            String otherMarker = MARKERS[1 - index];
            for (String suffix : new String[]{"1", "1.2"}) {
                String id = "news" + ownMarker + suffix;
                assertTrue(UserResourceNamespace.belongsToUser(id, ownMarker, 1));
                assertFalse(UserResourceNamespace.belongsToUser(id, otherMarker, 1));
                assertEquals(id, UserResourceNamespace.originalId(id, otherMarker));
            }
        }
    }

    @Test public void embeddedNamespaceNeverOverridesTheActualFinalNamespace() {
        for (int index = 0; index < MARKERS.length; index++) {
            String embeddedMarker = MARKERS[index];
            String finalMarker = MARKERS[1 - index];
            String original = "news" + embeddedMarker + "1.2";
            String id = original + finalMarker + "10.3";
            assertFalse(UserResourceNamespace.belongsToUser(id, embeddedMarker, 1));
            assertEquals(id, UserResourceNamespace.originalId(id, embeddedMarker));
            assertTrue(UserResourceNamespace.belongsToUser(id, finalMarker, 10));
            assertFalse(UserResourceNamespace.belongsToUser(id, finalMarker, 1));
            assertEquals(original, UserResourceNamespace.originalId(id, finalMarker));
        }
    }

    @Test public void malformedSuffixesAreNeitherStrippedNorAcceptedAsOwners() {
        for (String marker : MARKERS) {
            for (String suffix : MALFORMED_SUFFIXES) {
                String id = "news" + marker + suffix;
                assertEquals(id, UserResourceNamespace.originalId(id, marker));
                for (int userId : USER_IDS) {
                    assertFalse(id + " target=" + userId,
                            UserResourceNamespace.belongsToUser(id, marker, userId));
                }
            }
        }
    }

    @Test public void malformedFinalNamespaceNeverFallsBackToAnEarlierValidOne() {
        for (String marker : MARKERS) {
            for (String suffix : MALFORMED_SUFFIXES) {
                String id = "news" + marker + "1.2" + marker + suffix;
                assertEquals(id, UserResourceNamespace.originalId(id, marker));
                assertFalse(id, UserResourceNamespace.belongsToUser(id, marker, 1));
            }
        }
    }

    @Test public void belongsToUserRejectsMissingInputsAndNegativeTargets() {
        for (String marker : MARKERS) {
            for (String id : new String[]{null, "", "news", "news@other-1.2"}) {
                assertFalse(UserResourceNamespace.belongsToUser(id, marker, 1));
            }
            for (int userId : new int[]{-1, Integer.MIN_VALUE}) {
                assertFalse(UserResourceNamespace.belongsToUser("news" + marker + "1.2", marker, userId));
                assertFalse(UserResourceNamespace.belongsToUser("news" + marker + "1", marker, userId));
            }
        }
        for (String marker : new String[]{null, ""}) {
            assertFalse(UserResourceNamespace.belongsToUser("news@black-1.2", marker, 1));
        }
    }

    @Test public void notificationTagsUseExactPrefixOwnerAndGeneration() {
        for (long[] owner : VALID_OWNERS) {
            assertEquals("nexbox-user:" + owner[0] + "." + owner[1],
                    UserResourceNamespace.notificationTag((int) owner[0], owner[1]));
        }
    }

    @Test public void notificationTagsRecognizeEveryGenerationOfOnlyTheSameUser() {
        for (int userId : USER_IDS) {
            for (long generation : new long[]{1, 2, 987654321, Long.MAX_VALUE}) {
                String tag = "nexbox-user:" + userId + "." + generation;
                for (int targetUserId : USER_IDS) {
                    assertEquals(tag + " target=" + targetUserId, userId == targetUserId,
                            UserResourceNamespace.notificationTagBelongsToUser(tag, targetUserId));
                }
            }
        }
    }

    @Test public void notificationTagsNeverAcceptLegacyIdsWithoutAGeneration() {
        for (int userId : USER_IDS) {
            String tag = "nexbox-user:" + userId;
            for (int targetUserId : USER_IDS) {
                assertFalse(tag, UserResourceNamespace.notificationTagBelongsToUser(tag, targetUserId));
            }
        }
    }

    @Test public void notificationTagsRejectEveryMalformedNamespaceSuffix() {
        for (String suffix : MALFORMED_SUFFIXES) {
            String tag = "nexbox-user:" + suffix;
            for (int userId : USER_IDS) {
                assertFalse(tag + " target=" + userId,
                        UserResourceNamespace.notificationTagBelongsToUser(tag, userId));
            }
        }
    }

    @Test public void notificationTagsRejectWrongOrEmbeddedPrefixesAndInvalidTargets() {
        String[] tags = {
                null, "", "1.2", "nexbox-user1.2", "nexbox-user::1.2", "Nexbox-user:1.2",
                "NEXBOX-USER:1.2", " nexbox-user:1.2", "prefixnexbox-user:1.2",
                "nexbox-user:1.2suffix", "nexbox-user:10.2:nexbox-user:1.2", "news@black-1.2"
        };
        for (String tag : tags) {
            assertFalse(String.valueOf(tag), UserResourceNamespace.notificationTagBelongsToUser(tag, 1));
        }
        for (int userId : new int[]{-1, Integer.MIN_VALUE}) {
            assertFalse(UserResourceNamespace.notificationTagBelongsToUser("nexbox-user:1.2", userId));
        }
    }

    @Test public void notificationTagsRejectInvalidOwners() {
        for (long[] owner : INVALID_OWNERS) {
            assertIllegalArgument(() -> UserResourceNamespace.notificationTag((int) owner[0], owner[1]));
        }
    }

    @Test public void validOwnerRequiresAnExactNonnegativeUserAndPositiveGeneration() {
        long[][] cases = {
                {0, 1, 0, 1}, {1, 1, 1, 1}, {10, 2, 10, 1},
                {1, Long.MAX_VALUE, 1, 1}, {Integer.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE, 1},
                {1, 2, 10, 0}, {10, 2, 1, 0}, {0, 1, 1, 0}, {1, 1, 0, 0},
                {-1, 1, -1, 0}, {Integer.MIN_VALUE, 1, Integer.MIN_VALUE, 0},
                {-1, 1, 1, 0}, {1, 1, -1, 0}, {1, 1, Integer.MIN_VALUE, 0},
                {0, 0, 0, 0}, {1, 0, 1, 0}, {1, -1, 1, 0}, {1, Long.MIN_VALUE, 1, 0}
        };
        for (long[] row : cases) {
            assertEquals("owner=" + row[0] + "." + row[1] + " target=" + row[2], row[3] == 1,
                    UserResourceNamespace.validOwner((int) row[0], row[1], (int) row[2]));
        }
    }

    private static void assertIllegalArgument(Runnable action) {
        try {
            action.run();
            fail("Expected IllegalArgumentException for an invalid namespace owner or marker");
        } catch (IllegalArgumentException expected) {
            // Invalid input must fail explicitly instead of producing a usable resource ID.
        }
    }
}
