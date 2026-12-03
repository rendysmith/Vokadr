package app.vokadr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AudioMathTest {

    private fun tone(freq: Double, rate: Int, sec: Double) =
        FloatArray((rate * sec).toInt()) { (0.5 * sin(2 * PI * freq * it / rate)).toFloat() }

    private fun rms(a: FloatArray, from: Int = 0, to: Int = a.size): Double {
        var s = 0.0
        for (i in from until to) s += a[i] * a[i].toDouble()
        return sqrt(s / (to - from))
    }

    @Test
    fun resampleLength() {
        assertEquals(48_000, AudioMath.resampledLength(44_100, 44_100, 48_000))
        assertEquals(16_000, AudioMath.resampledLength(48_000, 48_000, 16_000))
        assertEquals(48_000, AudioMath.resample(FloatArray(44_100), 44_100, 48_000).size)
    }

    @Test
    fun upsamplePreservesTone() {
        val out = AudioMath.resample(tone(1000.0, 44_100, 0.5), 44_100, 48_000)
        val expected = tone(1000.0, 48_000, 0.5)
        var maxErr = 0f
        for (i in 200 until out.size - 200) maxErr = maxOf(maxErr, abs(out[i] - expected[i]))
        assertTrue("max error $maxErr", maxErr < 0.02f)
    }

    @Test
    fun downsampleRemovesAliasingContent() {
        // 20 kHz is above the 8 kHz Nyquist of a 16 kHz output and must be attenuated.
        val out = AudioMath.resample(tone(20_000.0, 48_000, 0.5), 48_000, 16_000)
        assertTrue(rms(out, 100, out.size - 100) < 0.02)
    }

    @Test
    fun linearResampleRoundTrip() {
        val src = tone(300.0, 48_000, 0.2)
        val back = AudioMath.resampleLinear(AudioMath.resampleLinear(src, 48_000, 44_100), 44_100, 48_000)
        assertEquals(rms(src), rms(back, 0, minOf(back.size, src.size)), 0.01)
    }

    @Test
    fun downmixAndUpmix() {
        val st = floatArrayOf(1f, 0f, 0.5f, 0.5f)
        assertEquals(listOf(0.5f, 0.5f), AudioMath.downmix(st, 2).toList())
        assertEquals(listOf(0.2f, 0.2f, 0.4f, 0.4f), AudioMath.upmix(floatArrayOf(0.2f, 0.4f), 2).toList())
    }

    @Test
    fun pcmConversionRoundTrip() {
        val s = shortArrayOf(0, 16384, -32768, 32767)
        val back = AudioMath.floatToPcm16(AudioMath.pcm16ToFloat(s))
        for (i in s.indices) assertEquals(s[i].toFloat(), back[i].toFloat(), 1f)
    }

    @Test
    fun edgeFade() {
        assertEquals(0f, AudioMath.edgeFadeGain(0, 1_000_000, 15_000), 1e-6f)
        assertEquals(0.5f, AudioMath.edgeFadeGain(7_500, 1_000_000, 15_000), 1e-3f)
        assertEquals(1f, AudioMath.edgeFadeGain(500_000, 1_000_000, 15_000), 1e-6f)
        assertEquals(0.5f, AudioMath.edgeFadeGain(992_500, 1_000_000, 15_000), 1e-3f)
    }
}
