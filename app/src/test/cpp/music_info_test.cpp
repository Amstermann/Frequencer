// Desktop test for tempo, beats, key, groove and song parts on a synthetic song.
// Build: g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/music_info_test.cpp
//        app/src/main/cpp/MusicInfo.cpp app/src/main/cpp/Analyzer.cpp app/src/main/cpp/DrumExport.cpp
#include <cassert>
#include <cmath>
#include <cstdio>
#include <random>
#include <vector>

#include "MusicInfo.h"

namespace {

constexpr int kRate = 22050;
constexpr double kPi = 3.14159265358979323846;

void addTone(std::vector<float>& x, double at, double seconds, double hz, float gain, double decay) {
    const size_t a = static_cast<size_t>(at * kRate);
    const size_t n = static_cast<size_t>(seconds * kRate);
    for (size_t i = 0; i < n && a + i < x.size(); ++i) {
        const double t = static_cast<double>(i) / kRate;
        x[a + i] += gain * static_cast<float>(std::sin(2 * kPi * hz * t) * std::exp(-t * decay));
    }
}

void addNoise(std::vector<float>& x, double at, double seconds, float gain, double decay, bool bright, std::mt19937& rng) {
    std::uniform_real_distribution<float> u(-1, 1);
    const size_t a = static_cast<size_t>(at * kRate);
    const size_t n = static_cast<size_t>(seconds * kRate);
    float prev = 0;
    for (size_t i = 0; i < n && a + i < x.size(); ++i) {
        const float v = u(rng);
        const float s = bright ? v - prev : v;  // crude high-pass for hats
        prev = v;
        x[a + i] += gain * s * static_cast<float>(std::exp(-static_cast<double>(i) / kRate * decay));
    }
}

}  // namespace

