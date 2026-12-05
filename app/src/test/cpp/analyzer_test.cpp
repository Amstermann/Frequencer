// Desktop test for the sound analyser with synthetic drums and notes.
// Build: g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/analyzer_test.cpp app/src/main/cpp/Analyzer.cpp
#include <cassert>
#include <cmath>
#include <cstdio>
#include <random>
#include <string>
#include <vector>

#include "Analyzer.h"

namespace {
constexpr int SR = 44100;
constexpr double PI = 3.14159265358979323846;
std::mt19937 rng(1);
float noise() { return std::uniform_real_distribution<float>(-1, 1)(rng); }

std::vector<float> kick() {  // 150 -> 50 Hz sweep, fast decay
    std::vector<float> v(static_cast<size_t>(0.4 * SR));
    double ph = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        const double t = static_cast<double>(i) / SR;
        ph += 2 * PI * (50 + 100 * std::exp(-t * 30)) / SR;
        v[i] = static_cast<float>(0.9 * std::sin(ph) * std::exp(-t * 8));
    }
    return v;
}
std::vector<float> hat() {  // high-passed noise, very short
    std::vector<float> v(static_cast<size_t>(0.08 * SR));
    float prev = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        const float nz = noise();
        v[i] = static_cast<float>(0.5 * (nz - prev) * std::exp(-static_cast<double>(i) / SR * 60));
        prev = nz;
    }
    return v;
}
std::vector<float> snare() {  // noise + 200 Hz body
    std::vector<float> v(static_cast<size_t>(0.25 * SR));
    for (size_t i = 0; i < v.size(); ++i) {
        const double t = static_cast<double>(i) / SR;
        v[i] = static_cast<float>((0.6 * noise() + 0.3 * std::sin(2 * PI * 200 * t)) * std::exp(-t * 18));
    }
    return v;
}
std::vector<float> tone(double hz, double seconds, double attack, double amp = 0.6) {  // saw-ish note
    std::vector<float> v(static_cast<size_t>(seconds * SR));
    for (size_t i = 0; i < v.size(); ++i) {
        const double t = static_cast<double>(i) / SR;
        const double env = std::min(1.0, t / attack) * std::min(1.0, (seconds - t) / 0.05);
        const double s = std::sin(2 * PI * hz * t) + 0.3 * std::sin(4 * PI * hz * t) + 0.1 * std::sin(6 * PI * hz * t);
        v[i] = static_cast<float>(amp * env * s / 1.4);
    }
    return v;
}
void append(std::vector<float>& out, const std::vector<float>& s, double gap) {
    out.insert(out.end(), s.begin(), s.end());
    out.insert(out.end(), static_cast<size_t>(gap * SR), 0.0f);
}
const char* name(SoundType t) {
    static const char* n[] = {"kick", "snare", "hihat", "subbass", "bass", "keys", "pad", "drone", "perc"};
    return n[static_cast<int>(t)];
}
}  // namespace

