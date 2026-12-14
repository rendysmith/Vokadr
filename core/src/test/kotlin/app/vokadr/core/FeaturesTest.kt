package app.vokadr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class SpeedCurveTest {
    @Test
    fun interpolatesAndClamps() {
        val c = SpeedCurve(listOf(CurvePoint(0f, 1f), CurvePoint(1f, 3f)))
        assertEquals(2f, c.at(0.5f), 1e-4f)
        assertEquals(1f, c.at(-1f), 1e-4f)
        assertEquals(SpeedCurve.MAX, SpeedCurve(listOf(CurvePoint(0f, 50f))).at(0.3f), 1e-4f)
    }

    @Test
    fun curvedClipDurationsAndMapping() {
        val clip = Clip(1, "a", 2_400_000, curve = SpeedCurve(listOf(CurvePoint(0f, 2f), CurvePoint(1f, 2f))))
        assertEquals(1_200_000L, clip.displayDurationUs)
        assertEquals(1_200_000L, clip.outputDurationUs)
        assertEquals(1_000_000L, clip.localDisplayToSource(500_000))
        assertEquals(500_000L, clip.sourceToLocalDisplay(1_000_000))
        assertEquals(SpeedCurve.SLICES, clip.speedSlices().size)
    }

    @Test
    fun allPresetsStayInRange() {
        for (p in SpeedCurve.PRESETS) for (i in 0..20) {
            val v = p.at(i / 20f)
            assertTrue(v in SpeedCurve.MIN..SpeedCurve.MAX)
        }
    }

    @Test
    fun speedSlicesKeepPunchInParity() {
        val c = Clip(1, "a", 3_000_000, cuts = listOf(Cut(TimeRange(1_000_000, 2_000_000))), curve = SpeedCurve.custom())
        val segs = Timeline(listOf(c)).segments()
        assertTrue(segs.size > 2)
        assertTrue(segs.filter { it.range.endUs <= 1_000_000 }.none { it.punchIn })
        assertTrue(segs.filter { it.range.startUs >= 2_000_000 }.all { it.punchIn })
    }
}

class OutputMappingTest {
    @Test
    fun displayToOutputSkipsCuts() {
        val c = Clip(1, "a", 4_000_000, cuts = listOf(Cut(TimeRange(1_000_000, 2_000_000))))
        val t = Timeline(listOf(c, Clip(2, "b", 1_000_000)))
        assertEquals(500_000L, t.displayToOutput(500_000))
        assertEquals(1_000_000L, t.displayToOutput(1_500_000)) // inside the cut -> next piece start
        assertEquals(1_500_000L, t.displayToOutput(2_500_000))
        assertEquals(3_500_000L, t.displayToOutput(4_500_000))
    }

    @Test
    fun outputWordsFollowCutsAndSpeed() {
        val words = listOf(Word(0, 400_000, "a"), Word(1_200_000, 1_400_000, "gone"), Word(2_200_000, 2_600_000, "b"))
        val c = Clip(1, "x", 3_000_000, speed = 2f, words = words, cuts = listOf(Cut(TimeRange(1_000_000, 2_000_000))))
        val out = Timeline(listOf(c)).outputWords()
        assertEquals(listOf("a", "b"), out.map { it.text })
        assertEquals(600_000L, out[1].startUs) // 500 ms of output before the cut + 200 ms / 2
    }

    @Test
    fun duplicateInsertsCopyAfter() {
        val t = Timeline(listOf(Clip(1, "a", 1_000_000), Clip(2, "b", 1_000_000))).duplicate(1, 9)
        assertEquals(listOf(1L, 9L, 2L), t.clips.map { it.id })
        assertEquals("a", t.clips[1].uri)
    }
}

class CaptionsTest {
    private fun w(s: Long, e: Long, t: String) = Word(s * 1000, e * 1000, t)

    @Test
    fun groupsByCountGapAndPunctuation() {
        val words = listOf(w(0, 200, "one"), w(200, 400, "two."), w(450, 600, "three"), w(2000, 2200, "four"))
        val p = Captions.group(words)
        assertEquals(listOf("one two.", "three", "four"), p.map { it.text })
    }

    @Test
    fun retimeSpreadsWords() {
        val r = Captions.retime(0, 900, "a b c")
        assertEquals(listOf(0L, 300L, 600L), r.map { it.startUs })
    }
}

class ProjectTest {
    @Test
    fun roundTrip() {
        val t = Timeline(
            clips = listOf(Clip(1, "content://x", 5_000_000, cuts = listOf(Cut(TimeRange(1, 2))), curve = SpeedCurve.PRESETS[0], look = Look(filter = "warm", smooth = 0.5f), words = listOf(Word(0, 1, "hi")))),
            audio = listOf(AudioItem(2, "content://m", "song", 9_000_000, startUs = 1_000_000, volume = 0.5f)),
            overlays = listOf(OverlayItem(3, "content://o", 2_000_000, startUs = 0)),
            texts = listOf(TextItem(4, "Привет", 0, style = TextStyle(anim = TextAnim.BOUNCE))),
        )
        val p = Project(name = "Test", timeline = t, nextId = 5)
        val back = Project.decode(Project.encode(p))
        assertEquals(p, back)
    }

    @Test
    fun unknownKeysAreIgnored() {
        val p = Project.decode("""{"format":1,"name":"x","future":42}""")
        assertEquals("x", p.name)
    }
}

class VoiceEnhancerTest {
    private fun rms(a: FloatArray, from: Int): Double {
        var s = 0.0
        for (i in from until a.size) s += a[i] * a[i].toDouble()
        return sqrt(s / (a.size - from))
    }

    @Test
    fun removesRumbleAndStaysBelowFullScale() {
        val rate = 48_000
        val rumble = FloatArray(rate) { (0.3 * sin(2 * PI * 30 * it / rate)).toFloat() }
        val voice = FloatArray(rate) { (0.3 * sin(2 * PI * 1000 * it / rate)).toFloat() }
        VoiceEnhancer(rate, 1).process(rumble)
        VoiceEnhancer(rate, 1).process(voice)
        assertTrue("rumble kept too much", rms(rumble, rate / 2) < rms(voice, rate / 2) * 0.3)
        assertTrue(voice.all { abs(it) <= 0.97f })
    }
}

class FiltersTest {
    @Test
    fun intensityScalesPreset() {
        val full = Filters.resolve(Look(filter = "warm", intensity = 1f))
        val half = Filters.resolve(Look(filter = "warm", intensity = 0.5f))
        assertEquals(full.temperature / 2, half.temperature, 1e-4f)
        assertEquals(1f, Filters.resolve(Look()).contrast, 1e-6f)
    }
}
