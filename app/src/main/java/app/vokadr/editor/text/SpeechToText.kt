package app.vokadr.editor.text

import android.content.Context
import android.net.Uri
import app.vokadr.core.AudioMath
import app.vokadr.core.Clip
import app.vokadr.core.Word
import app.vokadr.editor.audio.AudioDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * On-device speech recognition with Vosk (Apache 2.0). The language model (~40–45 MB) is
 * downloaded once from alphacephei.com and kept in app storage.
 */
object SpeechToText {

    enum class Lang(val code: String, val url: String, val dir: String) {
        RU("ru", "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip", "vosk-model-small-ru-0.22"),
        EN("en", "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip", "vosk-model-small-en-us-0.15"),
    }

    private fun modelDir(context: Context, lang: Lang) = File(context.filesDir, "vosk/${lang.dir}")

    fun isModelReady(context: Context, lang: Lang) = File(modelDir(context, lang), "conf").exists() || File(modelDir(context, lang), "am").exists()

    /** Downloads and unpacks the model; [onProgress] gets 0..1. */
    suspend fun ensureModel(context: Context, lang: Lang, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (isModelReady(context, lang)) return@withContext
        val root = File(context.filesDir, "vosk").apply { mkdirs() }
        val tmp = File(root, "${lang.dir}.part")
        val conn = URL(lang.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 30_000
        try {
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: 45_000_000L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        onProgress((read.toFloat() / total * 0.9f).coerceAtMost(0.9f))
                    }
                }
            }
            ZipInputStream(tmp.inputStream().buffered()).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val e = zip.nextEntry ?: break
                    val target = File(root, e.name).canonicalFile
                    require(target.path.startsWith(root.canonicalPath)) { "Bad zip entry" }
                    if (e.isDirectory) target.mkdirs() else {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
            onProgress(1f)
        } finally {
            conn.disconnect()
            tmp.delete()
        }
    }

    /** Recognizes the trimmed part of [clip]; returns words in the clip's source time. */
    suspend fun transcribe(context: Context, clip: Clip, lang: Lang, onProgress: (Float) -> Unit): List<Word> =
        withContext(Dispatchers.Default) {
            val model = Model(modelDir(context, lang).absolutePath)
            val rec = Recognizer(model, 16_000f)
            rec.setWords(true)
            val words = ArrayList<Word>()
            var originUs = -1L
            fun collect(json: String) {
                val arr = JSONObject(json).optJSONArray("result") ?: return
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    words += Word(
                        originUs + (o.getDouble("start") * 1e6).toLong(),
                        originUs + (o.getDouble("end") * 1e6).toLong(),
                        o.getString("word"),
                    )
                }
            }
            try {
                AudioDecoder.decode(context, Uri.parse(clip.uri), clip.trimStartUs, clip.trimEndUs) { mono, rate, pts ->
                    if (originUs < 0) originUs = pts
                    val pcm = AudioMath.floatToPcm16(AudioMath.resample(mono, rate, 16_000))
                    if (rec.acceptWaveForm(pcm, pcm.size)) collect(rec.result)
                    onProgress(((pts - clip.trimStartUs).toFloat() / clip.trimmedDurationUs).coerceIn(0f, 1f))
                }
                collect(rec.finalResult)
            } finally {
                rec.close()
                model.close()
            }
            words
        }
}
