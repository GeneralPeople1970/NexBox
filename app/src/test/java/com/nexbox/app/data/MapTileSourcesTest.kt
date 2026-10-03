package com.nexbox.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Pure source/coordinate contracts only: no Context, network, map view or device is needed. */
class MapTileSourcesTest {
    @Test
    fun providerValuesRoundTripAndOldOrUnknownPreferencesUseGermanOsm() {
        MapTileProvider.entries.forEach { provider ->
            assertEquals(provider, MapTileProvider.fromPreference(provider.preferenceValue))
        }
        listOf(null, "", "unknown", "OSM", "carto").forEach { value ->
            assertEquals(MapTileProvider.OPEN_STREET_MAP_DE, MapTileProvider.fromPreference(value))
        }
        assertEquals(MapTileProvider.OPEN_STREET_MAP_DE, MapTileSettings().provider)
    }

    @Test
    fun germanOsmUsesTheRequestedEndpointAndSupportedZoomRange() {
        val source = MapTileSettings().source()
        assertEquals("https://tile.openstreetmap.de/3/2/4.png", source.tileUrl(3, 2, 4))
        assertEquals(18, source.maxZoom)
        assertEquals("© OpenStreetMap contributors", source.attribution)
        assertTrue(isValidXyzTemplate(source.template))
    }

    @Test
    fun officialOsmKeepsXyzCoordinateOrderAndUsesASeparateCache() {
        val settings = MapTileSettings(provider = MapTileProvider.OPEN_STREET_MAP)
        val source = settings.source()

        assertEquals("https://tile.openstreetmap.org/12/2048/1024.png", source.tileUrl(12, 2048, 1024))
        assertEquals("© OpenStreetMap contributors", source.attribution)
        assertEquals(19, source.maxZoom)
        assertNotEquals(source.cacheName, MapTileSettings().source().cacheName)
    }

    @Test
    fun inactiveCustomValuesDoNotInvalidateABuiltInProvider() {
        val settings = MapTileSettings(MapTileProvider.OPEN_STREET_MAP, "http://invalid", "")
        assertTrue(settings.isValid())
        assertEquals(MapTileSettings(MapTileProvider.OPEN_STREET_MAP).source(), settings.source())
    }

    @Test
    fun aCustomSourceRequiresAttributionAndPreservesItsEndpoint() {
        val settings = MapTileSettings(MapTileProvider.CUSTOM, TEMPLATE, "  © Custom tiles  ")
        assertTrue(settings.isValid())
        assertEquals(TEMPLATE, settings.source().template)
        assertEquals("© Custom tiles", settings.source().attribution)
        assertEquals(19, settings.source().maxZoom)
    }

    @Test
    fun invalidCustomSettingsCannotProduceASource() {
        val invalid = listOf(
            MapTileSettings(MapTileProvider.CUSTOM, "", "© Tiles"),
            MapTileSettings(MapTileProvider.CUSTOM, TEMPLATE.replace("https", "http"), "© Tiles"),
            MapTileSettings(MapTileProvider.CUSTOM, TEMPLATE, ""),
            MapTileSettings(MapTileProvider.CUSTOM, TEMPLATE, " \n "),
            MapTileSettings(MapTileProvider.CUSTOM, TEMPLATE, "a".repeat(251))
        )
        invalid.forEach { settings ->
            assertFalse(settings.isValid())
            try {
                settings.source()
                fail("Invalid settings must not create a source")
            } catch (_: IllegalArgumentException) {
                // Explicit validation failure, not a partially configured map source.
            }
        }
        assertTrue(MapTileSettings(MapTileProvider.CUSTOM, TEMPLATE, "a".repeat(250)).isValid())
    }

    @Test
    fun httpsXyzTemplatesAllowPathsQueryParametersAndValidPorts() {
        listOf(
            TEMPLATE,
            "HTTPS://tiles.example/{z}/{x}/{y}.png",
            "https://tiles.example:8443/{z}/{x}/{y}.png",
            "https://tiles.example:65535/{z}/{x}/{y}.png",
            "https://tiles.example/tile?z={z}&x={x}&y={y}&token=abc%2F123"
        ).forEach { template -> assertTrue(template, isValidXyzTemplate(template)) }
    }

    @Test
    fun xyzValidationRejectsMissingUnknownOrTmsTokens() {
        listOf(
            "https://tiles.example/{z}/{x}.png",
            "https://tiles.example/{zoom}/{x}/{y}.png",
            "https://{s}.tiles.example/{z}/{x}/{y}.png",
            "https://tiles.example/{z}/{x}/{-y}.png",
            "https://tiles.example/{z}/{x}/{y}/{token}.png",
            "https://tiles.example/%7Bz%7D/%7Bx%7D/%7By%7D.png"
        ).forEach { template -> assertFalse(template, isValidXyzTemplate(template)) }
    }

