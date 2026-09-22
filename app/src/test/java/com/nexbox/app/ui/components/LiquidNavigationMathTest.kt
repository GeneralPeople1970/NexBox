package com.nexbox.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LiquidNavigationMathTest {
    @Test
    fun tabCentresMapToIntegerPositions() {
        assertPosition(0f, x = 60f)
        assertPosition(1f, x = 160f)
        assertPosition(2f, x = 260f)
    }

    @Test
    fun positionsBetweenCentresRemainContinuous() {
        assertPosition(0.25f, x = 85f)
        assertPosition(0.5f, x = 110f)
        assertPosition(1.5f, x = 210f)
    }

    @Test
    fun dragsOutsideEitherEndClampToTheNearestTab() {
        listOf(-100f, 0f, 10f, 60f).forEach { assertPosition(0f, x = it) }
        listOf(260f, 310f, 320f, 500f).forEach { assertPosition(2f, x = it) }
    }

    @Test
    fun rtlMirrorsCentresAndContinuousPositions() {
        assertPosition(2f, x = 60f, isRtl = true)
        assertPosition(1f, x = 160f, isRtl = true)
        assertPosition(0f, x = 260f, isRtl = true)
        assertPosition(1.5f, x = 110f, isRtl = true)
        assertPosition(0.5f, x = 210f, isRtl = true)
    }

    @Test
    fun rtlClampsOutsideDragsToTheCorrectLogicalEnd() {
        assertPosition(2f, x = -100f, isRtl = true)
        assertPosition(0f, x = 500f, isRtl = true)
    }

    @Test
    fun invalidGeometryFallsBackToTheFirstLogicalTabInEitherDirection() {
        val invalidGeometry = listOf(
            0f to 0f,
            -10f to 0f,
            20f to 10f,
            20f to 11f,
            Float.NaN to 0f,
            Float.POSITIVE_INFINITY to 0f,
            Float.NEGATIVE_INFINITY to 0f,
            320f to -1f,
            320f to Float.NaN,
            320f to Float.POSITIVE_INFINITY
        )
        listOf(false, true).forEach { isRtl ->
            invalidGeometry.forEach { (width, inset) ->
                assertEquals(0f, liquidTabPosition(160f, width, inset, 3, isRtl), EPSILON)
            }
        }
    }

    @Test
    fun nonFiniteCoordinatesCannotProduceNaNPositions() {
        listOf(false, true).forEach { isRtl -> assertPosition(0f, Float.NaN, isRtl) }
        assertPosition(0f, Float.NEGATIVE_INFINITY)
        assertPosition(2f, Float.POSITIVE_INFINITY)
        assertPosition(2f, Float.NEGATIVE_INFINITY, isRtl = true)
        assertPosition(0f, Float.POSITIVE_INFINITY, isRtl = true)
    }

    @Test
    fun tinyWidthsDoNotUnderflowTheTabWidth() {
        assertEquals(1f, liquidTabPosition(Float.MIN_VALUE, Float.MIN_VALUE, 0f, 2, false), EPSILON)
        assertEquals(0f, liquidTabPosition(Float.MIN_VALUE, Float.MIN_VALUE, 0f, 2, true), EPSILON)
    }

    @Test
    fun offsetsFollowContinuousLogicalPositions() {
        assertEquals(0f, liquidTabOffset(0f, 100f, 3, false), EPSILON)
        assertEquals(50f, liquidTabOffset(0.5f, 100f, 3, false), EPSILON)
        assertEquals(200f, liquidTabOffset(2f, 100f, 3, false), EPSILON)
    }

    @Test
    fun rtlOffsetsAreMeasuredFromTheInnerLeftEdge() {
        assertEquals(200f, liquidTabOffset(0f, 100f, 3, true), EPSILON)
        assertEquals(150f, liquidTabOffset(0.5f, 100f, 3, true), EPSILON)
        assertEquals(0f, liquidTabOffset(2f, 100f, 3, true), EPSILON)
    }

    @Test
    fun outOfRangePositionsCannotMoveTheIndicatorOutsideItsTrack() {
        assertEquals(0f, liquidTabOffset(-100f, 100f, 3, false), EPSILON)
        assertEquals(200f, liquidTabOffset(100f, 100f, 3, false), EPSILON)
        assertEquals(200f, liquidTabOffset(-100f, 100f, 3, true), EPSILON)
        assertEquals(0f, liquidTabOffset(100f, 100f, 3, true), EPSILON)
    }

    @Test
    fun invalidTabWidthsReturnAStableZeroOffset() {
        listOf(false, true).forEach { isRtl ->
            listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { width ->
                assertEquals(0f, liquidTabOffset(1f, width, 3, isRtl), EPSILON)
            }
        }
        assertEquals(0f, liquidTabOffset(2f, Float.MAX_VALUE, 3, false), EPSILON)
    }

    @Test
    fun nonFinitePositionsHaveBoundedOffsets() {
        assertEquals(0f, liquidTabOffset(Float.NaN, 100f, 3, false), EPSILON)
        assertEquals(200f, liquidTabOffset(Float.NaN, 100f, 3, true), EPSILON)
        assertEquals(200f, liquidTabOffset(Float.POSITIVE_INFINITY, 100f, 3, false), EPSILON)
        assertEquals(0f, liquidTabOffset(Float.POSITIVE_INFINITY, 100f, 3, true), EPSILON)
        assertEquals(0f, liquidTabOffset(Float.NEGATIVE_INFINITY, 100f, 3, false), EPSILON)
        assertEquals(200f, liquidTabOffset(Float.NEGATIVE_INFINITY, 100f, 3, true), EPSILON)
    }

    @Test
    fun offsetCentresRoundTripToPositionsInEitherDirection() {
        listOf(false, true).forEach { isRtl ->
            listOf(0f, 0.25f, 0.5f, 1f, 1.75f, 2f).forEach { position ->
                val x = 10f + liquidTabOffset(position, 100f, 3, isRtl) + 50f
                assertPosition(position, x, isRtl)
            }
        }
    }

    @Test
    fun indexSelectsTheNearestTabAndBreaksTiesUpward() {
        assertEquals(0, liquidTabIndex(0f, 3))
        assertEquals(0, liquidTabIndex(0.49f, 3))
        assertEquals(1, liquidTabIndex(0.5f, 3))
        assertEquals(1, liquidTabIndex(1.49f, 3))
        assertEquals(2, liquidTabIndex(1.5f, 3))
        assertEquals(2, liquidTabIndex(2f, 3))
    }

    @Test
    fun indexClampsOutOfRangeAndNonFinitePositions() {
        listOf(-100f, Float.NEGATIVE_INFINITY, Float.NaN).forEach { assertEquals(0, liquidTabIndex(it, 3)) }
        listOf(100f, Float.POSITIVE_INFINITY).forEach { assertEquals(2, liquidTabIndex(it, 3)) }
        assertEquals(Int.MAX_VALUE - 1, liquidTabIndex(Float.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun singleTabAlwaysHasZeroPositionOffsetAndIndex() {
        listOf(false, true).forEach { isRtl ->
            listOf(-100f, 0f, 160f, 500f, Float.NaN, Float.POSITIVE_INFINITY).forEach { position ->
                assertEquals(0f, liquidTabPosition(position, 320f, 10f, 1, isRtl), EPSILON)
                assertEquals(0f, liquidTabOffset(position, 100f, 1, isRtl), EPSILON)
                assertEquals(0, liquidTabIndex(position, 1))
            }
        }
    }

    @Test
    fun allOperationsRequireAtLeastOneTab() {
        listOf(0, -1).forEach { count ->
            assertThrows(IllegalArgumentException::class.java) { liquidTabPosition(160f, 320f, 10f, count, false) }
            assertThrows(IllegalArgumentException::class.java) { liquidTabOffset(0f, 100f, count, false) }
            assertThrows(IllegalArgumentException::class.java) { liquidTabIndex(0f, count) }
        }
    }

    private fun assertPosition(expected: Float, x: Float, isRtl: Boolean = false) {
        assertEquals(expected, liquidTabPosition(x, width = 320f, inset = 10f, tabCount = 3, isRtl = isRtl), EPSILON)
    }

    private companion object {
        const val EPSILON = 0.0001f
    }
}
