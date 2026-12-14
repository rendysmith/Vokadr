package app.vokadr.core

import kotlinx.serialization.Serializable

/** A removed pause inside a clip, in source microseconds. The user can restore it. */
@Serializable
data class Cut(val range: TimeRange, val restored: Boolean = false)

@Serializable
data class DenoiseSettings(val enabled: Boolean = false, val strength: Float = 0.8f)

/** Recognized word, in source microseconds of the clip it belongs to. */
@Serializable
data class Word(val startUs: Long, val endUs: Long, val text: String)

/** Normalized face box (0..1 of the frame), used by the lift/slim effect. */
@Serializable
data class FaceBox(val cx: Float, val cy: Float, val w: Float, val h: Float)

/**
 * One video on the main track. All times are in the source file's microseconds.
 * The visible part is [trimStartUs, trimEndUs); non-restored [cuts] are skipped inside it.
 */
@Serializable
data class Clip(
    val id: Long,
    val uri: String,
    val sourceDurationUs: Long,
    val trimStartUs: Long = 0,
    val trimEndUs: Long = sourceDurationUs,
    val volume: Float = 1f,
    val speed: Float = 1f,
    /** Optional variable speed; when set it replaces [speed]. */
    val curve: SpeedCurve? = null,
    val denoise: DenoiseSettings = DenoiseSettings(),
    /** Voice enhancement (EQ + compressor) applied after denoising. */
    val enhance: Boolean = false,
    val cuts: List<Cut> = emptyList(),
    val width: Int = 0,
    val height: Int = 0,
    val look: Look = Look(),
    val face: FaceBox? = null,
    val words: List<Word> = emptyList(),
) {
    val trimRange: TimeRange get() = TimeRange(trimStartUs, trimEndUs)
    val trimmedDurationUs: Long get() = trimEndUs - trimStartUs

    /** Source ranges that actually play, in order. */
    fun keptRanges(minSegmentUs: Long = 40_000): List<TimeRange> {
        val active = cuts.filter { !it.restored }.map { it.range }
        val kept = RangeMath.subtract(trimRange, active)
        return if (active.isEmpty()) kept else RangeMath.dropShort(kept, minSegmentUs)
    }

    /** The trim range divided into constant-speed slices (one slice without a curve). */
    fun speedSlices(): List<Pair<TimeRange, Float>> {
        val c = curve ?: return listOf(trimRange to speed)
        val n = SpeedCurve.SLICES
        return (0 until n).map { i ->
            val s = trimStartUs + trimmedDurationUs * i / n
            val e = trimStartUs + trimmedDurationUs * (i + 1) / n
            TimeRange(s, e) to c.at((i + 0.5f) / n)
        }.filter { it.first.durationUs > 0 }
    }

    /** Length on the editing timeline: the trimmed part (cuts still visible), scaled by speed. */
    val displayDurationUs: Long get() = speedSlices().sumOf { (r, v) -> (r.durationUs / v).toLong() }

    /** Duration on the output timeline (after cuts and speed). */
    val outputDurationUs: Long get() = pieces().sumOf { (r, v) -> (r.durationUs / v).toLong() }

    /** Kept ranges split at speed-slice boundaries, each with its speed. */
    fun pieces(): List<Pair<TimeRange, Float>> {
        val kept = keptRanges()
        val out = ArrayList<Pair<TimeRange, Float>>()
        for ((slice, v) in speedSlices()) {
            for (r in RangeMath.clamp(kept, slice)) out += r to v
        }
        return out
    }

    /** Source time -> display offset within this clip. */
    fun sourceToLocalDisplay(sourceUs: Long): Long {
        var acc = 0L
        for ((r, v) in speedSlices()) {
            if (sourceUs < r.endUs) return acc + ((sourceUs - r.startUs).coerceAtLeast(0) / v).toLong()
            acc += (r.durationUs / v).toLong()
        }
        return acc
    }

    /** Display offset within this clip -> source time. */
    fun localDisplayToSource(localUs: Long): Long {
        var acc = 0L
        for ((r, v) in speedSlices()) {
            val d = (r.durationUs / v).toLong()
            if (localUs < acc + d) return r.startUs + ((localUs - acc) * v).toLong()
            acc += d
        }
        return trimEndUs
    }

    fun avgSpeed(): Float = if (curve == null) speed else trimmedDurationUs.toFloat() / displayDurationUs.coerceAtLeast(1)
}

