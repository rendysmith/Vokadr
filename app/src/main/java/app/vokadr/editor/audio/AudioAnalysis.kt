package app.vokadr.editor.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import app.vokadr.core.AudioMath
import app.vokadr.core.Clip
import app.vokadr.core.Cut
import app.vokadr.core.FrameDenoiser
import app.vokadr.core.RangeMath
import app.vokadr.core.SilenceDetector
import app.vokadr.core.SilenceParams
import app.vokadr.core.TimeRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.log10
import kotlin.math.sqrt

/** Per-20 ms loudness (dBFS) and voice probability of a clip's denoised audio. */
class LevelProfile(val startUs: Long, val endUs: Long, val levelsDb: FloatArray, val vad: FloatArray)

object AudioAnalysis {
    private const val WINDOW = 960 // 20 ms at 48 kHz = 2 RNNoise frames

    /**
     * Decodes the trimmed part of [clip], denoises it (order: denoise → detect) and measures levels.
     * Streams in chunks, so long videos do not need much memory. Runs on [Dispatchers.Default].
     */
    suspend fun profile(context: Context, clip: Clip, onProgress: (Float) -> Unit = {}): LevelProfile =
        withContext(Dispatchers.Default) {
            val levels = FloatArrayBuilder()
            val vads = FloatArrayBuilder()
            val frame = FloatArray(FrameDenoiser.FRAME)
            var frameFill = 0
            var winSum = 0.0
            var winVad = 0f
            var winCount = 0
            var firstUs = -1L
            Denoisers.create().use { den ->
                AudioDecoder.decode(context, Uri.parse(clip.uri), clip.trimStartUs, clip.trimEndUs) { mono, rate, ptsUs ->
                    if (firstUs < 0) firstUs = ptsUs
                    val s48 = AudioMath.resample(mono, rate, FrameDenoiser.SAMPLE_RATE)
                    for (x in s48) {
                        frame[frameFill++] = x
                        if (frameFill == FrameDenoiser.FRAME) {
                            val v = den.process(frame)
                            for (y in frame) winSum += y * y.toDouble()
                            winVad += v
                            winCount += FrameDenoiser.FRAME
                            frameFill = 0
                            if (winCount >= WINDOW) {
                                levels.add((20 * log10(sqrt(winSum / winCount) + 1e-9)).toFloat())
                                vads.add(winVad / 2f)
                                winSum = 0.0; winVad = 0f; winCount = 0
                            }
                        }
                    }
                    onProgress(((ptsUs - clip.trimStartUs).toFloat() / clip.trimmedDurationUs).coerceIn(0f, 1f))
                }
            }
            val start = if (firstUs < 0) clip.trimStartUs else maxOf(firstUs, clip.trimStartUs)
            LevelProfile(start, clip.trimEndUs, levels.toArray(), vads.toArray())
        }

    /** Turns a level profile into cuts for [clip], in source time. */
    fun cutsFor(clip: Clip, profile: LevelProfile, params: SilenceParams): List<Cut> {
        val p = params.copy(windowMs = 20)
        val total = profile.endUs - profile.startUs
        val local = SilenceDetector.detectCutsFromLevels(profile.levelsDb, p, total, profile.vad)
        val shifted = local.map { TimeRange(it.startUs + profile.startUs, it.endUs + profile.startUs) }
        return RangeMath.clamp(shifted, clip.trimRange).map { Cut(it) }
    }

    /** Decodes up to [maxUs] from the trim start as 48 kHz mono (for the before/after preview). */
    suspend fun loadPreview(context: Context, clip: Clip, maxUs: Long = 6_000_000): FloatArray =
        withContext(Dispatchers.Default) {
            val out = FloatArrayBuilder()
            val end = minOf(clip.trimEndUs, clip.trimStartUs + maxUs)
            AudioDecoder.decode(context, Uri.parse(clip.uri), clip.trimStartUs, end) { mono, rate, _ ->
                out.addAll(AudioMath.resample(mono, rate, FrameDenoiser.SAMPLE_RATE))
            }
            out.toArray()
        }

    /** Plays 48 kHz mono float audio, returning when done or cancelled. */
    suspend fun play(samples: FloatArray) = withContext(Dispatchers.IO) {
        val minBuf = AudioTrack.getMinBufferSize(48_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48_000)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            var pos = 0
            val chunk = 4800
            while (pos < samples.size) {
                coroutineContext.ensureActive()
                val len = minOf(chunk, samples.size - pos)
                track.write(samples, pos, len, AudioTrack.WRITE_BLOCKING)
                pos += len
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }
}

/** Growable float array without boxing. */
class FloatArrayBuilder {
    private var data = FloatArray(4096)
    var size = 0
        private set

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    fun addAll(a: FloatArray) {
        while (size + a.size > data.size) data = data.copyOf(data.size * 2)
        System.arraycopy(a, 0, data, size, a.size)
        size += a.size
    }

    fun toArray(): FloatArray = data.copyOf(size)
}
