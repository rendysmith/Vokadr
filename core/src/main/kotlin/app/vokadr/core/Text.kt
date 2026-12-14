package app.vokadr.core

import kotlinx.serialization.Serializable

enum class TextAnim { NONE, FADE, POP, SLIDE_UP, TYPEWRITER, BOUNCE, KARAOKE, WORD_POP }

/** Look of a text or subtitle. Colors are ARGB ints; size is a fraction of the frame height. */
@Serializable
data class TextStyle(
    val font: String = "montserrat",
    val size: Float = 0.045f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val strokeColor: Int = 0xFF000000.toInt(),
    val stroke: Float = 0.12f,
    val background: Int = 0x00000000,
    val highlight: Int = 0xFFFFD54A.toInt(),
    val bold: Boolean = true,
    val uppercase: Boolean = false,
    val shadow: Boolean = true,
    val anim: TextAnim = TextAnim.POP,
    /** Vertical centre for subtitles / default for new texts, 0..1. */
    val y: Float = 0.72f,
) {
    companion object {
        val CAPTION_DEFAULT = TextStyle(anim = TextAnim.KARAOKE, size = 0.042f)

        /** Ready-made styles for the subtitle/text style picker. */
        val PRESETS: List<Pair<String, TextStyle>> = listOf(
            "classic" to TextStyle(anim = TextAnim.FADE, stroke = 0.1f, highlight = 0xFFFFFFFF.toInt()),
            "karaoke" to CAPTION_DEFAULT,
            "bold_pop" to TextStyle(font = "russo", uppercase = true, anim = TextAnim.WORD_POP, highlight = 0xFF4FD1B0.toInt(), size = 0.05f),
            "box" to TextStyle(font = "rubik", stroke = 0f, background = 0xCC111619.toInt(), anim = TextAnim.SLIDE_UP, shadow = false),
            "neon" to TextStyle(font = "oswald", color = 0xFF4FD1B0.toInt(), strokeColor = 0xFF0B3D33.toInt(), anim = TextAnim.BOUNCE, uppercase = true),
            "coral" to TextStyle(font = "montserrat", color = 0xFFFF6B4A.toInt(), strokeColor = 0xFFFFFFFF.toInt(), stroke = 0.14f, anim = TextAnim.POP),
            "hand" to TextStyle(font = "caveat", size = 0.06f, bold = false, stroke = 0.06f, anim = TextAnim.TYPEWRITER),
            "retro" to TextStyle(font = "lobster", size = 0.055f, color = 0xFFF4E9DA.toInt(), strokeColor = 0xFF7A2E1F.toInt(), anim = TextAnim.FADE),
            "soft" to TextStyle(font = "comfortaa", stroke = 0f, background = 0xB3FFFFFF.toInt(), color = 0xFF111619.toInt(), anim = TextAnim.POP, shadow = false),
        )
    }
}

/** A free text placed on the video. Times are in display time; position is the centre, 0..1. */
@Serializable
data class TextItem(
    val id: Long,
    val text: String,
    val startUs: Long,
    val durationUs: Long = 3_000_000,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val style: TextStyle = TextStyle(),
)

/** A subtitle line made of consecutive words (output time). */
data class Phrase(val words: List<Word>) {
    val startUs get() = words.first().startUs
    val endUs get() = words.last().endUs
    val text get() = words.joinToString(" ") { it.text }
}

object Captions {
    /** Groups words into short lines suited for vertical video. */
    fun group(words: List<Word>, maxWords: Int = 4, maxGapUs: Long = 600_000, maxDurUs: Long = 2_500_000, maxChars: Int = 26): List<Phrase> {
        val out = ArrayList<Phrase>()
        var cur = ArrayList<Word>()
        for (w in words.sortedBy { it.startUs }) {
            val last = cur.lastOrNull()
            val chars = cur.sumOf { it.text.length + 1 } + w.text.length
            val breakHere = last != null && (
                cur.size >= maxWords || w.startUs - last.endUs > maxGapUs ||
                    w.endUs - cur.first().startUs > maxDurUs || chars > maxChars ||
                    last.text.endsWith(".") || last.text.endsWith("?") || last.text.endsWith("!")
                )
            if (breakHere) { out += Phrase(cur); cur = ArrayList() }
            cur += w
        }
        if (cur.isNotEmpty()) out += Phrase(cur)
        return out
    }

    /** Replaces the words of a phrase by [newText], spreading the new words evenly over its time. */
    fun retime(start: Long, end: Long, newText: String): List<Word> {
        val tokens = newText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val step = (end - start) / tokens.size
        return tokens.mapIndexed { i, t -> Word(start + step * i, start + step * (i + 1), t) }
    }
}