    @Test
    fun xyzValidationRejectsCleartextCredentialsFragmentsAndMalformedAuthorities() {
        listOf(
            TEMPLATE.replace("https://", "http://"),
            "file:///tiles/{z}/{x}/{y}.png",
            "//tiles.example/{z}/{x}/{y}.png",
            "https:/tiles.example/{z}/{x}/{y}.png",
            "https://user:password@tiles.example/{z}/{x}/{y}.png",
            "$TEMPLATE#fragment",
            "$TEMPLATE#",
            "https://tiles.example:0/{z}/{x}/{y}.png",
            "https://tiles.example:65536/{z}/{x}/{y}.png",
            "https://tiles.example/{z}/ {x}/{y}.png",
            " $TEMPLATE",
            "$TEMPLATE "
        ).forEach { template -> assertFalse(template, isValidXyzTemplate(template)) }
    }

    @Test
    fun xyzTemplateLengthIsBoundedBeforeUrlExpansion() {
        val prefix = "$TEMPLATE?token="
        val longest = prefix + "a".repeat(2048 - prefix.length)
        assertEquals(2048, longest.length)
        assertTrue(isValidXyzTemplate(longest))
        assertFalse(isValidXyzTemplate(longest + "a"))
    }

    @Test
    fun tileUrlExpandsAllXyzOccurrencesWithoutSwappingOrInvertingY() {
        val source = XyzMapSource("https://tiles.example/{z}/{x}/{y}.png?tile={z}-{x}-{y}", "© Tiles", 19)
        assertEquals("https://tiles.example/3/2/4.png?tile=3-2-4", source.tileUrl(3, 2, 4))
        assertEquals("https://tiles.example/0/0/0.png?tile=0-0-0", source.tileUrl(0, 0, 0))
    }

    @Test
    fun tileUrlEnforcesZoomAndTileIndexBounds() {
        val source = MapTileSettings().source()
        assertTrue(source.tileUrl(18, 262_143, 262_143).endsWith("/18/262143/262143.png"))
        listOf(
            Triple(-1, 0, 0), Triple(19, 0, 0),
            Triple(0, 1, 0), Triple(0, 0, 1),
            Triple(3, -1, 0), Triple(3, 0, -1),
            Triple(3, 8, 0), Triple(3, 0, 8),
            Triple(18, 262_144, 0)
        ).forEach { (zoom, x, y) ->
            try {
                source.tileUrl(zoom, x, y)
                fail("Out-of-range tile ($zoom,$x,$y) must be rejected")
            } catch (_: IllegalArgumentException) {
                // No request with invalid XYZ indices should be produced.
            }
        }
    }

    @Test
    fun cacheNamesAreStableForAnEndpointAndIndependentOfAttributionText() {
        val original = XyzMapSource(TEMPLATE, "© First credit", 19)
        val sameEndpoint = XyzMapSource(TEMPLATE, "© Corrected credit", 19)

        assertEquals("NexBox-XYZ-d1cfab59e0da652a1eca0c56", original.cacheName)
        assertEquals(original.cacheName, sameEndpoint.cacheName)
        assertNotEquals(original.cacheName, XyzMapSource(TEMPLATE.replace("tiles.example", "other.example"), "© Tiles", 19).cacheName)
    }

    @Test
    fun cacheNamesNeverIncludeCustomUrlsOrTokens() {
        val first = XyzMapSource("$TEMPLATE?token=first-private-token", "© Tiles", 19)
        val second = XyzMapSource("$TEMPLATE?token=second-private-token", "© Tiles", 19)

        assertTrue(first.cacheName.matches(Regex("NexBox-XYZ-[0-9a-f]{24}")))
        assertFalse(first.cacheName.contains("tiles.example"))
        assertFalse(first.cacheName.contains("first-private-token"))
        assertNotEquals(first.cacheName, second.cacheName)
    }

    @Test
    fun wgs84PointsAllowBothHemispheresAndCoordinateBoundaries() {
        listOf(39.9042 to 116.4074, -33.8688 to 151.2093, 10.0 to -120.0,
            -90.0 to -180.0, 90.0 to 180.0, 0.0 to 0.0
        ).forEach { (lat, lon) -> assertTrue(isValidWgs84Point(lat, lon)) }
    }

    @Test
    fun wgs84PointsRejectNonFiniteAndOutOfRangeCoordinates() {
        listOf(
            Double.NaN to 0.0, 0.0 to Double.NaN, Double.POSITIVE_INFINITY to 0.0,
            0.0 to Double.NEGATIVE_INFINITY, 90.000001 to 0.0, -90.000001 to 0.0,
            0.0 to 180.000001, 0.0 to -180.000001
        ).forEach { (lat, lon) -> assertFalse(isValidWgs84Point(lat, lon)) }
    }

    private companion object {
        const val TEMPLATE = "https://tiles.example/{z}/{x}/{y}.png"
    }
}
