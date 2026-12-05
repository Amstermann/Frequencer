// Desktop test for DrumKit: a realistic groove (hats over kicks and snares, crash with a kick,
// ghost notes, fast fills on two toms) plus bleed.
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
std::vector<float> tom(double hz) {
    std::vector<float> v(static_cast<size_t>(0.45 * SR));
    double ph = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        const double t = static_cast<double>(i) / SR;
        ph += 2 * PI * (hz + 30 * std::exp(-t * 20)) / SR;
        v[i] = static_cast<float>((0.7 * std::sin(ph) + 0.05 * noise()) * std::exp(-t * 7));
    }
    return v;
}

// Share of energy above `hz` (above=true) or below it, via a simple 1024-point spectrum.
double share(const std::vector<float>& x, double hz, bool above) {
    double total = 0, part = 0;
    for (size_t pos = 0; pos + 1024 <= x.size() && pos < SR / 5; pos += 512) {
        for (int k = 1; k < 512; ++k) {
            double re = 0, im = 0;
            for (int i = 0; i < 1024; ++i) {
                const double w = 0.5 - 0.5 * std::cos(2 * PI * i / 1024);
                re += x[pos + i] * w * std::cos(2 * PI * k * i / 1024);
                im -= x[pos + i] * w * std::sin(2 * PI * k * i / 1024);
            }
            const double p = re * re + im * im;
            total += p;
            if ((k * SR / 1024.0 >= hz) == above) part += p;
        }
    }
    return total > 0 ? part / total : 0;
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
    // Kick and toms repeat exactly (same shape every hit); snare, hats and crash are noisy,
    // so every hit is a fresh one, like a real kit.
    const std::vector<float> kickT = kick(), highTom = tom(180), lowTom = tom(100);
    const size_t total = static_cast<size_t>(16 * 2.0 * SR + 2 * SR);
    std::vector<float> track(total, 0.0f);
    auto place = [&](const std::vector<float>& v, double sec, float gain) {
        const size_t at = static_cast<size_t>(sec * SR);
        for (size_t i = 0; i < v.size() && at + i < total; ++i) track[at + i] += v[i] * gain;
    };
    std::mt19937 vel(9);
    auto g = [&] { return std::uniform_real_distribution<float>(0.75f, 1.0f)(vel); };
    // A real groove at 120 BPM: hats on every 8th, also on top of kicks and snares; a
    // crash with a kick every 4 bars; ghost snares; tom fills on two different toms; and
    // a few kicks on their own (16th pushes).
    const double e8 = 0.25;
    for (int bar = 0; bar < 16; ++bar) {
        const double t0 = bar * 8 * e8;
        for (int k = 0; k < 8; ++k) {
            if (bar % 4 == 3 && k >= 6) continue;      // room for the fill
            if (!(bar % 4 == 0 && k == 0)) place(hat(), t0 + k * e8, 0.8f * g());
        }
        place(kickT, t0, g());                          // kick on the one (with hat or crash)
        if (bar % 4 == 0) place(crash(), t0, g());
        place(snare(), t0 + 2 * e8, g());
        place(kickT, t0 + 4 * e8, g());
        if (bar % 4 != 3) place(snare(), t0 + 6 * e8, g());
        place(snare(), t0 + 3.5 * e8, 0.2f * g());      // ghost note
        if (bar % 2 == 1) place(kickT, t0 + 5.5 * e8, g());  // kick alone on a 16th
        if (bar % 4 == 3) {                             // fill: high, high, low, low
            place(highTom, t0 + 6 * e8, g());
            place(highTom, t0 + 6.5 * e8, g());
            place(lowTom, t0 + 7 * e8, g());
            if (bar == 15) place(highTom, t0 + 7.5 * e8, g());
        }
    }
    // Bleed: a pad and noise underneath everything.
    for (size_t i = 0; i < total; ++i) {
        const double t = static_cast<double>(i) / SR;
        track[i] += static_cast<float>(0.08 * std::sin(2 * PI * 330 * t) + 0.06 * std::sin(2 * PI * 415 * t * 1.003)) +
                    0.02f * noise();
    }

    std::vector<float> seen;
    const DrumKit kit = buildDrumKit(track.data(), track.size(), SR, 0.5f, [&](float p) { seen.push_back(p); });
    // Progress for the loading bar: many steps, never backwards, 0 to 1.
    assert(seen.size() > 10 && seen.front() == 0.0f && seen.back() == 1.0f);
    for (size_t i = 1; i < seen.size(); ++i) assert(seen[i] >= seen[i - 1]);
    std::printf("drum kit progress: %zu updates\n", seen.size());
    for (int d = 0; d < kDrumCount; ++d) {
        double secs = static_cast<double>(kit.sounds[d].size()) / SR;
        std::printf("%-6s used %2d of %2d hits, %.2fs", names[d], kit.hits[d], kit.found[d], secs);
        if (!kit.sounds[d].empty()) {
            const auto& x = kit.sounds[d];
            std::printf("  >4k %.3f  <300 %.3f", share(x, 4000, true), share(x, 300, false));
        }
        std::printf("\n");
        assert(!kit.sounds[d].empty());
        float peak = 0;
        for (float v : kit.sounds[d]) peak = std::max(peak, std::fabs(v));
        assert(std::fabs(peak - 0.891f) < 0.01f);
    }

    // Best lag-shifted waveform match against a clean drum.
    auto match = [&](const std::vector<float>& rebuilt, std::vector<float> clean, Drum d) {
        cleanUpDrum(clean, SR, d);
        double best = -1;
        for (int lag = 0; lag < 2000; lag += 1) {
            if (static_cast<size_t>(lag) >= rebuilt.size()) break;
            std::vector<float> shifted(rebuilt.begin() + lag, rebuilt.end());
            best = std::max(best, corr(clean, shifted, clean.size()));
        }
        return best;
    };
    const auto& K = kit.sounds[0];
    const double kickMatch = match(K, kickT, Drum::Kick);
    std::vector<float> kickHat = kickT;  // what a single layered kick+hat hit sounds like
    const auto h = hat();
    for (size_t i = 0; i < h.size(); ++i) kickHat[i] += 0.8f * h[i];
    std::printf("kick match %.3f (one kick+hat hit would be %.3f)\n", kickMatch, match(kickHat, kickT, Drum::Kick));
    assert(kickMatch > 0.95);
    assert(share(K, 4000, true) < 0.01);         // no hat in the kick

    // Tom: the fills hit two different toms, fast, each on the tail of the one before.
    // The rebuilt tom must be the one played most (high tom), cleaner than any single hit,
    // and ring out fully even though every hit was cut short by the next one.
    const auto& T = kit.sounds[4];
    const std::vector<float> T100(T.begin(), T.begin() + std::min<long>(SR / 10, static_cast<long>(T.size())));
    const double hi = match(T100, highTom, Drum::Tom), lo = match(T100, lowTom, Drum::Tom);
    std::vector<float> raw(track.begin() + static_cast<long>(7.5 * SR) - 300, track.begin() + static_cast<long>(7.5 * SR) + SR / 8);
    const double rawHi = match(raw, highTom, Drum::Tom);
    std::printf("tom: high tom %.3f, low tom %.3f, one raw fill hit %.3f, length %.2fs\n", hi, lo, rawHi,
                static_cast<double>(T.size()) / SR);
    assert(hi > 0.93 && hi > rawHi && lo < 0.3);
    assert(T.size() > static_cast<size_t>(0.35 * SR));  // rings out, not cut off at 0.12 s

    // Crash: rings on although every crash was cut short by the beat after it.
    assert(kit.sounds[3].size() > static_cast<size_t>(1.0 * SR));
    assert(share(kit.sounds[2], 300, false) < 0.01);  // no kick in the hi-hat
    assert(share(kit.sounds[3], 300, false) < 0.02);  // no kick in the crash
    assert(share(kit.sounds[1], 4000, true) > 0.2);   // the snare keeps its rattle
    std::printf("snare below 100 Hz: %.3f\n", share(kit.sounds[1], 100, false));
    assert(share(kit.sounds[1], 100, false) < 0.05);  // no kick in the snare

    // The user's own categories: kick hits moved to Tom, the rest left out. The kit's tom is
    // then built from those kick hits only (sounds like the kick), and nothing else is built.
    {
        std::vector<DrumHit> mine;
        for (DrumHit hh : kit.allHits) {
            hh.drum = hh.drum == 0 ? 4 : -1;
            mine.push_back(hh);
        }
        const DrumKit user = buildDrumKit(track.data(), track.size(), SR, 0.5f, nullptr, &mine);
        for (int d = 0; d < 4; ++d) assert(user.sounds[d].empty());
        assert(!user.sounds[4].empty());
        const double m = match(user.sounds[4], kickT, Drum::Tom);
        std::printf("user categories: kick hits put in Tom -> tom matches the kick %.3f (%d of %d hits)\n", m,
                    user.hits[4], user.found[4]);
        assert(m > 0.9 && user.found[4] == kit.found[0]);
    }

    // Empty input.
    const DrumKit none = buildDrumKit(nullptr, 0, SR, 0.5f);
    for (const auto& s : none.sounds) assert(s.empty());
    std::puts("DrumKit tests passed");
    return 0;
}
