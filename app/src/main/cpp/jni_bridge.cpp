#include <jni.h>

#include <algorithm>
#include <atomic>
#include <memory>
#include <vector>

#include "Analyzer.h"
#include "AudioEngine.h"
#include "DrumExport.h"
#include "DrumKit.h"
#include "Resampler.h"
#include "StemSeparator.h"

namespace {
std::unique_ptr<AudioEngine> engine;
std::atomic<float> stemProgress{0.0f};
std::atomic<bool> stemCancel{false};
std::atomic<float> analyzeProgress{0.0f};
std::atomic<float> drumKitProgress{0.0f};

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
    analyzeProgress.store(0.0f);
    const std::vector<Chop> chops = analyzeSound(ptr, size, sampleRate, sensitivity, from, to, false,
                                                 [](float p) { analyzeProgress.store(p); });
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
    stemCancel.store(false);
    const jsize n = env->GetArrayLength(data);
    jfloat* ptr = env->GetFloatArrayElements(data, nullptr);
    Stems stems;
    if (ptr) {
        stems = separateStems(ptr, static_cast<size_t>(n), sampleRate,
                              [](float p) { stemProgress.store(p); }, &stemCancel);
        env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
    }
    jobjectArray result = env->NewObjectArray(3, env->FindClass("[F"), nullptr);
    if (!result) return nullptr;
    env->SetObjectArrayElement(result, 0, toJava(env, stems.drums));
    env->SetObjectArrayElement(result, 1, toJava(env, stems.bass));
    env->SetObjectArrayElement(result, 2, toJava(env, stems.other));
    return result;
}

// Stops a running separateStems call: it then returns empty stems.
JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_cancelStems(JNIEnv*, jobject) {
    stemCancel.store(true);
}

JNIEXPORT jfloat JNICALL
Java_com_frequncer_app_NativeAudio_drumKitProgress(JNIEnv*, jobject) {
    return drumKitProgress.load();
}

JNIEXPORT jfloat JNICALL
Java_com_frequncer_app_NativeAudio_analyzeProgress(JNIEnv*, jobject) {
    return analyzeProgress.load();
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
        drumKitProgress.store(0.0f);
        kit = buildDrumKit(ptr, static_cast<size_t>(n), sampleRate, sensitivity,
                           [](float p) { drumKitProgress.store(p); });
        env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
    }
    jobjectArray result = env->NewObjectArray(kDrumCount + 2, env->FindClass("java/lang/Object"), nullptr);
    if (!result) return nullptr;
    std::vector<float> hits(2 * kDrumCount);
    for (int i = 0; i < kDrumCount; ++i) {
        env->SetObjectArrayElement(result, i, toJava(env, kit.sounds[i]));
        hits[i] = static_cast<float>(kit.hits[i]);
        hits[kDrumCount + i] = static_cast<float>(kit.found[i]);
    }
    env->SetObjectArrayElement(result, kDrumCount, toJava(env, hits));
    std::vector<jint> marks;
    marks.reserve(kit.allHits.size() * 3);
    for (const DrumHit& h : kit.allHits) {
        marks.push_back(static_cast<jint>(h.start));
        marks.push_back(static_cast<jint>(h.end));
        marks.push_back(h.drum);
    }
    jintArray markArray = env->NewIntArray(static_cast<jsize>(marks.size()));
    if (markArray) env->SetIntArrayRegion(markArray, 0, static_cast<jsize>(marks.size()), marks.data());
    env->SetObjectArrayElement(result, kDrumCount + 1, markArray);
    return result;
}

