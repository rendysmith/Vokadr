package app.vokadr.editor.export

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.Effect
import androidx.media3.effect.Crop
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import app.vokadr.core.FrameDenoiser
import app.vokadr.core.Segment
import app.vokadr.core.Timeline
import app.vokadr.editor.audio.DenoiseAudioProcessor
import app.vokadr.editor.audio.EnvelopeAudioProcessor

enum class ExportResolution(val width: Int, val height: Int, val bitrate: Int) {
    P720(720, 1280, 6_000_000),
    P1080(1080, 1920, 12_000_000),
}

data class ExportOptions(
    val resolution: ExportResolution = ExportResolution.P1080,
    val frameRate: Float = 30f,
    val punchIn: Boolean = false,
    val punchInScale: Float = 1.1f,
    val fadeUs: Long = 15_000,
)

/**
 * Converts the timeline into a Media3 [Composition]: one [EditedMediaItem] per kept segment.
 * Audio chain per item: (→ mono, 48 kHz, speed) → denoise → (→ stereo) → gain + edge fades.
 * Every item ends up as 48 kHz stereo PCM so the sequence can be concatenated cleanly.
 * Stage 2 GPU effects (Glow, LUTs, text) plug into [videoEffects].
 */
object ExportPlanner {

    fun build(timeline: Timeline, options: ExportOptions): Composition {
        val segments = timeline.segments()
        require(segments.isNotEmpty()) { "Nothing to export" }
        val items = segments.map { item(it, options) }
        return Composition.Builder(EditedMediaItemSequence(items))
            .experimentalSetForceAudioTrack(true)
            .build()
    }

    private fun item(seg: Segment, o: ExportOptions): EditedMediaItem {
        val media = MediaItem.Builder()
            .setUri(Uri.parse(seg.clip.uri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionUs(seg.range.startUs)
                    .setEndPositionUs(seg.range.endUs)
                    .build()
            )
            .build()
        return EditedMediaItem.Builder(media)
            .setEffects(Effects(audioProcessors(seg, o), videoEffects(seg, o)))
            .build()
    }

    fun audioProcessors(seg: Segment, o: ExportOptions): List<AudioProcessor> {
        val c = seg.clip
        val list = ArrayList<AudioProcessor>()
        val sonic = SonicAudioProcessor().apply {
            setOutputSampleRateHz(FrameDenoiser.SAMPLE_RATE)
            setSpeed(c.speed)
            setPitch(1f)
        }
        if (c.denoise.enabled) {
            list += mixer(1)
            list += sonic
            list += DenoiseAudioProcessor(c.denoise.strength)
            list += mixer(2)
        } else {
            list += mixer(2)
            list += sonic
        }
        // Only fade at real cut points; a fade at an untouched clip boundary is harmless but unnecessary.
        val fade = if (c.cuts.any { !it.restored }) o.fadeUs else 0L
        list += EnvelopeAudioProcessor(c.volume, seg.outputDurationUs, fade)
        return list
    }

    private fun mixer(outChannels: Int) = ChannelMixingAudioProcessor().apply {
        for (inCh in 1..2) putChannelMixingMatrix(ChannelMixingMatrix.create(inCh, outChannels))
    }

    fun videoEffects(seg: Segment, o: ExportOptions): List<Effect> {
        val list = ArrayList<Effect>()
        if (seg.clip.speed != 1f) list += SpeedChangeEffect(seg.clip.speed)
        if (o.punchIn && seg.punchIn && seg.clip.cuts.any { !it.restored }) {
            val k = 1f / o.punchInScale
            list += Crop(-k, k, -k, k)
        }
        list += Presentation.createForWidthAndHeight(o.resolution.width, o.resolution.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        list += FrameDropEffect.createDefaultFrameDropEffect(o.frameRate)
        return list
    }
}
