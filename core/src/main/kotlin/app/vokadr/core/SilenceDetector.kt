package app.vokadr.core

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Parameters for pause detection.
 * @param thresholdDb windows quieter than this (RMS, dBFS) are treated as silence.
 * @param minPauseSec only pauses at least this long are cut.
 * @param paddingSec speech is kept with this much air on each side.
 * @param useVad if true and VAD probabilities are given, a window counts as speech when
 *   either its level is above threshold AND the VAD agrees (prob ≥ [vadThreshold]).
 */
@kotlinx.serialization.Serializable
data class SilenceParams(
    val thresholdDb: Float = -35f,
    val minPauseSec: Float = 0.25f,
    val paddingSec: Float = 0.05f,
    val windowMs: Int = 20,
    val useVad: Boolean = false,
    val vadThreshold: Float = 0.5f,
)

object SilenceDetector {

    /** RMS level of each [windowMs] window in dBFS (samples are floats in [-1, 1]). */
    fun windowLevelsDb(samples: FloatArray, sampleRate: Int, windowMs: Int = 20): FloatArray {
        val win = (sampleRate * windowMs / 1000).coerceAtLeast(1)
        val n = (samples.size + win - 1) / win
        val out = FloatArray(n)
        for (w in 0 until n) {
            val from = w * win
            val to = minOf(from + win, samples.size)
            var sum = 0.0
            for (i in from until to) sum += samples[i].toDouble() * samples[i]
            val rms = sqrt(sum / (to - from))
            out[w] = (20 * log10(rms + 1e-9)).toFloat()
        }
        return out
    }

    /**
     * Finds the ranges that should be cut out, in microseconds relative to the start of [samples].
     * @param vad optional per-window voice probabilities (same window grid as the levels).
     */
    fun detectCuts(
        samples: FloatArray,
        sampleRate: Int,
        params: SilenceParams = SilenceParams(),
        vad: FloatArray? = null,
    ): List<TimeRange> {
        val levels = windowLevelsDb(samples, sampleRate, params.windowMs)
        val totalUs = samples.size * 1_000_000L / sampleRate
        return detectCutsFromLevels(levels, params, totalUs, vad)
    }

    /** Pure core of [detectCuts]; operates on precomputed window levels. */
    fun detectCutsFromLevels(
        levelsDb: FloatArray,
        params: SilenceParams,
        totalUs: Long,
        vad: FloatArray? = null,
    ): List<TimeRange> {
        val winUs = params.windowMs * 1000L
        val speech = BooleanArray(levelsDb.size) { i ->
            val loud = levelsDb[i] > params.thresholdDb
            if (params.useVad && vad != null && i < vad.size) loud && vad[i] >= params.vadThreshold else loud
        }
        val minPauseUs = (params.minPauseSec * 1_000_000).toLong()
        val padUs = (params.paddingSec * 1_000_000).toLong()
        val cuts = ArrayList<TimeRange>()
        var i = 0
        while (i < speech.size) {
            if (speech[i]) { i++; continue }
            val runStart = i
            while (i < speech.size && !speech[i]) i++
            val startUs = runStart * winUs
            val endUs = minOf(i * winUs, totalUs)
            if (endUs - startUs < minPauseUs) continue
            // Keep padding next to speech, but not at the very edges of the clip.
            val cutStart = if (runStart == 0) 0L else startUs + padUs
            val cutEnd = if (i >= speech.size) totalUs else endUs - padUs
            if (cutEnd > cutStart) cuts += TimeRange(cutStart, cutEnd)
        }
        return RangeMath.merge(cuts)
    }
}
