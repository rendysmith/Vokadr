package app.vokadr.core

/** Set operations over lists of [TimeRange]s. All functions return sorted, non-overlapping lists. */
object RangeMath {

    /** Sorts and merges overlapping or touching ranges (gaps ≤ [toleranceUs] are merged too). */
    fun merge(ranges: List<TimeRange>, toleranceUs: Long = 0): List<TimeRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.filter { it.durationUs > 0 }.sortedBy { it.startUs }
        val out = ArrayList<TimeRange>(sorted.size)
        for (r in sorted) {
            val last = out.lastOrNull()
            if (last != null && r.startUs <= last.endUs + toleranceUs) {
                out[out.lastIndex] = TimeRange(last.startUs, maxOf(last.endUs, r.endUs))
            } else {
                out += r
            }
        }
        return out
    }

    /** Returns [base] minus every range in [holes]. */
    fun subtract(base: TimeRange, holes: List<TimeRange>): List<TimeRange> {
        val out = ArrayList<TimeRange>()
        var cursor = base.startUs
        for (h in merge(holes)) {
            if (h.endUs <= cursor) continue
            if (h.startUs >= base.endUs) break
            if (h.startUs > cursor) out += TimeRange(cursor, h.startUs)
            cursor = maxOf(cursor, h.endUs)
        }
        if (cursor < base.endUs) out += TimeRange(cursor, base.endUs)
        return out
    }

    /** Clips every range to [bounds], dropping ranges that fall outside. */
    fun clamp(ranges: List<TimeRange>, bounds: TimeRange): List<TimeRange> =
        ranges.mapNotNull {
            val s = maxOf(it.startUs, bounds.startUs)
            val e = minOf(it.endUs, bounds.endUs)
            if (e > s) TimeRange(s, e) else null
        }

    /** Removes kept segments shorter than [minUs] by turning them into gaps. */
    fun dropShort(ranges: List<TimeRange>, minUs: Long): List<TimeRange> = ranges.filter { it.durationUs >= minUs }

    fun totalDuration(ranges: List<TimeRange>): Long = ranges.sumOf { it.durationUs }
}
