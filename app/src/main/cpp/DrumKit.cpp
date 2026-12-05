#include "DrumKit.h"

#include <algorithm>
#include <cmath>
#include <numeric>

#include "Analyzer.h"

namespace {

constexpr int kMaxHits = 16;  // more adds little once bleed has averaged out

int drumIndex(SoundType t) {
    switch (t) {
        case SoundType::Kick: return static_cast<int>(Drum::Kick);
        case SoundType::Snare: return static_cast<int>(Drum::Snare);
        case SoundType::HiHat: return static_cast<int>(Drum::HiHat);
        case SoundType::Crash: return static_cast<int>(Drum::Crash);
        case SoundType::Tom: return static_cast<int>(Drum::Tom);
        default: return -1;
    }
}

float peakOf(const float* x, size_t n) {
    float m = 0;
    for (size_t i = 0; i < n; ++i) m = std::max(m, std::fabs(x[i]));
    return m;
}

// Lag (in samples, within ±maxLag) that best lines `hit` up with `ref` over their attacks.
int bestLag(const std::vector<float>& ref, const float* hit, size_t hitLen, int maxLag) {
    const size_t win = std::min<size_t>({ref.size(), hitLen, 2048});
    double best = -1e30;
    int bestL = 0;
    for (int lag = -maxLag; lag <= maxLag; ++lag) {
        double dot = 0;
        for (size_t i = 0; i < win; ++i) {
            const long j = static_cast<long>(i) + lag;
            if (j < 0 || static_cast<size_t>(j) >= hitLen) continue;
            dot += static_cast<double>(ref[i]) * hit[j];
        }
        if (dot > best) {
            best = dot;
            bestL = lag;
        }
    }
    return bestL;
}

}  // namespace

void cleanUpDrum(std::vector<float>& x, int sampleRate, Drum drum) {
    if (x.empty()) return;

    // 1. High-pass: removes DC and low rumble/bleed below where this drum lives.
    float cutoff = 30.0f;
    switch (drum) {
        case Drum::Kick: cutoff = 25.0f; break;
        case Drum::Tom: cutoff = 50.0f; break;
        case Drum::Snare: cutoff = 80.0f; break;
        case Drum::Crash: cutoff = 200.0f; break;
        case Drum::HiHat: cutoff = 300.0f; break;
    }
    for (int pass = 0; pass < 2; ++pass) {  // two passes: 12 dB/octave
        const float rc = 1.0f / (2.0f * 3.14159265f * cutoff);
        const float dt = 1.0f / static_cast<float>(sampleRate);
        const float a = rc / (rc + dt);
        float prevIn = x[0], prevOut = 0.0f;
        for (float& v : x) {
            const float out = a * (prevOut + v - prevIn);
            prevIn = v;
            prevOut = out;
            v = out;
        }
    }

    // 2. Cut the tail where it falls 60 dB below the peak (noise floor), with a short fade.
    const float peak = peakOf(x.data(), x.size());
    if (peak <= 0) return;
    const size_t block = static_cast<size_t>(0.005 * sampleRate) + 1;
    size_t end = x.size();
    while (end > block) {
        if (peakOf(x.data() + end - block, block) > peak * 0.001f) break;
        end -= block;
    }
    x.resize(end);
    const size_t fadeOut = std::min(x.size(), static_cast<size_t>(0.010 * sampleRate));
    for (size_t i = 0; i < fadeOut; ++i)
        x[x.size() - 1 - i] *= static_cast<float>(i) / static_cast<float>(fadeOut);

    // 3. 1 ms fade-in so it never clicks on trigger.
    const size_t fadeIn = std::min(x.size(), static_cast<size_t>(0.001 * sampleRate));
    for (size_t i = 0; i < fadeIn; ++i) x[i] *= static_cast<float>(i) / static_cast<float>(fadeIn);

    // 4. Level: peak at -1 dBFS so every pad plays equally loud and full.
    const float p = peakOf(x.data(), x.size());
    if (p > 0) {
        const float g = 0.891f / p;
        for (float& v : x) v *= g;
    }
}

DrumKit buildDrumKit(const float* samples, size_t numSamples, int sampleRate, float sensitivity) {
    DrumKit kit;
    if (!samples || numSamples == 0 || sampleRate <= 0) return kit;
    const std::vector<Chop> chops =
        analyzeSound(samples, numSamples, sampleRate, sensitivity, 0, numSamples, /*drumsOnly=*/true);

    for (int d = 0; d < kDrumCount; ++d) {
        std::vector<const Chop*> hits;
        for (const Chop& c : chops)
            if (drumIndex(c.type) == d) hits.push_back(&c);
        if (hits.empty()) continue;

        // Loudest hits first: they carry the drum best relative to the bleed.
        std::sort(hits.begin(), hits.end(), [&](const Chop* a, const Chop* b) {
            return peakOf(samples + a->start, a->end - a->start) > peakOf(samples + b->start, b->end - b->start);
        });
        if (hits.size() > kMaxHits) hits.resize(kMaxHits);

        // Length: the median hit length, capped (crashes ring longest).
        std::vector<size_t> lengths;
        for (const Chop* h : hits) lengths.push_back(h->end - h->start);
        std::nth_element(lengths.begin(), lengths.begin() + static_cast<long>(lengths.size() / 2), lengths.end());
        const double maxSec = d == static_cast<int>(Drum::Crash) ? 3.0 : 1.2;
        const size_t len = std::clamp(lengths[lengths.size() / 2], static_cast<size_t>(0.05 * sampleRate),
                                      static_cast<size_t>(maxSec * sampleRate));

        // Reference: the loudest hit. Every other hit is lined up to it and gain-matched.
        const Chop* first = hits[0];
        std::vector<float> ref(samples + first->start,
                               samples + first->start + std::min(len, first->end - first->start));
        const float refPeak = peakOf(ref.data(), ref.size());
        std::vector<double> sum(len, 0.0);
        std::vector<int> count(len, 0);
        const int maxLag = static_cast<int>(0.005 * sampleRate);
        for (const Chop* h : hits) {
            const size_t avail = h->end - h->start;
            const int lag = h == first ? 0 : bestLag(ref, samples + h->start, avail, maxLag);
            const float g = refPeak / std::max(1e-6f, peakOf(samples + h->start, avail));
            for (size_t i = 0; i < len; ++i) {
                const long j = static_cast<long>(h->start) + static_cast<long>(i) + lag;
                // Only up to this hit's own end: after that comes the next hit.
                if (j < static_cast<long>(h->start) || j >= static_cast<long>(h->end)) continue;
                sum[i] += static_cast<double>(samples[j]) * g;
                ++count[i];
            }
        }
        std::vector<float> out(len);
        for (size_t i = 0; i < len; ++i) out[i] = count[i] ? static_cast<float>(sum[i] / count[i]) : 0.0f;

        cleanUpDrum(out, sampleRate, static_cast<Drum>(d));
        kit.sounds[d] = std::move(out);
        kit.hits[d] = static_cast<int>(hits.size());
    }
    return kit;
}
