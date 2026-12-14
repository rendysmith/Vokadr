package app.vokadr.editor.effects

import android.content.Context
import android.net.Uri
import app.vokadr.core.FaceBox
import app.vokadr.editor.media.MediaProbe
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Finds where the face is in a clip (median over a few frames) with ML Kit, on device.
 * Used to centre the lift/slim effect; talking-head videos keep the face roughly in place.
 */
object FaceFinder {
    suspend fun find(context: Context, uri: Uri, startUs: Long, endUs: Long): FaceBox? {
        val frames = MediaProbe.thumbnails(context, uri, startUs, endUs, count = 6, heightPx = 480)
        if (frames.isEmpty()) return null
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).build()
        )
        try {
            val boxes = frames.mapNotNull { bmp ->
                val faces = suspendCancellableCoroutine { cont ->
                    detector.process(InputImage.fromBitmap(bmp, 0))
                        .addOnSuccessListener { cont.resume(it) }
                        .addOnFailureListener { cont.resume(emptyList()) }
                }
                val f = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: return@mapNotNull null
                val b = f.boundingBox
                FaceBox(b.exactCenterX() / bmp.width, b.exactCenterY() / bmp.height, b.width().toFloat() / bmp.width, b.height().toFloat() / bmp.height)
            }
            if (boxes.isEmpty()) return null
            fun med(sel: (FaceBox) -> Float) = boxes.map(sel).sorted()[boxes.size / 2]
            return FaceBox(med { it.cx }, med { it.cy }, med { it.w }, med { it.h })
        } finally {
            detector.close()
        }
    }
}
