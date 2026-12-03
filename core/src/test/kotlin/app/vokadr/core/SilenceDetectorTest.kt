package app.vokadr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SilenceDetectorTest {
    private val rate = 48_000

    /** Builds audio from (seconds, isSpeech) parts: speech = 0.3 amplitude tone, silence = tiny noise. */
    private fun audio(vararg parts: Pair<Double, Boolean>): FloatArray {
        val out = ArrayList<Float>()
        val rnd = java.util.Random(1)
        for ((sec, speech) in parts) {
            repeat((sec * rate).toInt()) { i ->
                out += if (speech) (0.3 * sin(2 * PI * 220 * i / rate)).toFloat()
                else (rnd.nextGaussian() * 0.001).toFloat()
            }
        }
        return out.toFloatArray()
    }

    @Test
    fun levelsAreInDbfs() {
        val lv = SilenceDetector.windowLevelsDb(FloatArray(960) { 0.5f }, rate)
        assertEquals(1, lv.size)
        assertEquals(-6.02f, lv[0], 0.05f)
    }

    @Test
    fun detectsPauseBetweenSpeechWithPadding() {
        val a = audio(1.0 to true, 0.6 to false, 1.0 to true)
        val cuts = SilenceDetector.detectCuts(a, rate, SilenceParams(paddingSec = 0.05f))
        assertEquals(1, cuts.size)
        assertEquals(1_050_000.0, cuts[0].startUs.toDouble(), 20_000.0)
        assertEquals(1_550_000.0, cuts[0].endUs.toDouble(), 20_000.0)
    }

    @Test
    fun shortPausesAreKept() {
        val a = audio(1.0 to true, 0.15 to false, 1.0 to true)
        assertTrue(SilenceDetector.detectCuts(a, rate).isEmpty())
    }

    @Test
    fun leadingAndTrailingSilenceAreCutToTheEdges() {
        val a = audio(0.5 to false, 1.0 to true, 0.5 to false)
        val cuts = SilenceDetector.detectCuts(a, rate)
        assertEquals(2, cuts.size)
        assertEquals(0L, cuts[0].startUs)
        assertEquals(2_000_000L, cuts[1].endUs)
        assertEquals(450_000.0, cuts[0].endUs.toDouble(), 20_000.0)
    }

    @Test
    fun vadCanVetoLoudNonSpeech() {
        val levels = floatArrayOf(-10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f, -10f)
        val vad = FloatArray(levels.size) { if (it < 5) 0.9f else 0.1f }
        val p = SilenceParams(useVad = true, paddingSec = 0f)
        val cuts = SilenceDetector.detectCutsFromLevels(levels, p, 400_000, vad)
        assertEquals(listOf(TimeRange(100_000, 400_000)), cuts)
    }

    @Test
    fun allSilenceIsOneCut() {
        val cuts = SilenceDetector.detectCuts(audio(1.0 to false), rate)
        assertEquals(listOf(TimeRange(0, 1_000_000)), cuts)
    }
}
