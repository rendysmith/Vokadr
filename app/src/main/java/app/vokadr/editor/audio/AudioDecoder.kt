package app.vokadr.editor.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Streams the first audio track of a media file as mono float chunks.
 * Never loads the whole file into memory; checks for coroutine cancellation between buffers.
 */
object AudioDecoder {

    class NoAudioTrackException : Exception("No audio track")

    /**
     * @param onChunk receives (mono samples, sample rate, presentation time of the first sample in µs).
     */
    suspend fun decode(
        context: Context,
        uri: Uri,
        startUs: Long,
        endUs: Long,
        onChunk: suspend (FloatArray, Int, Long) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw NoAudioTrackException()
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var floatPcm = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0 || extractor.sampleTime > endUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        val buf = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val mono = toMono(buf, channels, floatPcm)
                        codec.releaseOutputBuffer(outIdx, false)
                        if (mono.isNotEmpty() && info.presentationTimeUs < endUs) {
                            // Drop samples before startUs (we seeked to the previous sync sample).
                            val skip = ((startUs - info.presentationTimeUs) * rate / 1_000_000).toInt()
                            if (skip <= 0) onChunk(mono, rate, info.presentationTimeUs)
                            else if (skip < mono.size) onChunk(mono.copyOfRange(skip, mono.size), rate, startUs)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun toMono(buf: java.nio.ByteBuffer, channels: Int, isFloat: Boolean): FloatArray {
        if (isFloat) {
            val fb = buf.asFloatBuffer()
            val frames = fb.remaining() / channels
            return FloatArray(frames) { f ->
                var s = 0f
                for (c in 0 until channels) s += fb.get(f * channels + c)
                s / channels
            }
        }
        val sb = buf.asShortBuffer()
        val frames = sb.remaining() / channels
        return FloatArray(frames) { f ->
            var s = 0f
            for (c in 0 until channels) s += sb.get(f * channels + c)
            s / channels / 32768f
        }
    }
}
