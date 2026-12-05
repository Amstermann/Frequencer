// Desktop test for DrumKit with a synthetic drum track plus bleed.
// Build: g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/drum_kit_test.cpp app/src/main/cpp/DrumKit.cpp app/src/main/cpp/Analyzer.cpp
#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <random>
#include <vector>

#include "Analyzer.h"
#include "DrumKit.h"

namespace {
constexpr int SR = 44100;
constexpr double PI = 3.14159265358979323846;
std::mt19937 rng(3);
float noise() { return std::uniform_real_distribution<float>(-1, 1)(rng); }

std::vector<float> kick() {
    std::vector<float> v(static_cast<size_t>(0.35 * SR));
    double ph = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        const double t = static_cast<double>(i) / SR;
        ph += 2 * PI * (55 + 90 * std::exp(-t * 40)) / SR;
        v[i] = static_cast<float>(0.9 * std::sin(ph) * std::exp(-t * 9));
    }
    return v;
}
std::vector<float> snare() {
    std::vector<float> v(static_cast<size_t>(0.25 * SR));
    for (size_t i = 0; i < v.size(); ++i) {
        const double t = static_cast<double>(i) / SR;
        v[i] = static_cast<float>((0.6 * noise() + 0.3 * std::sin(2 * PI * 190 * t)) * std::exp(-t * 18));
    }
    return v;
}
std::vector<float> hat() {
    std::vector<float> v(static_cast<size_t>(0.07 * SR));
    float prev = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        const float n = noise();
        v[i] = static_cast<float>(0.45 * (n - prev) * std::exp(-static_cast<double>(i) / SR * 60));
        prev = n;
    }
    return v;
}
std::vector<float> crash() {
    std::vector<float> v(static_cast<size_t>(1.6 * SR));
    float prev = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        const float n = noise();
        v[i] = static_cast<float>(0.5 * (n - prev) * std::exp(-static_cast<double>(i) / SR * 2.5));
        prev = n;
    }
    return v;
}
std::vector<float> tom() {
    std::vector<float> v(static_cast<size_t>(0.45 * SR));
    double ph = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        const double t = static_cast<double>(i) / SR;
        ph += 2 * PI * (130 + 30 * std::exp(-t * 20)) / SR;
        v[i] = static_cast<float>((0.7 * std::sin(ph) + 0.05 * noise()) * std::exp(-t * 7));
    }
    return v;
}

// Normalised correlation of a and b over the first n samples (1 = identical shape).
double corr(const std::vector<float>& a, const std::vector<float>& b, size_t n) {
    n = std::min({n, a.size(), b.size()});
    double ab = 0, aa = 0, bb = 0;
    for (size_t i = 0; i < n; ++i) {
        ab += static_cast<double>(a[i]) * b[i];
        aa += static_cast<double>(a[i]) * a[i];
        bb += static_cast<double>(b[i]) * b[i];
    }
    return ab / std::sqrt(aa * bb + 1e-30);
}
const char* names[] = {"kick", "snare", "hihat", "crash", "tom"};
}  // namespace

int main() {
    std::setvbuf(stdout, nullptr, _IONBF, 0);
    // Templates are fixed per drum (same seed per drum => same sound every hit, as in a real kit).
    const std::vector<float> templ[kDrumCount] = {kick(), snare(), hat(), crash(), tom()};

    // 16 bars of a simple beat with a crash every 4 bars and tom fills; 120 BPM, 8ths.
    const double eighth = 0.25;
    const size_t total = static_cast<size_t>(16 * 8 * eighth * SR + 2 * SR);
    std::vector<float> track(total, 0.0f);
    std::vector<size_t> firstHit(kDrumCount, 0);
    auto place = [&](int d, double sec) {
        const size_t at = static_cast<size_t>(sec * SR);
        if (!firstHit[d]) firstHit[d] = at;
        for (size_t i = 0; i < templ[d].size() && at + i < total; ++i) track[at + i] += templ[d][i];
    };
    for (int bar = 0; bar < 16; ++bar) {
        const double t0 = bar * 8 * eighth;
        if (bar % 4 == 0) place(3, t0);                 // crash on the one
        else place(0, t0);                             // kick on the one
        place(2, t0 + 1 * eighth);
        place(1, t0 + 2 * eighth);
        place(2, t0 + 3 * eighth);
        place(0, t0 + 4 * eighth);
        place(2, t0 + 5 * eighth);
        place(1, t0 + 6 * eighth);
        if (bar % 2 == 1) place(4, t0 + 7 * eighth);    // tom fill
        else place(2, t0 + 7 * eighth);
    }
    // Bleed: a pad and noise underneath everything, different under every hit.
    for (size_t i = 0; i < total; ++i) {
        const double t = static_cast<double>(i) / SR;
        track[i] += static_cast<float>(0.08 * std::sin(2 * PI * 330 * t) + 0.06 * std::sin(2 * PI * 415 * t * 1.003)) +
                    0.02f * noise();
    }

    const DrumKit kit = buildDrumKit(track.data(), track.size(), SR, 0.5f);
    for (int d = 0; d < kDrumCount; ++d) {
        assert(!kit.sounds[d].empty());
        // Compare the clean drum, a single raw hit (with bleed) and the rebuilt drum,
        // all through the same cleanup so only the content differs.
        std::vector<float> clean = templ[d];
        cleanUpDrum(clean, SR, static_cast<Drum>(d));
        std::vector<float> single(track.begin() + static_cast<long>(firstHit[d]),
                                  track.begin() + static_cast<long>(firstHit[d] + templ[d].size()));
        cleanUpDrum(single, SR, static_cast<Drum>(d));
        // Rebuilt may start up to the onset pre-roll early; align by best lag first.
        const auto& rebuilt = kit.sounds[d];
        double best = -1;
        for (int lag = 0; lag < 2000; ++lag) {
            std::vector<float> shifted(rebuilt.begin() + std::min<long>(lag, static_cast<long>(rebuilt.size())), rebuilt.end());
            best = std::max(best, corr(clean, shifted, clean.size()));
        }
        const double single1 = corr(clean, single, clean.size());
        float peak = 0;
        for (float v : rebuilt) peak = std::max(peak, std::fabs(v));
        std::printf("%-6s hits %2d  match: rebuilt %.3f vs single hit %.3f  peak %.3f  len %.2fs\n", names[d],
                    kit.hits[d], best, single1, peak, static_cast<double>(rebuilt.size()) / SR);
        assert(kit.hits[d] >= 4);
        assert(best > 0.9);                 // rebuilt drum matches the real drum
        assert(best >= single1 - 0.01);     // and at least as well as any single bled hit
        assert(std::fabs(peak - 0.891f) < 0.01f);
    }

    // Empty input.
    const DrumKit none = buildDrumKit(nullptr, 0, SR, 0.5f);
    for (const auto& s : none.sounds) assert(s.empty());
    std::puts("DrumKit tests passed");
    return 0;
}
