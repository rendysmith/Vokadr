package app.vokadr.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** RBJ biquad filter (Direct Form I) for one channel. */
class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }

    companion object {
        private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

        fun highPass(rate: Int, f: Double, q: Double = 0.707): Biquad {
            val w = 2 * PI * f / rate; val al = sin(w) / (2 * q); val c = cos(w)
            return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
        }

        fun peaking(rate: Int, f: Double, gainDb: Double, q: Double = 1.0): Biquad {
            val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val al = sin(w) / (2 * q); val c = cos(w)
            return make(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
        }

        fun highShelf(rate: Int, f: Double, gainDb: Double): Biquad {
            val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val c = cos(w)
            val al = sin(w) / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
            return make(
                a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
                (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa,
            )
        }
    }
}

/**
 * "Studio voice": rumble high-pass, de-mud cut, presence and air boost, compressor with
 * make-up gain and a soft limiter. Works in place on interleaved float audio.
 */
class VoiceEnhancer(private val rate: Int, private val channels: Int, amount: Float = 1f) {
    private val k = amount.coerceIn(0f, 1f).toDouble()
    private val chains = List(channels) {
        listOf(
            Biquad.highPass(rate, 85.0),
            Biquad.highPass(rate, 85.0), // 4th order: rumble and handling noise
            Biquad.peaking(rate, 280.0, -3.0 * k, 1.0),
            Biquad.peaking(rate, 3200.0, 4.0 * k, 0.9),
            Biquad.highShelf(rate, 9000.0, 2.5 * k),
        )
    }
    private val attack = exp(-1.0 / (0.005 * rate))
    private val release = exp(-1.0 / (0.12 * rate))
    private var env = 0.0
    private val thresholdDb = -26.0
    private val ratio = 1 + 2.5 * k
    private val makeupDb = 7.0 * k

    fun process(buf: FloatArray) {
        val frames = buf.size / channels
        for (f in 0 until frames) {
            var peak = 0.0
            for (c in 0 until channels) {
                var x = buf[f * channels + c].toDouble()
                for (b in chains[c]) x = b.process(x)
                buf[f * channels + c] = x.toFloat()
                peak = maxOf(peak, kotlin.math.abs(x))
            }
            env = if (peak > env) attack * env + (1 - attack) * peak else release * env + (1 - release) * peak
            val levelDb = 20 * log10(env + 1e-9)
            val over = levelDb - thresholdDb
            val gainDb = (if (over > 0) -over * (1 - 1 / ratio) else 0.0) + makeupDb
            val g = 10.0.pow(gainDb / 20)
            for (c in 0 until channels) {
                val y = buf[f * channels + c] * g
                // Soft limiter just below full scale.
                buf[f * channels + c] = (0.97 * tanh(y / 0.97)).toFloat()
            }
        }
    }
}
