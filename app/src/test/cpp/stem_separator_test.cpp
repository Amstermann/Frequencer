// Desktop test for StemSeparator.
// Build: g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/stem_separator_test.cpp app/src/main/cpp/StemSeparator.cpp
#include <atomic>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <random>
#include <vector>

#include "StemSeparator.h"

namespace {
constexpr int SR = 44100;
constexpr double PI = 3.14159265358979323846;

double energy(const std::vector<float>& v) {
    double e = 0;
    for (float x : v) e += static_cast<double>(x) * x;
    return e;
}
// Correlation-based share of `part` found in `stem`: <stem, part> / <part, part>.
double share(const std::vector<float>& stem, const std::vector<float>& part) {
    double dot = 0;
    for (size_t i = 0; i < part.size(); ++i) dot += static_cast<double>(stem[i]) * part[i];
    return dot / energy(part);
}
}  // namespace

int main() {
    std::setvbuf(stdout, nullptr, _IONBF, 0);
    const size_t n = 4 * SR;
    std::vector<float> bassLine(n), melody(n), drums(n, 0.0f), mix(n);
    std::mt19937 rng(7);
    std::uniform_real_distribution<float> uni(-1, 1);
    for (size_t i = 0; i < n; ++i) {
        const double t = static_cast<double>(i) / SR;
        bassLine[i] = static_cast<float>(0.4 * std::sin(2 * PI * 65.4 * t));                       // C2
        melody[i] = static_cast<float>(0.25 * std::sin(2 * PI * 523.25 * t) + 0.15 * std::sin(2 * PI * 784 * t));
    }
    // Noise hits every 0.25 s, 30 ms each.
    for (double beat = 0.1; beat < 3.9; beat += 0.25) {
        const size_t at = static_cast<size_t>(beat * SR);
        for (size_t i = 0; i < static_cast<size_t>(0.03 * SR); ++i)
            drums[at + i] = 0.6f * uni(rng) * static_cast<float>(std::exp(-static_cast<double>(i) / SR * 80));
    }
    for (size_t i = 0; i < n; ++i) mix[i] = bassLine[i] + melody[i] + drums[i];

    float lastProgress = -1;
    const Stems s = separateStems(mix.data(), mix.size(), SR, [&](float p) {
        assert(p >= lastProgress);
        lastProgress = p;
    });
    assert(lastProgress == 1.0f);
    assert(s.drums.size() == n && s.bass.size() == n && s.other.size() == n);

    // The stems add back up to the mix.
    double err = 0;
    for (size_t i = 0; i < n; ++i) err += std::pow(s.drums[i] + s.bass[i] + s.other[i] - mix[i], 2);
    const double recon = 10 * std::log10(energy(mix) / (err + 1e-20));
    std::printf("reconstruction SNR: %.1f dB\n", recon);
    assert(recon > 40);

    struct { const char* name; const std::vector<float>& part; } parts[] = {
        {"drums", drums}, {"bass", bassLine}, {"melody", melody}};
    const std::vector<float>* stems[] = {&s.drums, &s.bass, &s.other};
    const char* stemNames[] = {"drums", "bass", "other"};
    for (int p = 0; p < 3; ++p) {
        std::printf("%-6s ->", parts[p].name);
        for (int k = 0; k < 3; ++k) std::printf("  %s %.2f", stemNames[k], share(*stems[k], parts[p].part));
        std::printf("\n");
        assert(share(*stems[p], parts[p].part) > 0.7);  // most of each part lands in its own stem
    }

    assert(separateStems(nullptr, 0, SR).drums.empty());
    // Stop: once cancel is set the separation gives up and returns empty stems.
    std::atomic<bool> cancel{false};
    float last = 0;
    const Stems stopped = separateStems(mix.data(), mix.size(), SR, [&](float p) {
        last = p;
        if (p > 0.2f) cancel.store(true);
    }, &cancel);
    assert(stopped.drums.empty() && stopped.bass.empty() && stopped.other.empty() && last < 0.6f);
    std::puts("stop works");
    std::puts("StemSeparator tests passed");
    return 0;
}
