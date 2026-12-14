package app.vokadr.core

import kotlinx.serialization.Serializable

/**
 * Visual settings of a clip: colour filter preset, manual adjustments and face beauty.
 * All values are 0 = off, typical range -1..1 (adjust) or 0..1 (beauty, intensity).
 */
@Serializable
data class Look(
    val filter: String? = null,
    val intensity: Float = 0.8f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val vignette: Float = 0f,
    val sharpen: Float = 0f,
    val smooth: Float = 0f,
    val glow: Float = 0f,
    val lift: Float = 0f,
    val younger: Float = 0f,
    val bright: Float = 0f,
) {
    val hasGrade: Boolean get() = filter != null || listOf(brightness, contrast, saturation, warmth, tint, fade, vignette, sharpen).any { it != 0f }
    val hasBeauty: Boolean get() = listOf(smooth, glow, lift, younger, bright).any { it > 0f }
}

/** Final numbers fed to the colour shader. */
data class GradeParams(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val vignette: Float = 0f,
    val sharpen: Float = 0f,
    val shadowTint: FloatArray = floatArrayOf(0f, 0f, 0f),
    val highlightTint: FloatArray = floatArrayOf(0f, 0f, 0f),
    val mono: Float = 0f,
)

/** Built-in colour filters (original parameter sets, no third-party LUTs). */
object Filters {
    data class Preset(val id: String, val p: GradeParams)

    val PRESETS = listOf(
        Preset("warm", GradeParams(temperature = 0.35f, saturation = 1.08f, brightness = 0.02f)),
        Preset("cool", GradeParams(temperature = -0.35f, tint = 0.05f, saturation = 0.95f)),
        Preset("cinema", GradeParams(contrast = 1.12f, saturation = 0.9f, shadowTint = floatArrayOf(-0.04f, 0.03f, 0.08f), highlightTint = floatArrayOf(0.08f, 0.03f, -0.05f), vignette = 0.35f)),
        Preset("vivid", GradeParams(contrast = 1.1f, saturation = 1.35f, brightness = 0.02f)),
        Preset("pastel", GradeParams(fade = 0.25f, saturation = 0.8f, brightness = 0.04f, contrast = 0.92f)),
        Preset("retro", GradeParams(temperature = 0.25f, fade = 0.18f, saturation = 0.78f, shadowTint = floatArrayOf(0.05f, 0.02f, -0.03f), vignette = 0.4f)),
        Preset("sunset", GradeParams(temperature = 0.5f, tint = 0.08f, saturation = 1.15f, highlightTint = floatArrayOf(0.1f, 0.02f, -0.06f))),
        Preset("moody", GradeParams(brightness = -0.05f, contrast = 1.15f, saturation = 0.75f, shadowTint = floatArrayOf(0f, 0.02f, 0.06f), vignette = 0.5f)),
        Preset("portrait", GradeParams(temperature = 0.12f, saturation = 1.04f, brightness = 0.04f, contrast = 0.96f, highlightTint = floatArrayOf(0.04f, 0.02f, 0f))),
        Preset("film", GradeParams(contrast = 1.06f, fade = 0.12f, saturation = 0.88f, shadowTint = floatArrayOf(0f, 0.04f, 0.03f), highlightTint = floatArrayOf(0.05f, 0.03f, -0.02f))),
        Preset("mono", GradeParams(mono = 1f, contrast = 1.1f)),
        Preset("noir", GradeParams(mono = 1f, contrast = 1.35f, brightness = -0.04f, vignette = 0.55f)),
    )

    fun preset(id: String?) = PRESETS.firstOrNull { it.id == id }?.p

    /** Blends the preset by intensity and adds manual adjustments. */
    fun resolve(look: Look): GradeParams {
        val base = preset(look.filter) ?: GradeParams()
        val k = if (look.filter == null) 0f else look.intensity.coerceIn(0f, 1f)
        fun mix(neutral: Float, v: Float) = neutral + (v - neutral) * k
        fun mixArr(a: FloatArray) = FloatArray(3) { a[it] * k }
        return GradeParams(
            brightness = mix(0f, base.brightness) + look.brightness * 0.25f,
            contrast = mix(1f, base.contrast) * (1f + look.contrast * 0.5f),
            saturation = mix(1f, base.saturation) * (1f + look.saturation),
            temperature = mix(0f, base.temperature) + look.warmth * 0.6f,
            tint = mix(0f, base.tint) + look.tint * 0.4f,
            fade = (mix(0f, base.fade) + look.fade * 0.4f).coerceIn(0f, 0.6f),
            vignette = (mix(0f, base.vignette) + look.vignette).coerceIn(0f, 1f),
            sharpen = look.sharpen.coerceIn(0f, 1f),
            shadowTint = mixArr(base.shadowTint),
            highlightTint = mixArr(base.highlightTint),
            mono = mix(0f, base.mono),
        )
    }
}
