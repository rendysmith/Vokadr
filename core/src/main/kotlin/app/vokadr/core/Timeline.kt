package app.vokadr.core

/** A removed pause inside a clip, in source microseconds. The user can restore it. */
data class Cut(val range: TimeRange, val restored: Boolean = false)

data class DenoiseSettings(val enabled: Boolean = false, val strength: Float = 0.8f)

/**
 * One video on the timeline. All times are in the source file's microseconds.
 * The visible part is [trimStartUs, trimEndUs); non-restored [cuts] are skipped inside it.
 */
data class Clip(
    val id: Long,
    val uri: String,
    val sourceDurationUs: Long,
    val trimStartUs: Long = 0,
    val trimEndUs: Long = sourceDurationUs,
    val volume: Float = 1f,
    val speed: Float = 1f,
    val denoise: DenoiseSettings = DenoiseSettings(),
    val cuts: List<Cut> = emptyList(),
    val width: Int = 0,
    val height: Int = 0,
) {
    val trimRange: TimeRange get() = TimeRange(trimStartUs, trimEndUs)
    val trimmedDurationUs: Long get() = trimEndUs - trimStartUs

    /** Source ranges that actually play, in order. */
    fun keptRanges(minSegmentUs: Long = 40_000): List<TimeRange> {
        val active = cuts.filter { !it.restored }.map { it.range }
        val kept = RangeMath.subtract(trimRange, active)
        return if (active.isEmpty()) kept else RangeMath.dropShort(kept, minSegmentUs)
    }

    /** Length on the editing timeline: the trimmed part (cuts still visible), scaled by speed. */
    val displayDurationUs: Long get() = (trimmedDurationUs / speed).toLong()

    /** Duration on the output timeline (after cuts and speed). */
    val outputDurationUs: Long get() = (RangeMath.totalDuration(keptRanges()) / speed).toLong()
}

/** Immutable list of clips with editing operations. */
data class Timeline(val clips: List<Clip> = emptyList()) {

    val outputDurationUs: Long get() = clips.sumOf { it.outputDurationUs }

    fun indexOf(id: Long) = clips.indexOfFirst { it.id == id }

    fun update(id: Long, f: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) f(it) else it })

    fun add(newClips: List<Clip>) = copy(clips = clips + newClips)

    fun delete(id: Long) = copy(clips = clips.filterNot { it.id == id })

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
        val left = c.copy(trimEndUs = atSourceUs, cuts = clipCuts(c.cuts, c.trimStartUs, atSourceUs))
        val right = c.copy(id = newId, trimStartUs = atSourceUs, cuts = clipCuts(c.cuts, atSourceUs, c.trimEndUs))
        val list = clips.toMutableList()
        list[i] = left
        list.add(i + 1, right)
        return copy(clips = list)
    }

    private fun clipCuts(cuts: List<Cut>, s: Long, e: Long) = cuts.mapNotNull { cut ->
        val r = RangeMath.clamp(listOf(cut.range), TimeRange(s, e)).firstOrNull()
        r?.let { cut.copy(range = it) }
    }

    /**
     * Maps an output-timeline position to (clip index, source time).
     * Returns null when the timeline is empty.
     */
    fun locate(outputUs: Long): Pair<Int, Long>? {
        var acc = 0L
        for ((i, c) in clips.withIndex()) {
            for (r in c.keptRanges()) {
                val d = (r.durationUs / c.speed).toLong()
                if (outputUs < acc + d) return i to (r.startUs + ((outputUs - acc) * c.speed).toLong())
                acc += d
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
                return i to (c.trimStartUs + (local * c.speed).toLong()).coerceAtMost(c.trimEndUs)
            }
            acc += d
        }
        return null
    }

    fun sourceToDisplay(index: Int, sourceUs: Long): Long {
        val c = clips.getOrNull(index) ?: return 0
        return displayStartOf(index) + ((sourceUs - c.trimStartUs) / c.speed).toLong()
    }

    /** Every playable segment in order; [ordinal] counts segments across the whole timeline. */
    fun segments(): List<Segment> {
        val out = ArrayList<Segment>()
        clips.forEachIndexed { i, c ->
            for (r in c.keptRanges()) out += Segment(i, c, r, out.size)
        }
        return out
    }
}

/** A continuous piece of a clip that will be played/exported. */
data class Segment(val clipIndex: Int, val clip: Clip, val range: TimeRange, val ordinal: Int) {
    val outputDurationUs: Long get() = (range.durationUs / clip.speed).toLong()
    /** Punch-in zoom is applied to every second segment of a clip that has cuts. */
    val punchIn: Boolean get() = ordinal % 2 == 1
}
