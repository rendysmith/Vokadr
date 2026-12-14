package app.vokadr.core

import kotlinx.serialization.Serializable

/** A point on a speed curve: [x] is the position in the clip (0..1), [speed] the multiplier. */
@Serializable
data class CurvePoint(val x: Float, val speed: Float)

/** Variable speed over a clip, linear between points. [preset] names a built-in shape (or "custom"). */
@Serializable
data class SpeedCurve(val points: List<CurvePoint>, val preset: String = "custom") {

    fun at(x: Float): Float {
        val p = points.sortedBy { it.x }
        if (p.isEmpty()) return 1f
        if (x <= p.first().x) return p.first().speed.clampSpeed()
        for (i in 0 until p.lastIndex) {
            val a = p[i]; val b = p[i + 1]
            if (x <= b.x) {
                val t = if (b.x > a.x) (x - a.x) / (b.x - a.x) else 0f
                return (a.speed + (b.speed - a.speed) * t).clampSpeed()
            }
        }
        return p.last().speed.clampSpeed()
    }

    companion object {
        /** Number of constant-speed slices a curved clip is rendered as. */
        const val SLICES = 24
        const val MIN = 0.1f
        const val MAX = 10f

        private fun Float.clampSpeed() = coerceIn(MIN, MAX)
        private fun of(id: String, vararg pts: Pair<Float, Float>) = SpeedCurve(pts.map { CurvePoint(it.first, it.second) }, id)

        /** Built-in shapes. Names are shown through string resources "curve_<id>". */
        val PRESETS: List<SpeedCurve> = listOf(
            of("ramp_up", 0f to 0.5f, 1f to 2.5f),
            of("ramp_down", 0f to 2.5f, 1f to 0.5f),
            of("hero", 0f to 1.8f, 0.35f to 1.8f, 0.5f to 0.3f, 0.65f to 1.8f, 1f to 1.8f),
            of("bullet", 0f to 2.5f, 0.42f to 0.25f, 0.58f to 0.25f, 1f to 2.5f),
            of("montage", 0f to 2f, 0.25f to 0.6f, 0.5f to 2f, 0.75f to 0.6f, 1f to 2f),
            of("flash_in", 0f to 5f, 0.3f to 1f, 1f to 1f),
            of("flash_out", 0f to 1f, 0.7f to 1f, 1f to 5f),
            of("pulse", 0f to 1f, 0.2f to 3f, 0.4f to 1f, 0.6f to 3f, 0.8f to 1f, 1f to 3f),
        )

        fun custom() = of("custom", 0f to 1f, 0.25f to 1f, 0.5f to 1f, 0.75f to 1f, 1f to 1f)
    }
}