int main() {
    std::setvbuf(stdout, nullptr, _IONBF, 0);
    // Pitch detection on clean tones.
    for (double hz : {40.0, 55.0, 110.0, 261.63, 440.0, 1000.0}) {
        auto t = tone(hz, 0.5, 0.005);
        float clarity = 0;
        const float f = detectPitchYin(t.data() + 2000, t.size() - 2000, SR, &clarity);
        std::printf("pitch %.2f Hz -> %.2f (clarity %.2f)\n", hz, f, clarity);
        assert(std::fabs(f - hz) / hz < 0.01 && clarity > 0.8f);
    }

    // A little "song": kick, hat, snare, sub, bass, keys, pad, drone.
    struct Expect { double at; SoundType type; };
    std::vector<float> song;
    std::vector<Expect> expect;
    auto add = [&](const std::vector<float>& s, SoundType t, double gap) {
        expect.push_back({static_cast<double>(song.size()) / SR, t});
        append(song, s, gap);
    };
    add(kick(), SoundType::Kick, 0.2);
    add(hat(), SoundType::HiHat, 0.2);
    add(snare(), SoundType::Snare, 0.2);
    add(tone(45, 0.8, 0.01), SoundType::SubBass, 0.2);
    add(tone(110, 0.8, 0.01), SoundType::Bass, 0.2);
    add(tone(523.25, 0.6, 0.005), SoundType::Keys, 0.2);
    add(tone(440, 2.5, 0.4, 0.5), SoundType::Pad, 0.2);
    add(tone(220, 5.0, 0.5, 0.5), SoundType::Drone, 0.2);

    const auto chops = analyzeSound(song.data(), song.size(), SR, 0.5f, 0, song.size());
    std::printf("found %zu chops (expected %zu)\n", chops.size(), expect.size());
    int typeErrors = 0;
    for (const auto& c : chops) {
        std::printf("  %6.3fs-%6.3fs %-7s pitch %7.1f clar %.2f cent %6.0f flat %.2f low %.2f att %.3f\n",
                    static_cast<double>(c.start) / SR, static_cast<double>(c.end) / SR, name(c.type),
                    c.pitchHz, c.clarity, c.centroidHz, c.flatness, c.lowRatio, c.attackSeconds);
    }
    assert(chops.size() == expect.size());
    for (size_t i = 0; i < chops.size(); ++i) {
        const double startErr = std::fabs(static_cast<double>(chops[i].start) / SR - expect[i].at);
        assert(startErr < 0.02);  // onset within 20 ms
        if (chops[i].type != expect[i].type) {
            std::printf("  MISMATCH chop %zu: got %s, expected %s\n", i, name(chops[i].type), name(expect[i].type));
            ++typeErrors;
        }
    }
    assert(typeErrors == 0);

    // Chop amount: a fast roll of hats gives more chops at higher sensitivity.
    std::vector<float> roll;
    for (int i = 0; i < 16; ++i) append(roll, hat(), 0.045);  // ~8 hits per second
    const auto few = analyzeSound(roll.data(), roll.size(), SR, 0.0f, 0, roll.size());
    const auto many = analyzeSound(roll.data(), roll.size(), SR, 1.0f, 0, roll.size());
    std::printf("hat roll: %zu chops at 0, %zu at 1\n", few.size(), many.size());
    assert(many.size() > few.size() && many.size() >= 14);

    // Range: only the part between the locators is analysed.
    const size_t from = static_cast<size_t>(expect[4].at * SR) - 100;
    const size_t to = static_cast<size_t>(expect[6].at * SR) - 100;
    const auto part = analyzeSound(song.data(), song.size(), SR, 0.5f, from, to);
    assert(part.size() == 2 && part[0].type == SoundType::Bass && part[1].type == SoundType::Keys);

    // Drums over a sustained pad: the hits must still be found.
    std::vector<float> mix = tone(330, 4.2, 0.3, 0.3);
    const auto k = kick();
    const auto h = hat();
    for (int beat = 0; beat < 8; ++beat) {
        const auto& hit = beat % 2 == 0 ? k : h;
        const size_t at = static_cast<size_t>((0.5 + beat * 0.45) * SR);
        for (size_t i = 0; i < hit.size() && at + i < mix.size(); ++i) mix[at + i] += hit[i];
    }
    const auto mixed = analyzeSound(mix.data(), mix.size(), SR, 0.5f, 0, mix.size());
    int kicks = 0, hats = 0;
    for (const auto& c : mixed) {
        kicks += c.type == SoundType::Kick;
        hats += c.type == SoundType::HiHat;
    }
    std::printf("drums over pad: %zu chops, %d kicks, %d hats\n", mixed.size(), kicks, hats);
    assert(mixed.size() >= 9);  // pad start + 8 hits

    // Progress for the loading bar: starts at 0, only goes up, ends at 1.
    std::vector<float> seen;
    analyzeSound(mix.data(), mix.size(), SR, 0.5f, 0, mix.size(), false, [&](float p) { seen.push_back(p); });
    assert(seen.size() >= 3 && seen.front() == 0.0f && seen.back() == 1.0f);
    for (size_t i = 1; i < seen.size(); ++i) assert(seen[i] >= seen[i - 1]);
    std::printf("analyse progress: %zu updates\n", seen.size());

    // Silence and empty input.
    std::vector<float> silence(SR, 0.0f);
    assert(analyzeSound(silence.data(), silence.size(), SR, 0.5f, 0, silence.size()).empty());
    assert(analyzeSound(nullptr, 0, SR, 0.5f, 0, 0).empty());

    std::puts("Analyzer tests passed");
    return 0;
}
