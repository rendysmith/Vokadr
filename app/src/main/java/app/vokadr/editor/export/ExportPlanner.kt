package app.vokadr.editor.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.Size
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Crop
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import app.vokadr.core.Captions
import app.vokadr.core.DenoiseSettings
import app.vokadr.core.FrameDenoiser
import app.vokadr.core.OverlayItem
import app.vokadr.core.Phrase
import app.vokadr.core.Segment
import app.vokadr.core.Timeline
import app.vokadr.editor.audio.DenoiseAudioProcessor
import app.vokadr.editor.audio.EnhanceAudioProcessor
import app.vokadr.editor.audio.EnvelopeAudioProcessor
import app.vokadr.editor.effects.LookEffects
import app.vokadr.editor.text.TextRenderer
import app.vokadr.editor.text.TimedText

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

/** Things drawn on top of the video, resolved to output time. */
class OverlayPlan(
    val texts: List<TimedText>,
    val phrases: List<Phrase>,
    val captionStyleVisible: Boolean,
    val pips: List<Pair<OverlayItem, Long>>, // item + output start
    val timeline: Timeline,
) {
    val isEmpty get() = texts.isEmpty() && (phrases.isEmpty() || !captionStyleVisible) && pips.isEmpty()

    companion object {
        fun of(t: Timeline): OverlayPlan {
            val texts = t.texts.map {
                val s = t.displayToOutput(it.startUs)
                TimedText(it, s, maxOf(s + 1, t.displayToOutput(it.startUs + it.durationUs)))
            }
            val pips = t.overlays.map { it to t.displayToOutput(it.startUs) }
            return OverlayPlan(texts, Captions.group(t.outputWords()), t.captionsVisible, pips, t)
        }
    }
}

/**
 * Converts the project into a Media3 [Composition]:
 * - main sequence: one [EditedMediaItem] per kept, constant-speed segment, with look effects,
 *   punch-in, 9:16 framing and an overlay layer (texts, subtitles, picture-in-picture);
 * - one audio-only sequence per music item and per overlay video sound, positioned with gaps.
 * Audio chain: (→ mono, 48 kHz, speed) → denoise → (→ stereo) → enhance → gain + fades.
 */
object ExportPlanner {

    fun build(context: Context, timeline: Timeline, options: ExportOptions): Composition {
        val segments = timeline.segments()
        require(segments.isNotEmpty()) { "Nothing to export" }
        val overlay = OverlayPlan.of(timeline)
        // Audio is always part of the main sequence: silent clips get a silent track, so music can mix in.
        val main = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
            .addItems(segments.map { mainItem(context, it, timeline, options, overlay) })
            .build()
        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences += main
        val totalUs = timeline.outputDurationUs
        for (a in timeline.audio) {
            if (a.muted) continue
            val start = timeline.displayToOutput(a.startUs)
            audioSequence(a.uri, start, a.trimStartUs, a.durationUs, totalUs, a.volume, a.denoise, a.enhance, a.fadeInUs, a.fadeOutUs, removeVideo = true)
                ?.let { sequences += it }
        }
        for ((o, start) in overlay.pips) {
            if (o.muted || o.volume <= 0f) continue
            audioSequence(o.uri, start, o.trimStartUs, o.durationUs, totalUs, o.volume, DenoiseSettings(), false, 0, 0, removeVideo = true)
                ?.let { sequences += it }
        }
        return Composition.Builder(sequences).build()
    }

