package app.vokadr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class DenoiseTest {
    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += a[i] * a[i].toDouble()
        return sqrt(s / (to - from))
    }

    @Test
    fun fftRoundTrip() {
        val re = FloatArray(16) { it.toFloat() }
        val im = FloatArray(16)
        Fft.transform(re, im, false)
        Fft.transform(re, im, true)
        for (i in 0 until 16) assertEquals(i.toFloat(), re[i], 1e-3f)
    }

    @Test
    fun spectralGateReducesStationaryNoiseAndKeepsTone() {
        val rate = FrameDenoiser.SAMPLE_RATE
        val rnd = java.util.Random(7)
        // 1 s of noise only, then 1 s of noise + tone.
        val input = FloatArray(rate * 2) { i ->
            val n = (rnd.nextGaussian() * 0.02).toFloat()
            if (i >= rate) n + (0.3 * sin(2 * PI * 440 * i / rate)).toFloat() else n
        }
        val (out, vad) = SpectralGateDenoiser().processAll(input, strength = 1f)
        assertEquals(input.size, out.size)
        assertEquals(input.size / FrameDenoiser.FRAME, vad.size)
        val noiseBefore = rms(input, rate / 2, rate)
        val noiseAfter = rms(out, rate / 2, rate)
        assertTrue("noise $noiseBefore -> $noiseAfter", noiseAfter < noiseBefore * 0.5)
        val toneAfter = rms(out, rate + rate / 4, rate * 2 - rate / 8)
        assertTrue("tone level $toneAfter", toneAfter > 0.15)
    }

    @Test
    fun zeroStrengthIsBypass() {
        val input = FloatArray(4800) { (it % 7) / 10f }
        val (out, _) = SpectralGateDenoiser().processAll(input, strength = 0f)
        assertEquals(input.toList(), out.toList())
    }
}