// One hit cut out of a drum track and cleaned up like a kit drum (drum -1 = unknown).
JNIEXPORT jfloatArray JNICALL
Java_com_frequncer_app_NativeAudio_cleanHit(JNIEnv* env, jobject, jfloatArray data, jint sampleRate, jint start,
                                           jint end, jint drum) {
    const jsize n = env->GetArrayLength(data);
    start = std::clamp<jint>(start, 0, n);
    end = std::clamp<jint>(end, start, n);
    std::vector<float> hit(static_cast<size_t>(end - start));
    if (!hit.empty()) env->GetFloatArrayRegion(data, start, end - start, hit.data());
    cleanUpDrum(hit, sampleRate, drum >= 0 && drum < kDrumCount ? static_cast<Drum>(drum) : Drum::Kick);
    return toJava(env, hit);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetStep(JNIEnv*, jobject, jint row, jint step, jboolean on) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->sequencer().setStep(row, step, on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetBpm(JNIEnv*, jobject, jfloat bpm) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->sequencer().setBpm(bpm);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqPlay(JNIEnv*, jobject) {
    if (engine) engine->sequencer().play();
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqStop(JNIEnv*, jobject) {
    if (engine) engine->sequencer().stop();
}

JNIEXPORT jint JNICALL
Java_com_frequncer_app_NativeAudio_seqCurrentStep(JNIEnv*, jobject) {
    return engine ? engine->sequencer().currentStep() : -1;
}

namespace {
jbyteArray toJavaBytes(JNIEnv* env, const std::vector<uint8_t>& v) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(v.size()));
    if (a && !v.empty())
        env->SetByteArrayRegion(a, 0, static_cast<jsize>(v.size()), reinterpret_cast<const jbyte*>(v.data()));
    return a;
}
std::array<uint32_t, kExportRows> rowsFrom(JNIEnv* env, jintArray rows) {
    std::array<uint32_t, kExportRows> r{};
    const jsize n = std::min<jsize>(env->GetArrayLength(rows), kExportRows);
    std::vector<jint> tmp(static_cast<size_t>(n));
    if (n > 0) env->GetIntArrayRegion(rows, 0, n, tmp.data());
    for (jsize i = 0; i < n; ++i) r[i] = static_cast<uint32_t>(tmp[i]);
    return r;
}
}  // namespace

JNIEXPORT jbyteArray JNICALL
Java_com_frequncer_app_NativeAudio_encodeWav(JNIEnv* env, jobject, jfloatArray data, jint sampleRate) {
    const jsize n = env->GetArrayLength(data);
    std::vector<float> s(static_cast<size_t>(n));
    if (n > 0) env->GetFloatArrayRegion(data, 0, n, s.data());
    return toJavaBytes(env, encodeWav16(s.data(), s.size(), sampleRate));
}

JNIEXPORT jbyteArray JNICALL
Java_com_frequncer_app_NativeAudio_drumMidi(JNIEnv* env, jobject, jintArray rows, jint bars, jfloat bpm) {
    return toJavaBytes(env, makeDrumMidi(rowsFrom(env, rows), 16, bars, bpm));
}

// Renders the pattern with the given sounds (each at its own rate) as a loop at outRate.
JNIEXPORT jfloatArray JNICALL
Java_com_frequncer_app_NativeAudio_renderDrumLoop(JNIEnv* env, jobject, jobjectArray sounds, jintArray rates,
                                                 jintArray rows, jint bars, jfloat bpm, jint outRate) {
    std::array<std::vector<float>, kExportRows> res;
    const jsize count = std::min<jsize>(env->GetArrayLength(sounds), kExportRows);
    std::vector<jint> r(static_cast<size_t>(env->GetArrayLength(rates)));
    if (!r.empty()) env->GetIntArrayRegion(rates, 0, static_cast<jsize>(r.size()), r.data());
    for (jsize i = 0; i < count && static_cast<size_t>(i) < r.size(); ++i) {
        auto arr = static_cast<jfloatArray>(env->GetObjectArrayElement(sounds, i));
        if (!arr) continue;
        const jsize n = env->GetArrayLength(arr);
        std::vector<float> s(static_cast<size_t>(n));
        if (n > 0) env->GetFloatArrayRegion(arr, 0, n, s.data());
        env->DeleteLocalRef(arr);
        res[i] = resampleLinear(s.data(), s.size(), r[i], outRate);
    }
    return toJava(env, renderDrumLoop(res, rowsFrom(env, rows), 16, bars, bpm, outRate));
}

}  // extern "C"
