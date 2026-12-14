package app.vokadr.editor.text

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import app.vokadr.core.Phrase
import app.vokadr.core.TextAnim
import app.vokadr.core.TextItem
import app.vokadr.core.TextStyle
import app.vokadr.editor.R
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A text placed on the output timeline. */
data class TimedText(val item: TextItem, val startUs: Long, val endUs: Long)

/**
 * Draws texts and subtitles with their animations onto a Canvas. Shared by the live preview and
 * by export, so both look identical. Sizes are relative to the canvas height.
 */
class TextRenderer(context: Context) {

    private val app = context.applicationContext
    private val fonts = HashMap<String, Typeface>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)

    fun typeface(name: String): Typeface = fonts.getOrPut(name) {
        val id = FONTS[name] ?: R.font.montserrat
        runCatching { ResourcesCompat.getFont(app, id) }.getOrNull() ?: Typeface.DEFAULT_BOLD
    }

    /** Draws everything visible at output time [tUs]. */
    fun draw(canvas: Canvas, w: Int, h: Int, tUs: Long, texts: List<TimedText>, phrases: List<Phrase>, captionStyle: TextStyle?) {
        if (captionStyle != null) {
            phrases.firstOrNull { tUs >= it.startUs && tUs < it.endUs + 150_000 }?.let { drawPhrase(canvas, w, h, tUs, it, captionStyle) }
        }
        for (t in texts) if (tUs >= t.startUs && tUs < t.endUs) drawText(canvas, w, h, tUs, t)
    }

    private fun setup(style: TextStyle, h: Int) {
        val tf = typeface(style.font)
        for (p in listOf(fill, stroke)) {
            p.typeface = tf
            p.textSize = style.size * h
            p.setFontVariationSettings(if (style.bold) "'wght' 800" else "'wght' 500")
        }
        fill.color = style.color
        stroke.color = style.strokeColor
        stroke.strokeWidth = style.stroke * style.size * h
        if (style.shadow) fill.setShadowLayer(style.size * h * 0.12f, 0f, style.size * h * 0.06f, 0x80000000.toInt())
        else fill.clearShadowLayer()
        bg.color = style.background
    }

    /** Animation state for an item visible in [start, end) at time t. */
    private class AnimState(val alpha: Float, val scale: Float, val dy: Float, val reveal: Float)

    private fun anim(style: TextStyle, t: Long, start: Long, end: Long, h: Int): AnimState {
        val inP = ((t - start) / 280_000f).coerceIn(0f, 1f)
        val outP = ((end - t) / 220_000f).coerceIn(0f, 1f)
        val fade = min(inP, outP)
        return when (style.anim) {
            TextAnim.NONE, TextAnim.KARAOKE -> AnimState(1f, 1f, 0f, 1f)
            TextAnim.FADE -> AnimState(fade, 1f, 0f, 1f)
            TextAnim.POP, TextAnim.WORD_POP -> AnimState(min(1f, inP * 2f) * outP, popScale(inP), 0f, 1f)
            TextAnim.SLIDE_UP -> AnimState(fade, 1f, (1f - easeOut(inP)) * h * 0.04f, 1f)
            TextAnim.TYPEWRITER -> AnimState(outP, 1f, 0f, ((t - start) / max(1f, (end - start) * 0.6f)).coerceIn(0f, 1f))
            TextAnim.BOUNCE -> AnimState(fade, 1f, -sin((t - start) / 1e6f * 2f * PI.toFloat() * 1.2f).let { if (it > 0) it else it * 0.3f } * h * 0.012f, 1f)
        }
    }

    private fun easeOut(x: Float) = 1f - (1f - x) * (1f - x)
    private fun popScale(p: Float) = if (p < 0.7f) 0.6f + 0.48f * (p / 0.7f) else 1.08f - 0.08f * ((p - 0.7f) / 0.3f)

    private fun drawText(canvas: Canvas, w: Int, h: Int, t: Long, tt: TimedText) {
        val item = tt.item
        val style = item.style
        setup(style, h)
        fill.textSize *= item.scale; stroke.textSize *= item.scale; stroke.strokeWidth *= item.scale
        val a = anim(style, t, tt.startUs, tt.endUs, h)
        var text = if (style.uppercase) item.text.uppercase() else item.text
        if (a.reveal < 1f) text = text.take((text.length * a.reveal).toInt())
        val lines = wrap(text, w * 0.88f)
        val lineH = fill.textSize * 1.18f
        canvas.save()
        canvas.translate(item.x * w, item.y * h + a.dy)
        canvas.rotate(item.rotation)
        canvas.scale(a.scale, a.scale)
        val top = -lineH * lines.size / 2f
        lines.forEachIndexed { i, line ->
            val y = top + lineH * (i + 0.8f)
            val lw = fill.measureText(line)
            drawBg(canvas, -lw / 2, y, lw, a.alpha)
            drawRun(canvas, line, -lw / 2, y, style.color, a.alpha)
        }
        canvas.restore()
    }

    private fun drawPhrase(canvas: Canvas, w: Int, h: Int, t: Long, phrase: Phrase, style: TextStyle) {
        setup(style, h)
        val a = anim(style, t, phrase.startUs, phrase.endUs + 150_000, h)
        val words = phrase.words.map { if (style.uppercase) it.text.uppercase() else it.text }
        val space = fill.measureText(" ")
        // Wrap words into lines.
        val lines = ArrayList<List<Int>>()
        var cur = ArrayList<Int>(); var curW = 0f
        words.forEachIndexed { i, s ->
            val ww = fill.measureText(s)
            if (cur.isNotEmpty() && curW + space + ww > w * 0.86f) { lines += cur; cur = ArrayList(); curW = 0f }
            curW += (if (cur.isEmpty()) 0f else space) + ww
            cur += i
        }
        if (cur.isNotEmpty()) lines += cur
        val lineH = fill.textSize * 1.2f
        canvas.save()
        canvas.translate(w / 2f, style.y * h + a.dy)
        canvas.scale(a.scale, a.scale)
        val top = -lineH * lines.size / 2f
        lines.forEachIndexed { li, idx ->
            val lw = idx.sumOf { fill.measureText(words[it]).toDouble() }.toFloat() + space * (idx.size - 1)
            val y = top + lineH * (li + 0.8f)
            drawBg(canvas, -lw / 2, y, lw, a.alpha)
            var x = -lw / 2
            for (i in idx) {
                val word = phrase.words[i]
                val active = t >= word.startUs && t < word.endUs
                val spoken = t >= word.startUs
                val ww = fill.measureText(words[i])
                when (style.anim) {
                    TextAnim.KARAOKE -> drawRun(canvas, words[i], x, y, if (spoken) style.highlight else style.color, a.alpha)
                    TextAnim.WORD_POP -> if (spoken) {
                        val p = ((t - word.startUs) / 180_000f).coerceIn(0f, 1f)
                        val s = if (active) popScale(p) * 1.06f else 1f
                        canvas.save()
                        canvas.scale(s, s, x + ww / 2, y - fill.textSize * 0.35f)
                        drawRun(canvas, words[i], x, y, if (active) style.highlight else style.color, a.alpha)
                        canvas.restore()
                    }
                    TextAnim.TYPEWRITER -> if (spoken) drawRun(canvas, words[i], x, y, style.color, a.alpha)
                    else -> drawRun(canvas, words[i], x, y, style.color, a.alpha)
                }
                x += ww + space
            }
        }
        canvas.restore()
    }

    private fun drawBg(canvas: Canvas, x: Float, baseline: Float, width: Float, alpha: Float) {
        if (bg.color ushr 24 == 0) return
        val pad = fill.textSize * 0.28f
        val r = RectF(x - pad, baseline - fill.textSize * 0.95f, x + width + pad, baseline + fill.textSize * 0.3f)
        val base = bg.alpha
        bg.alpha = (base * alpha).toInt()
        canvas.drawRoundRect(r, pad, pad, bg)
        bg.alpha = base
    }

    private fun drawRun(canvas: Canvas, s: String, x: Float, y: Float, color: Int, alpha: Float) {
        val al = (255 * alpha.coerceIn(0f, 1f)).toInt()
        if (stroke.strokeWidth > 0.5f) {
            stroke.alpha = al
            canvas.drawText(s, x, y, stroke)
        }
        fill.color = color
        fill.alpha = (((color ushr 24) * alpha.coerceIn(0f, 1f))).toInt()
        canvas.drawText(s, x, y, fill)
    }

    private fun wrap(text: String, maxW: Float): List<String> {
        val out = ArrayList<String>()
        for (para in text.split('\n')) {
            var line = ""
            for (word in para.split(' ')) {
                val cand = if (line.isEmpty()) word else "$line $word"
                if (line.isNotEmpty() && fill.measureText(cand) > maxW) { out += line; line = word } else line = cand
            }
            out += line
        }
        return out
    }

    companion object {
        val FONTS = linkedMapOf(
            "montserrat" to R.font.montserrat,
            "rubik" to R.font.rubik,
            "oswald" to R.font.oswald,
            "russo" to R.font.russo,
            "lobster" to R.font.lobster,
            "caveat" to R.font.caveat,
            "comfortaa" to R.font.comfortaa,
        )
    }
}
