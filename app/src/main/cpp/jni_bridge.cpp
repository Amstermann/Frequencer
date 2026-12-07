#include <jni.h>

#include <algorithm>
#include <atomic>
#include <memory>
#include <vector>

#include "Analyzer.h"
#include "AudioEngine.h"
#include "DrumExport.h"
#include "DrumKit.h"
#include "MusicInfo.h"
#include "Resampler.h"
#include "StemSeparator.h"

namespace {
std::unique_ptr<AudioEngine> engine;
std::atomic<float> stemProgress{0.0f};
std::atomic<bool> stemCancel{false};
std::atomic<float> analyzeProgress{0.0f};
std::atomic<float> drumKitProgress{0.0f};
std::atomic<float> grooveProgress{0.0f};

std::vector<float> readFloats(JNIEnv* env, jfloatArray data) {
    std::vector<float> v(data ? static_cast<size_t>(env->GetArrayLength(data)) : 0);
    if (!v.empty()) env->GetFloatArrayRegion(data, 0, static_cast<jsize>(v.size()), v.data());
    return v;
}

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
Java_com_frequncer_app_NativeAudio_setMetronome(JNIEnv*, jobject, jboolean on, jfloat bpm) {
    if (engine) engine->setMetronome(on == JNI_TRUE, bpm);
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
Java_com_frequncer_app_NativeAudio_loadSampleStereo(JNIEnv* env, jobject, jfloatArray left, jfloatArray right,
                                                    jint sampleRate) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    const jsize n = std::min(env->GetArrayLength(left), env->GetArrayLength(right));
    std::vector<float> l(static_cast<size_t>(n)), r(static_cast<size_t>(n));
    if (n > 0) {
        env->GetFloatArrayRegion(left, 0, n, l.data());
        env->GetFloatArrayRegion(right, 0, n, r.data());
    }
    engine->loadSampleStereo(l.data(), r.data(), l.size(), sampleRate);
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
Java_com_frequncer_app_NativeAudio_setPadPan(JNIEnv*, jobject, jint pad, jfloat pan) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->setPadPan(pad, pan);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_triggerPad(JNIEnv*, jobject, jint pad) {
    if (engine) engine->triggerPad(pad);
}

namespace {
// Kit for Kotlin: kick, snare, hi-hat, crash, tom (empty when not found), then the hit
// counts (5 "used", combined into the sound, then 5 "found"), then 3 ints per hit
// (start, end, drum).
jobjectArray packKit(JNIEnv* env, const DrumKit& kit) {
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
}  // namespace

// Finds, sorts and combines the hits of a drum track: see packKit for the result.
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
    return packKit(env, kit);
}

// The kit from the user's categories: marks = 3 ints per hit (start, end, drum 0..4; other
// values are left out). Hits are not searched or regrouped. Same result as buildDrumKit.
JNIEXPORT jobjectArray JNICALL
Java_com_frequncer_app_NativeAudio_buildDrumKitFrom(JNIEnv* env, jobject, jfloatArray data, jint sampleRate,
                                                   jintArray marks) {
    const jsize m = env->GetArrayLength(marks);
    std::vector<jint> packed(static_cast<size_t>(m));
    if (m > 0) env->GetIntArrayRegion(marks, 0, m, packed.data());
    std::vector<DrumHit> user;
    for (size_t i = 0; i + 2 < packed.size(); i += 3)
        user.push_back({static_cast<size_t>(std::max(0, packed[i])), static_cast<size_t>(std::max(0, packed[i + 1])),
                        packed[i + 2]});
    const jsize n = env->GetArrayLength(data);
    jfloat* ptr = env->GetFloatArrayElements(data, nullptr);
    DrumKit kit;
    if (ptr) {
        drumKitProgress.store(0.0f);
        kit = buildDrumKit(ptr, static_cast<size_t>(n), sampleRate, 0.5f,
                           [](float p) { drumKitProgress.store(p); }, &user);
        env->ReleaseFloatArrayElements(data, ptr, JNI_ABORT);
    }
    // The hit list stays the user's (allHits only holds the kit's drums).
    kit.allHits = user;
    return packKit(env, kit);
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

// Groove feel for the drum machine: on/off, per-step timing (ms) and per row/step loudness.
JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetFeel(JNIEnv* env, jobject, jboolean on, jfloatArray offsetsMs,
                                             jfloatArray velocities) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    StepSequencer& seq = engine->sequencer();
    const std::vector<float> off = readFloats(env, offsetsMs);
    const std::vector<float> vel = readFloats(env, velocities);
    for (int s = 0; s < StepSequencer::kSteps; ++s)
        seq.setStepOffset(s, static_cast<size_t>(s) < off.size() ? off[static_cast<size_t>(s)] : 0.0f);
    for (int r = 0; r < StepSequencer::kRows; ++r)
        for (int s = 0; s < StepSequencer::kSteps; ++s) {
            const size_t i = static_cast<size_t>(r * StepSequencer::kSteps + s);
            seq.setVelocity(r, s, i < vel.size() && vel[i] > 0 ? vel[i] : 1.0f);
        }
    seq.setFeelOn(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetVelocity(JNIEnv*, jobject, jint row, jint step, jfloat v) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->sequencer().setUserVelocity(row, step, v);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqPlay(JNIEnv*, jobject) {
    if (engine) {
        engine->effects().resetClock();
        engine->sequencer().play();
    }
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqStop(JNIEnv*, jobject) {
    if (engine) engine->sequencer().stop();
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqNudge(JNIEnv*, jobject, jfloat ms) {
    if (engine) engine->sequencer().nudge(ms);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetBend(JNIEnv*, jobject, jfloat f) {
    if (engine) engine->sequencer().setBend(f);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setMetronomeVolume(JNIEnv*, jobject, jfloat v) {
    if (engine) engine->setMetronomeVolume(v);
}

JNIEXPORT jint JNICALL
Java_com_frequncer_app_NativeAudio_seqCurrentStep(JNIEnv*, jobject) {
    return engine ? engine->sequencer().currentStep() : -1;
}

// Full sequencer: a lane's rate (steps per quarter), length, direction and swing.
JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetLane(JNIEnv*, jobject, jint row, jint perQuarter, jint length, jint direction,
                                              jfloat swing) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->sequencer().setLane(row, perQuarter, length, direction, swing);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetGlobal(JNIEnv*, jobject, jfloat swing, jfloat humanize) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->sequencer().setGlobal(swing, humanize);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_seqSetStepParams(JNIEnv*, jobject, jint row, jint step, jfloat chance, jint roll,
                                                    jfloat nudgeMs, jfloat semitones, jfloat decay) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->sequencer().setStepParams(row, step, chance, roll, nudgeMs, semitones, decay);
}

JNIEXPORT jint JNICALL
Java_com_frequncer_app_NativeAudio_seqLaneStep(JNIEnv*, jobject, jint row) {
    return engine ? engine->sequencer().laneStep(row) : -1;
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
                                                 jintArray rows, jint bars, jfloat bpm, jint outRate,
                                                 jfloatArray velocities) {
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
    std::vector<float> vel(velocities ? static_cast<size_t>(env->GetArrayLength(velocities)) : 0u);
    if (!vel.empty()) env->GetFloatArrayRegion(velocities, 0, static_cast<jsize>(vel.size()), vel.data());
    return toJava(env, renderDrumLoop(res, rowsFrom(env, rows), 16, bars, bpm, outRate, vel));
}

// ---- Tempo, key, groove, song parts ----

namespace {
// Tempo as a float array for Kotlin: [bpm, confidence, firstDownbeat, beat times in s...].
std::vector<float> packTempo(const TempoInfo& t) {
    std::vector<float> out{t.bpm, t.confidence, static_cast<float>(t.firstDownbeat)};
    for (double b : t.beats) out.push_back(static_cast<float>(b));
    return out;
}
TempoInfo unpackTempo(const std::vector<float>& v) {
    TempoInfo t;
    if (v.size() < 3) return t;
    t.bpm = v[0];
    t.confidence = v[1];
    t.firstDownbeat = static_cast<int>(v[2]);
    // Beats, then optionally -1 and the bar starts.
    size_t i = 3;
    for (; i < v.size() && v[i] >= 0.0f; ++i) t.beats.push_back(v[i]);
    for (++i; i < v.size(); ++i) t.downbeats.push_back(v[i]);
    if (static_cast<size_t>(t.firstDownbeat) >= t.beats.size()) t.firstDownbeat = 0;
    return t;
}
}  // namespace

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setSampleLoop(JNIEnv*, jobject, jboolean on) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->setSampleLoop(on == JNI_TRUE);
}

JNIEXPORT jfloatArray JNICALL
Java_com_frequncer_app_NativeAudio_detectTempo(JNIEnv* env, jobject, jfloatArray data, jint sampleRate) {
    const std::vector<float> x = readFloats(env, data);
    return toJava(env, packTempo(detectTempo(x.data(), x.size(), sampleRate)));
}

// [tonic (-1 = none), minor (0/1), confidence]
JNIEXPORT jfloatArray JNICALL
Java_com_frequncer_app_NativeAudio_detectKey(JNIEnv* env, jobject, jfloatArray data, jint sampleRate) {
    const std::vector<float> x = readFloats(env, data);
    const KeyInfo k = detectKey(x.data(), x.size(), sampleRate);
    return toJava(env, {static_cast<float>(k.tonic), k.minor ? 1.0f : 0.0f, k.confidence});
}

JNIEXPORT jfloat JNICALL
Java_com_frequncer_app_NativeAudio_grooveProgress(JNIEnv*, jobject) {
    return grooveProgress.load();
}

// The drum groove of a drum track: [groove MIDI (real timing), quantized MIDI,
// template float[48], pattern int[6], hits per drum int[6], velocities float[6 * 16]].
JNIEXPORT jobjectArray JNICALL
Java_com_frequncer_app_NativeAudio_detectGroove(JNIEnv* env, jobject, jfloatArray data, jint sampleRate,
                                               jfloat sensitivity, jfloatArray tempoData) {
    const std::vector<float> x = readFloats(env, data);
    const TempoInfo tempo = unpackTempo(readFloats(env, tempoData));
    grooveProgress.store(0.0f);
    const std::vector<GrooveHit> hits = detectGrooveHits(x.data(), x.size(), sampleRate, sensitivity,
                                                         [](float p) { grooveProgress.store(0.9f * p); });
    jobjectArray result = env->NewObjectArray(6, env->FindClass("java/lang/Object"), nullptr);
    env->SetObjectArrayElement(result, 5, toJava(env, grooveVelocities(hits, tempo)));
    env->SetObjectArrayElement(result, 0, toJavaBytes(env, grooveMidi(hits, tempo, false)));
    env->SetObjectArrayElement(result, 1, toJavaBytes(env, grooveMidi(hits, tempo, true)));
    env->SetObjectArrayElement(result, 2, toJava(env, grooveTemplate(hits, tempo)));
    const std::vector<uint32_t> rows = groovePattern(hits, tempo);
    std::vector<jint> pattern(rows.begin(), rows.end());
    std::vector<jint> counts(kExportRows, 0);
    for (const GrooveHit& h : hits) counts[static_cast<size_t>(std::clamp(h.drum, 0, kExportRows - 1))]++;
    for (int k = 0; k < 2; ++k) {
        const std::vector<jint>& v = k == 0 ? pattern : counts;
        jintArray a = env->NewIntArray(static_cast<jsize>(v.size()));
        if (a) env->SetIntArrayRegion(a, 0, static_cast<jsize>(v.size()), v.data());
        env->SetObjectArrayElement(result, 3 + k, a);
    }
    grooveProgress.store(1.0f);
    return result;
}

// 4 floats per part: start s, end s, label (PartLabel), group.
JNIEXPORT jfloatArray JNICALL
Java_com_frequncer_app_NativeAudio_detectSongParts(JNIEnv* env, jobject, jfloatArray data, jint sampleRate,
                                                  jfloatArray tempoData) {
    const std::vector<float> x = readFloats(env, data);
    const TempoInfo tempo = unpackTempo(readFloats(env, tempoData));
    std::vector<float> out;
    for (const SongPart& p : detectSongParts(x.data(), x.size(), sampleRate, tempo)) {
        out.push_back(static_cast<float>(p.start));
        out.push_back(static_cast<float>(p.end));
        out.push_back(static_cast<float>(static_cast<int>(p.label)));
        out.push_back(static_cast<float>(p.group));
    }
    return toJava(env, out);
}

// Sample index of the attack nearest to pos (within maxDistance), or pos.
JNIEXPORT jint JNICALL
Java_com_frequncer_app_NativeAudio_nearestAttack(JNIEnv* env, jobject, jfloatArray data, jint sampleRate, jint pos,
                                                jint maxDistance) {
    const jsize n = env->GetArrayLength(data);
    if (n <= 0) return 0;
    const jint p = std::clamp<jint>(pos, 0, n - 1);
    // Only the window around pos is needed.
    const jint from = std::max<jint>(0, p - maxDistance);
    const jint to = std::min<jint>(n, p + maxDistance);
    std::vector<float> x(static_cast<size_t>(to - from));
    if (!x.empty()) env->GetFloatArrayRegion(data, from, to - from, x.data());
    const size_t at = nearestAttack(x.data(), x.size(), sampleRate, static_cast<size_t>(p - from),
                                    static_cast<size_t>(maxDistance));
    return from + static_cast<jint>(at);
}

}  // extern "C"

// ---- Live effects (MasterFx.h) ----

namespace {
std::vector<int> intsFrom(JNIEnv* env, jintArray a) {
    std::vector<int> v(a ? static_cast<size_t>(env->GetArrayLength(a)) : 0u);
    if (!v.empty()) env->GetIntArrayRegion(a, 0, static_cast<jsize>(v.size()), reinterpret_cast<jint*>(v.data()));
    return v;
}
std::vector<float> floatsFrom(JNIEnv* env, jfloatArray a) {
    std::vector<float> v(a ? static_cast<size_t>(env->GetArrayLength(a)) : 0u);
    if (!v.empty()) env->GetFloatArrayRegion(a, 0, static_cast<jsize>(v.size()), v.data());
    return v;
}
}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_fxSetChain(JNIEnv* env, jobject, jintArray types) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->effects().setChain(intsFrom(env, types));
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_fxSetAmount(JNIEnv*, jobject, jint slot, jfloat amount) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->effects().setAmount(slot, amount);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_fxSetBpm(JNIEnv*, jobject, jfloat bpm) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->effects().setBpm(bpm);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_fxSetOn(JNIEnv*, jobject, jboolean on) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->effects().setOn(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_fxSetSend(JNIEnv*, jobject, jint source, jboolean on) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    engine->setFxSend(source, on == JNI_TRUE);
}

JNIEXPORT jfloatArray JNICALL
Java_com_frequncer_app_NativeAudio_fxRender(JNIEnv* env, jobject, jfloatArray samples, jint rate, jfloat bpm,
                                            jintArray types, jfloatArray amounts, jboolean loop) {
    const auto x = floatsFrom(env, samples);
    return toJava(env, fx::MasterFx::render(x.data(), x.size(), rate, bpm, intsFrom(env, types),
                                            floatsFrom(env, amounts), loop == JNI_TRUE));
}

}  // extern "C"
