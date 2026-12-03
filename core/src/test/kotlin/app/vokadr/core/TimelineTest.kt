package app.vokadr.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineTest {
    private fun clip(id: Long, dur: Long = 10_000_000) = Clip(id, "u$id", dur)

    @Test
    fun keptRangesRespectCutsAndRestore() {
        val c = clip(1).copy(cuts = listOf(Cut(TimeRange(1_000_000, 2_000_000)), Cut(TimeRange(5_000_000, 6_000_000), restored = true)))
        assertEquals(listOf(TimeRange(0, 1_000_000), TimeRange(2_000_000, 10_000_000)), c.keptRanges())
        assertEquals(9_000_000L, c.outputDurationUs)
    }

    @Test
    fun speedScalesDuration() {
        assertEquals(5_000_000L, clip(1).copy(speed = 2f).outputDurationUs)
    }

    @Test
    fun splitDividesCuts() {
        val c = clip(1).copy(cuts = listOf(Cut(TimeRange(4_000_000, 6_000_000))))
        val t = Timeline(listOf(c)).split(1, 5_000_000, newId = 2)
        assertEquals(2, t.clips.size)
        assertEquals(TimeRange(0, 5_000_000), t.clips[0].trimRange)
        assertEquals(TimeRange(5_000_000, 10_000_000), t.clips[1].trimRange)
        assertEquals(TimeRange(4_000_000, 5_000_000), t.clips[0].cuts.single().range)
        assertEquals(TimeRange(5_000_000, 6_000_000), t.clips[1].cuts.single().range)
        assertEquals(8_000_000L, t.outputDurationUs)
    }

    @Test
    fun moveAndDelete() {
        val t = Timeline(listOf(clip(1), clip(2), clip(3)))
        assertEquals(listOf(2L, 3L, 1L), t.move(1, 5).clips.map { it.id })
        assertEquals(listOf(1L, 3L), t.delete(2).clips.map { it.id })
    }

    @Test
    fun trimIsClamped() {
        val t = Timeline(listOf(clip(1))).trim(1, -5, 20_000_000)
        assertEquals(TimeRange(0, 10_000_000), t.clips[0].trimRange)
    }

    @Test
    fun locateSkipsCuts() {
        val c = clip(1).copy(cuts = listOf(Cut(TimeRange(1_000_000, 2_000_000))))
        val t = Timeline(listOf(c, clip(2)))
        assertEquals(0 to 2_500_000L, t.locate(1_500_000))
        assertEquals(1 to 500_000L, t.locate(9_500_000))
    }
}

class DisplayMappingTest {
    @Test
    fun displayRoundTrip() {
        val t = Timeline(listOf(Clip(1, "a", 4_000_000, speed = 2f), Clip(2, "b", 3_000_000, trimStartUs = 1_000_000)))
        assertEquals(4_000_000L, t.displayDurationUs)
        assertEquals(0 to 2_000_000L, t.displayToSource(1_000_000))
        assertEquals(1 to 1_500_000L, t.displayToSource(2_500_000))
        assertEquals(2_500_000L, t.sourceToDisplay(1, 1_500_000))
        assertEquals(1_000_000L, t.sourceToDisplay(0, 2_000_000))
    }

    @Test
    fun segmentsAreNumberedAcrossClips() {
        val c = Clip(1, "a", 3_000_000, cuts = listOf(Cut(TimeRange(1_000_000, 2_000_000))))
        val s = Timeline(listOf(c, Clip(2, "b", 1_000_000))).segments()
        assertEquals(listOf(0, 1, 2), s.map { it.ordinal })
        assertEquals(listOf(false, true, false), s.map { it.punchIn })
    }
}