    private fun audioSequence(
        uri: String, startOutUs: Long, trimStartUs: Long, durationUs: Long, totalUs: Long,
        volume: Float, denoise: DenoiseSettings, enhance: Boolean, fadeIn: Long, fadeOut: Long, removeVideo: Boolean,
    ): EditedMediaItemSequence? {
        val dur = minOf(durationUs, totalUs - startOutUs)
        if (dur < 100_000) return null
        val media = MediaItem.Builder().setUri(Uri.parse(uri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionUs(trimStartUs).setEndPositionUs(trimStartUs + dur).build()
            ).build()
        val item = EditedMediaItem.Builder(media)
            .setRemoveVideo(removeVideo)
            .setEffects(Effects(audioChain(1f, denoise, enhance, volume, dur, fadeIn, fadeOut), emptyList()))
            .build()
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        if (startOutUs > 0) b.addGap(startOutUs)
        b.addItem(item)
        return b.build()
    }

    private fun mainItem(context: Context, seg: Segment, t: Timeline, o: ExportOptions, overlay: OverlayPlan): EditedMediaItem {
        val media = MediaItem.Builder()
            .setUri(Uri.parse(seg.clip.uri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionUs(seg.range.startUs)
                    .setEndPositionUs(seg.range.endUs)
                    .build()
            )
            .build()
        val c = seg.clip
        val gain = if (t.mainMuted) 0f else c.volume * t.mainVolume
        val fade = if (seg.clipHasCuts) o.fadeUs else 0L
        val audio = audioChain(seg.speed, c.denoise, c.enhance, gain, seg.outputDurationUs, fade, fade)
        return EditedMediaItem.Builder(media)
            .setEffects(Effects(audio, videoEffects(context, seg, o, overlay)))
            .build()
    }

    fun audioChain(
        speed: Float, denoise: DenoiseSettings, enhance: Boolean, gain: Float,
        outDurationUs: Long, fadeIn: Long, fadeOut: Long,
    ): List<AudioProcessor> {
        val list = ArrayList<AudioProcessor>()
        val sonic = SonicAudioProcessor().apply {
            setOutputSampleRateHz(FrameDenoiser.SAMPLE_RATE)
            setSpeed(speed)
            setPitch(1f)
        }
        if (denoise.enabled) {
            list += mixer(1)
            list += sonic
            list += DenoiseAudioProcessor(denoise.strength)
            list += mixer(2)
        } else {
            list += mixer(2)
            list += sonic
        }
        if (enhance) list += EnhanceAudioProcessor()
        list += EnvelopeAudioProcessor(gain, outDurationUs, fadeIn, fadeOut)
        return list
    }

    private fun mixer(outChannels: Int) = ChannelMixingAudioProcessor().apply {
        for (inCh in 1..2) putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(inCh, outChannels))
    }

    fun videoEffects(context: Context, seg: Segment, o: ExportOptions, overlay: OverlayPlan?): List<Effect> {
        val list = ArrayList<Effect>()
        if (seg.speed != 1f) list += SpeedChangeEffect(seg.speed)
        list += LookEffects.forLook(seg.clip.look, seg.clip.face)
        if (o.punchIn && seg.punchIn && seg.clipHasCuts) {
            val k = 1f / o.punchInScale
            list += Crop(-k, k, -k, k)
        }
        list += Presentation.createForWidthAndHeight(o.resolution.width, o.resolution.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        if (overlay != null && !overlay.isEmpty) {
            list += OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(FrameOverlay(context, seg.outputStartUs, overlay)))
        }
        list += FrameDropEffect.createDefaultFrameDropEffect(o.frameRate)
        return list
    }
}

/**
 * Full-frame transparent layer for one segment. Output time is derived from the first frame it
 * sees (each segment gets its own instance), so it does not depend on Media3's timestamp offsets.
 */
private class FrameOverlay(context: Context, private val segOutStartUs: Long, private val plan: OverlayPlan) : BitmapOverlay() {
    private val renderer = TextRenderer(context)
    private val app = context.applicationContext
    private var bitmap: Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    private var canvas = Canvas(bitmap)
    private var firstPts = -1L
    private var blank = false
    private val retrievers = HashMap<Long, MediaMetadataRetriever>()
    private val pipPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    override fun configure(videoSize: Size) {
        bitmap = Bitmap.createBitmap(videoSize.width, videoSize.height, Bitmap.Config.ARGB_8888)
        canvas = Canvas(bitmap)
        blank = false
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (firstPts < 0) firstPts = presentationTimeUs
        val t = segOutStartUs + (presentationTimeUs - firstPts)
        val w = bitmap.width; val h = bitmap.height
        val visible = plan.texts.any { t in it.startUs until it.endUs } ||
            (plan.captionStyleVisible && plan.phrases.any { t >= it.startUs && t < it.endUs + 150_000 }) ||
            plan.pips.any { (o, s) -> t >= s && t < s + o.durationUs }
        if (!visible) {
            if (!blank) { bitmap.eraseColor(Color.TRANSPARENT); blank = true }
            return bitmap
        }
        blank = false
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        for ((o, s) in plan.pips) {
            if (t < s || t >= s + o.durationUs) continue
            val frame = pipFrame(o, o.trimStartUs + (t - s), (w * o.scale).toInt()) ?: continue
            val pw = w * o.scale
            val ph = pw * frame.height / frame.width
            val r = RectF(o.cx * w - pw / 2, o.cy * h - ph / 2, o.cx * w + pw / 2, o.cy * h + ph / 2)
            canvas.drawBitmap(frame, null, r, pipPaint)
            frame.recycle()
        }
        renderer.draw(canvas, w, h, t, plan.texts, plan.phrases, if (plan.captionStyleVisible) plan.timeline.captionStyle else null)
        return bitmap
    }

    private fun pipFrame(o: OverlayItem, sourceUs: Long, targetW: Int): Bitmap? {
        val r = retrievers.getOrPut(o.id) { MediaMetadataRetriever().apply { setDataSource(app, Uri.parse(o.uri)) } }
        return try {
            if (Build.VERSION.SDK_INT >= 27 && o.width > 0 && o.height > 0) {
                val th = (targetW.toLong() * o.height / o.width).toInt().coerceAtLeast(2)
                r.getScaledFrameAtTime(sourceUs, MediaMetadataRetriever.OPTION_CLOSEST, targetW.coerceAtLeast(2), th)
            } else {
                r.getFrameAtTime(sourceUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        } catch (e: Exception) {
            null
        }
    }

    override fun release() {
        super.release()
        retrievers.values.forEach { runCatching { it.release() } }
        retrievers.clear()
    }
}
