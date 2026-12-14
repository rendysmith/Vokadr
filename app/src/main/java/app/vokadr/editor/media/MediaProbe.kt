package app.vokadr.editor.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class VideoInfo(val durationUs: Long, val width: Int, val height: Int)

object MediaProbe {
    suspend fun info(context: Context, uri: Uri): VideoInfo? = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return@withContext null
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            VideoInfo(dur * 1000, w, h)
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    /** Duration of any media (audio or video) in µs. */
    suspend fun duration(context: Context, uri: Uri): Long? = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.times(1000)
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull()

    /** A few small frames spread over [startUs, endUs) for the timeline strip. */
    suspend fun thumbnails(context: Context, uri: Uri, startUs: Long, endUs: Long, count: Int, heightPx: Int): List<Bitmap> =
        withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            val out = ArrayList<Bitmap>()
            try {
                r.setDataSource(context, uri)
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    val t = startUs + (endUs - startUs) * i / count
                    val bmp = r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    val w = (bmp.width * heightPx / bmp.height.toFloat()).toInt().coerceAtLeast(1)
                    out += Bitmap.createScaledBitmap(bmp, w, heightPx, true).also { if (it !== bmp) bmp.recycle() }
                }
            } catch (_: Exception) {
            } finally {
                r.release()
            }
            out
        }
}
