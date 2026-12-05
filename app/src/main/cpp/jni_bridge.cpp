#include <jni.h>

#include <algorithm>
#include <memory>
#include <vector>

#include "Analyzer.h"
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

// Returns 4 floats per chop: start fraction, end fraction, SoundType, pitch in Hz (0 = none).
JNIEXPORT jfloatArray JNICALL
Java_com_frequncer_app_NativeAudio_analyze(JNIEnv* env, jobject, jfloatArray data, jint sampleRate,
                                          jfloat sensitivity, jfloat startFrac, jfloat endFrac) {
    const jsize n = env->GetArrayLength(data);
    jfloat* ptr = env->GetFloatArrayElements(data, nullptr);
    if (!ptr || n == 0) {
        if (ptr) env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
        return env->NewFloatArray(0);
    }
    const auto size = static_cast<size_t>(n);
    const auto from = static_cast<size_t>(std::clamp(startFrac, 0.0f, 1.0f) * static_cast<float>(size));
    const auto to = static_cast<size_t>(std::clamp(endFrac, 0.0f, 1.0f) * static_cast<float>(size));
    const std::vector<Chop> chops = analyzeSound(ptr, size, sampleRate, sensitivity, from, to);
    env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);

    std::vector<jfloat> out;
    out.reserve(chops.size() * 4);
    for (const Chop& c : chops) {
        out.push_back(static_cast<float>(c.start) / static_cast<float>(size));
        out.push_back(static_cast<float>(c.end) / static_cast<float>(size));
        out.push_back(static_cast<float>(static_cast<int>(c.type)));
        out.push_back(c.pitchHz);
    }
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (result) env->SetFloatArrayRegion(result, 0, static_cast<jsize>(out.size()), out.data());
    return result;
}

}  // extern "C"
