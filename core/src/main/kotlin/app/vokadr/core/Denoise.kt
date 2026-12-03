package app.vokadr.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** A denoiser working on fixed frames of mono 48 kHz float audio. */
interface FrameDenoiser : AutoCloseable {
    /** Processes [FRAME] samples in place and returns a voice probability in [0, 1] (or -1 if unknown). */
    fun process(frame: FloatArray): Float
    override fun close() {}

    companion object {
        const val SAMPLE_RATE = 48_000
        const val FRAME = 480
    }
}

/**
 * Runs a [FrameDenoiser] over a whole mono 48 kHz buffer, mixing with the dry signal by [strength].
 * Returns the processed audio and per-10ms VAD values.
 */
fun FrameDenoiser.processAll(mono48k: FloatArray, strength: Float): Pair<FloatArray, FloatArray> {
    val n = FrameDenoiser.FRAME
    val frames = (mono48k.size + n - 1) / n
    val out = FloatArray(mono48k.size)
    val vad = FloatArray(frames)
    val buf = FloatArray(n)
    val s = strength.coerceIn(0f, 1f)
    for (f in 0 until frames) {
        val from = f * n
        val len = minOf(n, mono48k.size - from)
        buf.fill(0f)
        System.arraycopy(mono48k, from, buf, 0, len)
        vad[f] = process(buf)
        for (i in 0 until len) out[from + i] = mono48k[from + i] * (1 - s) + buf[i] * s
    }
    return out to vad
}

/**
 * Pure-Kotlin fallback: STFT spectral gate with a Wiener-style gain and a tracked noise floor.
 * Streaming, 1024-point FFT with 50 % overlap (sqrt-Hann analysis/synthesis), ~21 ms latency.
 */
class SpectralGateDenoiser(
    private val overSubtraction: Float = 1.6f,
    private val floorGain: Float = 0.08f,
) : FrameDenoiser {
    private val n = 1024
    private val hop = n / 2
    private val bins = n / 2 + 1
    private val window = FloatArray(n) { sqrt(0.5f - 0.5f * cos(2 * PI * it / n).toFloat()) }
    private val inFifo = FloatArray(n)
    private var inFill = n - hop // start with half a window of zeros
    private val outAcc = FloatArray(n)
    private val outQueue = ArrayDeque<Float>()
    private val noise = FloatArray(bins)
    private val prevGain = FloatArray(bins) { 1f }
    private var framesSeen = 0
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private var lastVad = 0f

    init {
        repeat(hop) { outQueue.addLast(0f) } // latency compensation for the first hop
    }

    override fun process(frame: FloatArray): Float {
        for (x in frame) {
            inFifo[inFill++] = x
            if (inFill == n) {
                processBlock()
                System.arraycopy(inFifo, hop, inFifo, 0, n - hop)
                inFill = n - hop
            }
        }
        for (i in frame.indices) frame[i] = outQueue.removeFirstOrNull() ?: 0f
        return lastVad
    }

    private fun processBlock() {
        for (i in 0 until n) { re[i] = inFifo[i] * window[i]; im[i] = 0f }
        Fft.transform(re, im, inverse = false)
        var speechBins = 0
        for (k in 0 until bins) {
            val p = re[k] * re[k] + im[k] * im[k]
            // Noise floor: average power of noise-like frames; speech-like bins only creep it up.
            noise[k] = when {
                framesSeen == 0 -> p
                framesSeen < 10 -> noise[k] * 0.8f + p * 0.2f
                p < noise[k] * 3f -> noise[k] * 0.95f + p * 0.05f
                else -> noise[k] * 1.002f
            }
            val snrGain = max(floorGain, 1f - overSubtraction * noise[k] / (p + 1e-12f))
            val g = 0.6f * snrGain + 0.4f * prevGain[k] // temporal smoothing against musical noise
            prevGain[k] = g
            if (p > noise[k] * 4f) speechBins++
            re[k] *= g; im[k] *= g
            if (k in 1 until n / 2) { re[n - k] = re[k]; im[n - k] = -im[k] }
        }
        lastVad = (speechBins.toFloat() / (bins / 4)).coerceIn(0f, 1f)
        framesSeen++
        Fft.transform(re, im, inverse = true)
        for (i in 0 until n) outAcc[i] += re[i] * window[i]
        for (i in 0 until hop) outQueue.addLast(outAcc[i])
        System.arraycopy(outAcc, hop, outAcc, 0, n - hop)
        outAcc.fill(0f, n - hop, n)
    }
}

/** In-place iterative radix-2 complex FFT. */
object Fft {
    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        require(n and (n - 1) == 0) { "size must be a power of two" }
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}
