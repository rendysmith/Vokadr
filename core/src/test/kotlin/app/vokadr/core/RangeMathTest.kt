package app.vokadr.core

import org.junit.Assert.assertEquals
import org.junit.Test

class RangeMathTest {
    private fun r(a: Long, b: Long) = TimeRange(a, b)

    @Test
    fun mergeOverlappingAndTouching() {
        assertEquals(listOf(r(0, 30), r(40, 50)), RangeMath.merge(listOf(r(20, 30), r(0, 10), r(10, 25), r(40, 50))))
    }

    @Test
    fun mergeWithTolerance() {
        assertEquals(listOf(r(0, 50)), RangeMath.merge(listOf(r(0, 10), r(15, 50)), toleranceUs = 5))
    }

    @Test
    fun subtractHoles() {
        assertEquals(listOf(r(0, 10), r(20, 30), r(40, 100)), RangeMath.subtract(r(0, 100), listOf(r(10, 20), r(30, 40))))
        assertEquals(listOf(r(10, 90)), RangeMath.subtract(r(0, 100), listOf(r(-5, 10), r(90, 200))))
        assertEquals(emptyList<TimeRange>(), RangeMath.subtract(r(0, 100), listOf(r(0, 100))))
    }

    @Test
    fun clampAndDropShort() {
        assertEquals(listOf(r(5, 10)), RangeMath.clamp(listOf(r(0, 10), r(20, 30)), r(5, 15)))
        assertEquals(listOf(r(0, 50)), RangeMath.dropShort(listOf(r(0, 50), r(60, 62)), 10))
    }
}
