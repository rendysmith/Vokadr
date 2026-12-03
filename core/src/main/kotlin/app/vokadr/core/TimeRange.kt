package app.vokadr.core

/** Half-open time interval [startUs, endUs) in microseconds. */
data class TimeRange(val startUs: Long, val endUs: Long) {
    init {
        require(endUs >= startUs) { "endUs ($endUs) < startUs ($startUs)" }
    }

    val durationUs: Long get() = endUs - startUs
    fun overlaps(o: TimeRange) = startUs < o.endUs && o.startUs < endUs
    operator fun contains(us: Long) = us in startUs until endUs
}
