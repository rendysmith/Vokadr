// JNI bridge between Kotlin (app.vokadr.editor.audio.RnNoise) and RNNoise.
// RNNoise works on 480-sample mono frames at 48 kHz, values in the int16 range.
#include <jni.h>
#include <stdint.h>
#include "rnnoise.h"

#define FRAME 480

JNIEXPORT jlong JNICALL
Java_app_vokadr_editor_audio_RnNoise_nativeCreate(JNIEnv *env, jclass clazz) {
    return (jlong) (intptr_t) rnnoise_create(NULL);
}

JNIEXPORT void JNICALL
Java_app_vokadr_editor_audio_RnNoise_nativeDestroy(JNIEnv *env, jclass clazz, jlong handle) {
    if (handle != 0) rnnoise_destroy((DenoiseState *) (intptr_t) handle);
}

/* Processes one frame in place. Input/output are floats in [-1, 1]. Returns voice probability. */
JNIEXPORT jfloat JNICALL
Java_app_vokadr_editor_audio_RnNoise_nativeProcess(JNIEnv *env, jclass clazz, jlong handle,
                                                   jfloatArray frame) {
    if (handle == 0) return 0.f;
    float buf[FRAME];
    (*env)->GetFloatArrayRegion(env, frame, 0, FRAME, buf);
    for (int i = 0; i < FRAME; i++) buf[i] *= 32768.f;
    float vad = rnnoise_process_frame((DenoiseState *) (intptr_t) handle, buf, buf);
    for (int i = 0; i < FRAME; i++) {
        float v = buf[i] / 32768.f;
        buf[i] = v > 1.f ? 1.f : (v < -1.f ? -1.f : v);
    }
    (*env)->SetFloatArrayRegion(env, frame, 0, FRAME, buf);
    return vad;
}
