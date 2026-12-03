package app.vokadr.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/** Helpers for PCM conversion, channel mixing and sample-rate conversion. */
object AudioMath {

    fun pcm16ToFloat(pcm: ShortArray): FloatArray = FloatArray(pcm.size) { pcm[it] / 32768f }

    fun floatToPcm16(f: FloatArray): ShortArray = ShortArray(f.size) {
        (f[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort()
    }

    /** Averages interleaved channels into mono. */
    fun downmix(interleaved: FloatArray, channels: Int): FloatArray {
        if (channels == 1) return interleaved.copyOf()
        val frames = interleaved.size / channels
        return FloatArray(frames) { f ->
            var s = 0f
            for (c in 0 until channels) s += interleaved[f * channels + c]
            s / channels
        }
    }

    /** Duplicates mono into [channels] interleaved channels. */
    fun upmix(mono: FloatArray, channels: Int): FloatArray {
        if (channels == 1) return mono.copyOf()
        val out = FloatArray(mono.size * channels)
        for (f in mono.indices) for (c in 0 until channels) out[f * channels + c] = mono[f]
        return out
    }

    /** Number of output samples produced when resampling [inputSize] samples. */
    fun resampledLength(inputSize: Int, fromRate: Int, toRate: Int): Int =
        ((inputSize.toLong() * toRate + fromRate - 1) / fromRate).toInt()

    /**
     * Band-limited mono resampler (windowed-sinc, [taps] zero crossings per side).
     * Good enough for speech analysis and previews; export uses Media3's resampler.
     */
    fun resample(input: FloatArray, fromRate: Int, toRate: Int, taps: Int = 8): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input.copyOf()
        val outLen = resampledLength(input.size, fromRate, toRate)
        val ratio = toRate.toDouble() / fromRate
        val cutoff = minOf(1.0, ratio) // low-pass at the lower Nyquist when downsampling
        val radius = taps / cutoff
        val out = FloatArray(outLen)
        for (o in 0 until outLen) {
            val center = o / ratio
            val lo = floor(center - radius).toInt().coerceAtLeast(0)
            val hi = minOf(input.size - 1, (center + radius).toInt())
            var acc = 0.0
            var norm = 0.0
            for (i in lo..hi) {
                val x = (i - center) * cutoff
                val w = sinc(x) * blackman((i - center) / radius)
                acc += input[i] * w
                norm += w
            }
            out[o] = if (abs(norm) > 1e-9) (acc / norm).toFloat() else 0f
        }
        return out
    }

    /** Simple linear interpolation resampler (cheap; used for visual waveforms). */
    fun resampleLinear(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input.copyOf()
        val outLen = resampledLength(input.size, fromRate, toRate)
        val step = fromRate.toDouble() / toRate
        return FloatArray(outLen) { o ->
            val pos = o * step
            val i = pos.toInt().coerceAtMost(input.size - 1)
            val j = minOf(i + 1, input.size - 1)
            val t = (pos - i).toFloat()
            input[i] * (1 - t) + input[j] * t
        }
    }

    /**
     * Gain of a short fade at both edges of a segment of length [durationUs],
     * evaluated at [positionUs]. Used to avoid clicks at jump cuts.
     */
    fun edgeFadeGain(positionUs: Long, durationUs: Long, fadeUs: Long): Float {
        if (fadeUs <= 0 || durationUs <= 0) return 1f
        val f = minOf(fadeUs, durationUs / 2).coerceAtLeast(1)
        val fromStart = positionUs.toFloat() / f
        val fromEnd = (durationUs - positionUs).toFloat() / f
        return minOf(1f, fromStart, fromEnd).coerceIn(0f, 1f)
    }

    /** Mixes dry and wet signals: strength 0 = original, 1 = fully processed. */
    fun mix(dry: FloatArray, wet: FloatArray, strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        return FloatArray(minOf(dry.size, wet.size)) { dry[it] * (1 - s) + wet[it] * s }
    }

    private fun sinc(x: Double) = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)

    private fun blackman(t: Double): Double {
        if (abs(t) >= 1.0) return 0.0
        val x = (t + 1) / 2 // 0..1
        return 0.42 - 0.5 * kotlin.math.cos(2 * PI * x) + 0.08 * kotlin.math.cos(4 * PI * x)
    }
}
