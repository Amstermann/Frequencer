#include <jni.h>

#include <algorithm>
#include <atomic>
#include <memory>
#include <vector>

#include "Analyzer.h"
#include "AudioEngine.h"
#include "DrumKit.h"
#include "StemSeparator.h"

namespace {
std::unique_ptr<AudioEngine> engine;
std::atomic<float> stemProgress{0.0f};

jfloatArray toJava(JNIEnv* env, const std::vector<float>& v) {
    jfloatArray a = env->NewFloatArray(static_cast<jsize>(v.size()));
    if (a) env->SetFloatArrayRegion(a, 0, static_cast<jsize>(v.size()), v.data());
    return a;
}
}  // namespace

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

// Returns [drums, bass, other], each the same length as the input.
JNIEXPORT jobjectArray JNICALL
Java_com_frequncer_app_NativeAudio_separateStems(JNIEnv* env, jobject, jfloatArray data, jint sampleRate) {
    stemProgress.store(0.0f);
    const jsize n = env->GetArrayLength(data);
    jfloat* ptr = env->GetFloatArrayElements(data, nullptr);
    Stems stems;
    if (ptr) {
        stems = separateStems(ptr, static_cast<size_t>(n), sampleRate,
                              [](float p) { stemProgress.store(p); });
        env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
    }
    jobjectArray result = env->NewObjectArray(3, env->FindClass("[F"), nullptr);
    if (!result) return nullptr;
    env->SetObjectArrayElement(result, 0, toJava(env, stems.drums));
    env->SetObjectArrayElement(result, 1, toJava(env, stems.bass));
    env->SetObjectArrayElement(result, 2, toJava(env, stems.other));
    return result;
}

JNIEXPORT jfloat JNICALL
Java_com_frequncer_app_NativeAudio_stemProgress(JNIEnv*, jobject) {
    return stemProgress.load();
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setSampleCue(JNIEnv*, jobject, jfloat frac) {
    if (engine) engine->setSampleCue(frac);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_loadPad(JNIEnv* env, jobject, jint pad, jfloatArray data, jint sampleRate) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    const jsize n = env->GetArrayLength(data);
    jfloat* ptr = env->GetFloatArrayElements(data, nullptr);
    if (!ptr) return;
    engine->loadPad(pad, ptr, static_cast<size_t>(n), sampleRate);
    env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_triggerPad(JNIEnv*, jobject, jint pad) {
    if (engine) engine->triggerPad(pad);
}

// Returns kick, snare, hi-hat, crash, tom (empty when not found), then the hit counts:
// 5 "used" (combined into the sound), then 5 "found" (sounded like that drum).
JNIEXPORT jobjectArray JNICALL
Java_com_frequncer_app_NativeAudio_buildDrumKit(JNIEnv* env, jobject, jfloatArray data, jint sampleRate,
                                               jfloat sensitivity) {
    const jsize n = env->GetArrayLength(data);
    jfloat* ptr = env->GetFloatArrayElements(data, nullptr);
    DrumKit kit;
    if (ptr) {
        kit = buildDrumKit(ptr, static_cast<size_t>(n), sampleRate, sensitivity);
        env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
    }
    jobjectArray result = env->NewObjectArray(kDrumCount + 1, env->FindClass("[F"), nullptr);
    if (!result) return nullptr;
    std::vector<float> hits(2 * kDrumCount);
    for (int i = 0; i < kDrumCount; ++i) {
        env->SetObjectArrayElement(result, i, toJava(env, kit.sounds[i]));
        hits[i] = static_cast<float>(kit.hits[i]);
        hits[kDrumCount + i] = static_cast<float>(kit.found[i]);
    }
    env->SetObjectArrayElement(result, kDrumCount, toJava(env, hits));
    return result;
}

}  // extern "C"
