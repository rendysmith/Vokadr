package app.vokadr.editor.audio

import android.util.Log
import app.vokadr.core.FrameDenoiser
import app.vokadr.core.SpectralGateDenoiser

/** RNNoise (xiph, BSD-3) running natively through JNI. */
class RnNoise private constructor(private var handle: Long) : FrameDenoiser {

    override fun process(frame: FloatArray): Float {
        check(handle != 0L) { "RnNoise already closed" }
        return nativeProcess(handle, frame)
    }

    override fun close() {
        if (handle != 0L) nativeDestroy(handle)
        handle = 0
    }

    companion object {
        val available: Boolean by lazy {
            try {
                System.loadLibrary("vokadr_denoise")
                true
            } catch (t: Throwable) {
                Log.w("Vokadr", "RNNoise native library unavailable, using Kotlin fallback", t)
                false
            }
        }

        fun create(): RnNoise? {
            if (!available) return null
            return try {
                val h = nativeCreate()
                if (h != 0L) RnNoise(h) else null
            } catch (t: Throwable) {
                Log.w("Vokadr", "RNNoise init failed", t)
                null
            }
        }

        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeDestroy(handle: Long)
        @JvmStatic private external fun nativeProcess(handle: Long, frame: FloatArray): Float
    }
}

enum class DenoiseEngine { RNNOISE, KOTLIN }

object Denoisers {
    val engine: DenoiseEngine get() = if (RnNoise.available) DenoiseEngine.RNNOISE else DenoiseEngine.KOTLIN

    /** Native RNNoise when possible, otherwise the pure-Kotlin spectral gate. */
    fun create(): FrameDenoiser = RnNoise.create() ?: SpectralGateDenoiser()
}
