#include <jni.h>
#include <memory>

#include "AudioEngine.h"

namespace {
std::unique_ptr<AudioEngine> engine;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_frequncer_app_NativeAudio_start(JNIEnv*, jobject) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    return engine->start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_stop(JNIEnv*, jobject) {
    if (engine) engine->stop();
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setToneOn(JNIEnv*, jobject, jboolean on) {
    if (engine) engine->setToneOn(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setFrequency(JNIEnv*, jobject, jfloat hz) {
    if (engine) engine->setFrequency(hz);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_loadSample(JNIEnv* env, jobject, jfloatArray data, jint sampleRate) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    const jsize n = env->GetArrayLength(data);
    jfloat* ptr = env->GetFloatArrayElements(data, nullptr);
    if (!ptr) return;
    engine->loadSample(ptr, static_cast<size_t>(n), sampleRate);
    env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_playSample(JNIEnv*, jobject) {
    if (engine) engine->playSample();
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_stopSample(JNIEnv*, jobject) {
    if (engine) engine->stopSample();
}

JNIEXPORT jboolean JNICALL
Java_com_frequncer_app_NativeAudio_isSamplePlaying(JNIEnv*, jobject) {
    return engine && engine->isSamplePlaying() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setSampleRange(JNIEnv*, jobject, jfloat start, jfloat end) {
    if (engine) engine->setSampleRange(start, end);
}

JNIEXPORT jfloat JNICALL
Java_com_frequncer_app_NativeAudio_samplePosition(JNIEnv*, jobject) {
    return engine ? engine->samplePosition() : -1.0f;
}

}  // extern "C"