int main() {
    std::setvbuf(stdout, nullptr, _IONBF, 0);
    const double bpm = 100.0, beat = 60.0 / bpm;
    const double start = 0.5;  // first downbeat
    const int bars = 64;
    std::vector<float> song(static_cast<size_t>((start + bars * 4 * beat + 1) * kRate), 0.0f);
    std::vector<float> drums(song.size(), 0.0f);
    std::mt19937 rng(7);
    std::vector<GrooveHit> truth;
    for (int b = 0; b < bars; ++b) {
        const double t0 = start + b * 4 * beat;
        const bool loud = (b / 16) % 2 == 1;  // parts: A B A B, 16 bars each
        for (int k = 0; k < 4; ++k) {
            const double t = t0 + k * beat;
            if (k == 0 || k == 2) addTone(drums, t, 0.25, 55, 0.9f, 18);
            if (k == 1 || k == 3) {
                addNoise(drums, t, 0.2, 0.5f, 25, false, rng);
                addTone(drums, t, 0.1, 190, 0.3f, 30);
            }
            addNoise(drums, t, 0.05, 0.25f, 80, true, rng);                // hat on the beat
            addNoise(drums, t + beat / 2 + 0.03, 0.05, 0.15f, 80, true, rng);  // swung off-beat hat
        }
        // Pad: A minor in A parts, F major (louder) in B parts.
        const double chord[2][3] = {{220.0, 261.63, 329.63}, {174.61, 220.0, 261.63}};
        for (double hz : chord[loud ? 1 : 0]) addTone(song, t0, 4 * beat, hz, loud ? 0.2f : 0.06f, 0.1);
        if (loud) addTone(song, t0, 4 * beat, 349.23, 0.12f, 0.1);
    }
    for (size_t i = 0; i < song.size(); ++i) song[i] = 0.5f * (song[i] + drums[i]);

    const TempoInfo tempo = detectTempo(song.data(), song.size(), kRate);
    std::printf("tempo %.2f BPM (confidence %.2f), %zu beats, first downbeat #%d at %.3f s\n", tempo.bpm,
                tempo.confidence, tempo.beats.size(), tempo.firstDownbeat,
                tempo.beats.empty() ? -1.0 : tempo.beats[static_cast<size_t>(tempo.firstDownbeat)]);
    assert(std::fabs(tempo.bpm - bpm) < 1.0);
    assert(tempo.beats.size() > 240);
    // Beats sit on the real beats (within 25 ms), and the downbeat is a real bar start.
    int onBeat = 0;
    double meanErr = 0;
    for (double b : tempo.beats) {
        const double k = (b - start) / beat;
        const double err = (k - std::round(k)) * beat;
        meanErr += err;
        if (std::fabs(err) < 0.02) ++onBeat;
    }
    meanErr /= static_cast<double>(tempo.beats.size());
    std::printf("beats on time: %d of %zu, mean error %+.1f ms\n", onBeat, tempo.beats.size(), meanErr * 1000);
    assert(std::fabs(meanErr) < 0.008);
    assert(onBeat > static_cast<int>(tempo.beats.size() * 9 / 10));
    const double db = tempo.beats[static_cast<size_t>(tempo.firstDownbeat)];
    const double barPos = (db - start) / (4 * beat);
    assert(std::fabs(barPos - std::round(barPos)) < 0.015);

    // Short loops: 4 bars of drums only.
    {
        std::vector<float> loop(drums.begin(), drums.begin() + static_cast<long>((start + 16 * beat) * kRate));
        const TempoInfo t = detectTempo(loop.data(), loop.size(), kRate);
        std::printf("4-bar loop: %.2f BPM\n", t.bpm);
        assert(std::fabs(t.bpm - bpm) < 1.5);
    }

    const KeyInfo keyA = detectKey(song.data(), static_cast<size_t>((start + 16 * 4 * beat) * kRate), kRate);
    std::printf("key of part A: tonic %d %s (confidence %.2f)\n", keyA.tonic, keyA.minor ? "minor" : "major", keyA.confidence);
    assert(keyA.tonic == 9 && keyA.minor);  // A minor
    const KeyInfo none = detectKey(drums.data(), drums.size(), kRate);
    std::printf("key of drums only: tonic %d (confidence %.2f)\n", none.tonic, none.confidence);
    assert(none.tonic == -1);

    // Groove from the drums: kicks and snares found, the swing measured, pattern right.
    const std::vector<GrooveHit> hits = detectGrooveHits(drums.data(), drums.size(), kRate, 0.5f);
    int kicks = 0, snares = 0;
    for (const auto& h : hits) {
        if (h.drum == 0) ++kicks;
        if (h.drum == 1) ++snares;
    }
    std::printf("groove hits: %zu (kicks %d, snares %d)\n", hits.size(), kicks, snares);
    assert(kicks > 100 && snares > 100);
    const std::vector<float> tpl = grooveTemplate(hits, tempo);
    std::printf("groove: step 1 %+.1f ms, step 3 (off-beat) %+.1f ms\n", tpl[0], tpl[2 * 3]);
    assert(std::fabs(tpl[0]) < 8 && tpl[2 * 3] > 20 && tpl[2 * 3] < 40);
    const std::vector<uint32_t> rows = groovePattern(hits, tempo);
    std::printf("pattern kick %04x snare %04x hat %04x\n", rows[0], rows[1], rows[2]);
    assert(rows[0] == 0x0101 && rows[1] == 0x1010);
    const std::vector<uint8_t> midi = grooveMidi(hits, tempo, false);
    const std::vector<uint8_t> midiQ = grooveMidi(hits, tempo, true);
    assert(midi.size() > 100 && midiQ.size() > 100 && midi[0] == 'M' && midi[1] == 'T');
    std::printf("groove MIDI: %zu bytes, quantized %zu bytes\n", midi.size(), midiQ.size());

    const std::vector<SongPart> parts = detectSongParts(song.data(), song.size(), kRate, tempo);
    const char* names[] = {"Intro", "Verse", "Chorus", "Bridge", "Outro", "Part"};
    for (const auto& p : parts)
        std::printf("part %-6s %6.1f - %6.1f s (group %d)\n", names[static_cast<int>(p.label)], p.start, p.end, p.group);
    assert(parts.size() == 4);
    for (size_t i = 1; i < 4; ++i) {
        const double expect = start + static_cast<double>(i) * 16 * 4 * beat;
        assert(std::fabs(parts[i].start - expect) < 0.1);
    }
    assert(parts[0].group == parts[2].group && parts[1].group == parts[3].group && parts[0].group != parts[1].group);
    assert(parts[1].label == PartLabel::Chorus && parts[0].label == PartLabel::Verse);

    // With the bar starts given (as the AI beat finder gives them), the same parts.
    {
        TempoInfo withBars = tempo;
        for (int b = 0; b < bars; ++b) withBars.downbeats.push_back(start + b * 4 * beat);
        const std::vector<SongPart> p2 = detectSongParts(song.data(), song.size(), kRate, withBars);
        assert(p2.size() == 4 && std::fabs(p2[2].start - (start + 32 * 4 * beat)) < 0.01);
        std::printf("parts from given bar starts: %zu\n", p2.size());
    }

    // Snap to the attack: 60 ms after a kick snaps back to it.
    const size_t kick = static_cast<size_t>((start + 8 * beat) * kRate);
    const size_t snapped = nearestAttack(drums.data(), drums.size(), kRate, kick + kRate * 6 / 100, kRate / 10);
    std::printf("attack snap: %+.1f ms from the kick\n", (static_cast<double>(snapped) - kick) * 1000.0 / kRate);
    assert(std::fabs(static_cast<double>(snapped) - static_cast<double>(kick)) < kRate * 0.01);

    std::printf("Music info tests passed\n");
    return 0;
}
