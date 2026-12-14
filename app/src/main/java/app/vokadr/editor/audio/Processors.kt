package app.vokadr.editor.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import app.vokadr.core.AudioMath
import app.vokadr.core.FrameDenoiser
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3 audio processor that denoises 48 kHz mono PCM16 in 10 ms frames.
 * Place it after a channel mixer (→ mono) and a Sonic resampler (→ 48 kHz).
 */
class DenoiseAudioProcessor(
    private val strength: Float,
    private val factory: () -> FrameDenoiser = Denoisers::create,
) : BaseAudioProcessor() {

    private val n = FrameDenoiser.FRAME
    private val frame = FloatArray(n)
    private val dry = FloatArray(n)
    private var fill = 0
    private var denoiser: FrameDenoiser? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.channelCount != 1 ||
            inputAudioFormat.sampleRate != FrameDenoiser.SAMPLE_RATE
        ) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val shorts = inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val count = shorts.remaining()
        val outFrames = (fill + count) / n
        val out = replaceOutputBuffer(outFrames * n * 2)
        val d = denoiser ?: factory().also { denoiser = it }
        for (i in 0 until count) {
            val s = shorts.get() / 32768f
            frame[fill] = s; dry[fill] = s; fill++
            if (fill == n) { runFrame(d, out, n); fill = 0 }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    private fun runFrame(d: FrameDenoiser, out: ByteBuffer, len: Int) {
        d.process(frame)
        val s = strength.coerceIn(0f, 1f)
        for (i in 0 until len) {
            val v = dry[i] * (1 - s) + frame[i] * s
            out.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
    }

    override fun onQueueEndOfStream() {
        if (fill == 0) return
        val len = fill
        for (i in fill until n) { frame[i] = 0f; dry[i] = 0f }
        val out = replaceOutputBuffer(len * 2)
        runFrame(denoiser ?: factory().also { denoiser = it }, out, len)
        fill = 0
        out.flip()
    }

    override fun onFlush() {
        fill = 0
        denoiser?.close()
        denoiser = null
    }

    override fun onReset() {
        denoiser?.close()
        denoiser = null
    }
}

/**
 * Applies a constant gain plus fades at the start and end of a segment
 * (short ones are anti-click for jump cuts, long ones are music fade-in/out). PCM16, any channels.
 */
class EnvelopeAudioProcessor(
    private val gain: Float,
    private val segmentDurationUs: Long,
    private val fadeInUs: Long,
    private val fadeOutUs: Long = fadeInUs,
) : BaseAudioProcessor() {
    private var frames = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    private fun fade(posUs: Long): Float {
        var g = 1f
        if (fadeInUs > 0) g = minOf(g, posUs.toFloat() / fadeInUs)
        if (fadeOutUs > 0) g = minOf(g, (segmentDurationUs - posUs).toFloat() / fadeOutUs)
        return g.coerceIn(0f, 1f)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val ch = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate
        val shorts = inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val count = shorts.remaining()
        val out = replaceOutputBuffer(count * 2)
        var i = 0
        while (i < count) {
            val g = gain * fade(frames * 1_000_000L / rate)
            for (c in 0 until ch) {
                if (i >= count) break
                out.putShort((shorts.get() * g).toInt().coerceIn(-32768, 32767).toShort())
                i++
            }
            frames++
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onFlush() { frames = 0 }
}

/** "Studio voice" EQ + compressor ([VoiceEnhancer]) as a Media3 processor. PCM16, any channels. */
class EnhanceAudioProcessor(private val amount: Float = 1f) : BaseAudioProcessor() {
    private var enhancer: app.vokadr.core.VoiceEnhancer? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val shorts = inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val count = shorts.remaining()
        val f = FloatArray(count) { shorts.get() / 32768f }
        val e = enhancer ?: app.vokadr.core.VoiceEnhancer(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, amount)
            .also { enhancer = it }
        e.process(f)
        val out = replaceOutputBuffer(count * 2)
        for (v in f) out.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onFlush() { enhancer = null }
}