/** A music / voice-over item on its own audio track. Positioned in display time. */
@Serializable
data class AudioItem(
    val id: Long,
    val uri: String,
    val name: String,
    val sourceDurationUs: Long,
    val startUs: Long,
    val trimStartUs: Long = 0,
    val trimEndUs: Long = sourceDurationUs,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val denoise: DenoiseSettings = DenoiseSettings(),
    val enhance: Boolean = false,
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0,
) {
    val durationUs: Long get() = trimEndUs - trimStartUs
}

/** Picture-in-picture video on an overlay track. Positioned in display time. */
@Serializable
data class OverlayItem(
    val id: Long,
    val uri: String,
    val sourceDurationUs: Long,
    val startUs: Long,
    val trimStartUs: Long = 0,
    val trimEndUs: Long = sourceDurationUs,
    /** Centre of the overlay, 0..1 of the output frame. */
    val cx: Float = 0.7f,
    val cy: Float = 0.3f,
    /** Width as a fraction of the output frame width. */
    val scale: Float = 0.45f,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val look: Look = Look(),
) {
    val durationUs: Long get() = trimEndUs - trimStartUs
}

/** Immutable project content with editing operations. */
@Serializable
data class Timeline(
    val clips: List<Clip> = emptyList(),
    /** Volume and mute of the whole main video track. */
    val mainVolume: Float = 1f,
    val mainMuted: Boolean = false,
    val audio: List<AudioItem> = emptyList(),
    val overlays: List<OverlayItem> = emptyList(),
    val texts: List<TextItem> = emptyList(),
    val captionStyle: TextStyle = TextStyle.CAPTION_DEFAULT,
    val captionsVisible: Boolean = true,
) {

    val outputDurationUs: Long get() = clips.sumOf { it.outputDurationUs }

    fun indexOf(id: Long) = clips.indexOfFirst { it.id == id }

    fun update(id: Long, f: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) f(it) else it })

    fun add(newClips: List<Clip>) = copy(clips = clips + newClips)

    fun delete(id: Long) = copy(clips = clips.filterNot { it.id == id })

    /** Inserts a copy of a clip right after it. */
    fun duplicate(id: Long, newId: Long): Timeline {
        val i = indexOf(id)
        if (i < 0) return this
        val list = clips.toMutableList()
        list.add(i + 1, clips[i].copy(id = newId))
        return copy(clips = list)
    }

    /** Moves a clip by [delta] positions (negative = left). */
    fun move(id: Long, delta: Int): Timeline {
        val i = indexOf(id)
        if (i < 0) return this
        val j = (i + delta).coerceIn(0, clips.lastIndex)
        if (i == j) return this
        val list = clips.toMutableList()
        val c = list.removeAt(i)
        list.add(j, c)
        return copy(clips = list)
    }

    /** Sets trim bounds, keeping at least [minUs] of material. Cuts outside the trim are dropped. */
    fun trim(id: Long, startUs: Long, endUs: Long, minUs: Long = 100_000) = update(id) { c ->
        val s = startUs.coerceIn(0, c.sourceDurationUs - minUs)
        val e = endUs.coerceIn(s + minUs, c.sourceDurationUs)
        c.copy(trimStartUs = s, trimEndUs = e, cuts = c.cuts.filter { it.range.overlaps(TimeRange(s, e)) })
    }

    /** Splits a clip at a source time; the right part gets [newId]. */
    fun split(id: Long, atSourceUs: Long, newId: Long, minUs: Long = 100_000): Timeline {
        val i = indexOf(id)
        if (i < 0) return this
        val c = clips[i]
        if (atSourceUs - c.trimStartUs < minUs || c.trimEndUs - atSourceUs < minUs) return this
        val left = c.copy(trimEndUs = atSourceUs, cuts = clipCuts(c.cuts, c.trimStartUs, atSourceUs), curve = null, speed = c.avgSpeed())
        val right = c.copy(id = newId, trimStartUs = atSourceUs, cuts = clipCuts(c.cuts, atSourceUs, c.trimEndUs), curve = null, speed = c.avgSpeed())
        val list = clips.toMutableList()
        list[i] = left
        list.add(i + 1, right)
        return copy(clips = list)
    }

    private fun clipCuts(cuts: List<Cut>, s: Long, e: Long) = cuts.mapNotNull { cut ->
        val r = RangeMath.clamp(listOf(cut.range), TimeRange(s, e)).firstOrNull()
        r?.let { cut.copy(range = it) }
    }

    /** Maps an output-timeline position to (clip index, source time). */
    fun locate(outputUs: Long): Pair<Int, Long>? {
        for (s in segments()) {
            if (outputUs < s.outputStartUs + s.outputDurationUs) {
                return s.clipIndex to (s.range.startUs + ((outputUs - s.outputStartUs).coerceAtLeast(0) * s.speed).toLong())
            }
        }
        val last = clips.lastOrNull() ?: return null
        return clips.lastIndex to last.trimEndUs
    }

    // ---- Display coordinates: clips laid end to end, cuts still visible, speed applied. ----

    val displayDurationUs: Long get() = clips.sumOf { it.displayDurationUs }

    fun displayStartOf(index: Int): Long = clips.take(index).sumOf { it.displayDurationUs }

    /** Display time -> (clip index, source time). */
    fun displayToSource(displayUs: Long): Pair<Int, Long>? {
        if (clips.isEmpty()) return null
        var acc = 0L
        for ((i, c) in clips.withIndex()) {
            val d = c.displayDurationUs
            if (displayUs < acc + d || i == clips.lastIndex) {
                val local = (displayUs - acc).coerceIn(0, d)
                return i to c.localDisplayToSource(local).coerceAtMost(c.trimEndUs)
            }
            acc += d
        }
        return null
    }

    fun sourceToDisplay(index: Int, sourceUs: Long): Long {
        val c = clips.getOrNull(index) ?: return 0
        return displayStartOf(index) + c.sourceToLocalDisplay(sourceUs)
    }

    /** Display time -> output time (time in the rendered video, where cuts are gone). */
    fun displayToOutput(displayUs: Long): Long {
        val (idx, src) = displayToSource(displayUs) ?: return 0
        val segs = segments()
        val inClip = segs.filter { it.clipIndex == idx }
        val s = inClip.firstOrNull { src < it.range.endUs }
            ?: return segs.firstOrNull { it.clipIndex > idx }?.outputStartUs ?: outputDurationUs
        if (src <= s.range.startUs) return s.outputStartUs
        return s.outputStartUs + ((src - s.range.startUs) / s.speed).toLong()
    }

    /** Every playable segment in order; [Segment.ordinal] counts segments across the timeline. */
    fun segments(): List<Segment> {
        val out = ArrayList<Segment>()
        var outStart = 0L
        clips.forEachIndexed { i, c ->
            val hasCuts = c.cuts.any { !it.restored }
            var keptIndex = 0
            var prevEnd = -1L
            for ((r, v) in c.pieces()) {
                // Pieces that continue the previous one (a speed slice boundary) keep its parity.
                if (prevEnd >= 0 && r.startUs != prevEnd) keptIndex++
                prevEnd = r.endUs
                val seg = Segment(i, c, r, out.size, v, outStart, cutIndex = keptIndex, clipHasCuts = hasCuts)
                out += seg
                outStart += seg.outputDurationUs
            }
        }
        return out
    }

    // ---- Secondary tracks ----

    fun updateAudio(id: Long, f: (AudioItem) -> AudioItem) = copy(audio = audio.map { if (it.id == id) f(it) else it })
    fun updateOverlay(id: Long, f: (OverlayItem) -> OverlayItem) = copy(overlays = overlays.map { if (it.id == id) f(it) else it })
    fun updateText(id: Long, f: (TextItem) -> TextItem) = copy(texts = texts.map { if (it.id == id) f(it) else it })

    /** All recognized words of the main track mapped to output time (words inside cuts are dropped). */
    fun outputWords(): List<Word> {
        val out = ArrayList<Word>()
        for (s in segments()) {
            for (w in s.clip.words) {
                if (w.startUs >= s.range.endUs || w.endUs <= s.range.startUs) continue
                if (w.startUs < s.range.startUs) continue // starts in a previous piece
                val a = s.outputStartUs + ((w.startUs - s.range.startUs) / s.speed).toLong()
                val b = s.outputStartUs + ((minOf(w.endUs, s.range.endUs) - s.range.startUs) / s.speed).toLong()
                out += Word(a, maxOf(b, a + 1), w.text)
            }
        }
        return out
    }
}

/** A continuous piece of a clip that will be played/exported at a constant [speed]. */
data class Segment(
    val clipIndex: Int,
    val clip: Clip,
    val range: TimeRange,
    val ordinal: Int,
    val speed: Float = clip.speed,
    val outputStartUs: Long = 0,
    /** Index of the kept (between-cuts) part inside the clip; speed slices share it. */
    val cutIndex: Int = ordinal,
    val clipHasCuts: Boolean = false,
) {
    val outputDurationUs: Long get() = (range.durationUs / speed).toLong()
    /** Punch-in zoom is applied to every second piece between jump cuts. */
    val punchIn: Boolean get() = cutIndex % 2 == 1
}
