#include "StemSeparator.h"

#include <algorithm>
#include <cmath>
#include <complex>

#include "Fft.h"

namespace {
constexpr int kN = 2048;       // FFT size
constexpr int kHop = kN / 4;   // 75% overlap
constexpr int kBins = kN / 2 + 1;
constexpr int kHalf = 8;       // median half-width: 17 frames / 17 bins
constexpr int kRing = 2 * kHalf + 1;
constexpr double kPi = 3.14159265358979323846;

float median(std::vector<float>& v) {
    auto mid = v.begin() + static_cast<long>(v.size() / 2);
    std::nth_element(v.begin(), mid, v.end());
    return *mid;
}
}  // namespace

Stems separateStems(const float* samples, size_t numSamples, int sampleRate,
                    const std::function<void(float)>& progress,
                    const std::atomic<bool>* cancel) {
    Stems out;
    if (numSamples == 0 || sampleRate <= 0) return out;

    // Pad so every sample is covered by full windows.
    const size_t padded = numSamples + 2 * kN;
    auto at = [&](long i) -> float {
        const long j = i - kN;
        return j >= 0 && static_cast<size_t>(j) < numSamples ? samples[j] : 0.0f;
    };
    const size_t frames = (padded - kN) / kHop + 1;

    std::vector<float> window(kN);
    for (int i = 0; i < kN; ++i) window[i] = static_cast<float>(0.5 - 0.5 * std::cos(2 * kPi * i / kN));
    // Hann analysis + Hann synthesis at 75% overlap sums to 1.5.
    const float olaScale = 1.0f / 1.5f;

    // Crossover between bass and other: full bass below 150 Hz, none above 250 Hz.
    std::vector<float> bassWeight(kBins);
    for (int b = 0; b < kBins; ++b) {
        const float hz = static_cast<float>(b) * sampleRate / kN;
        bassWeight[b] = std::clamp((250.0f - hz) / 100.0f, 0.0f, 1.0f);
    }

    std::vector<float> drums(padded, 0.0f), bass(padded, 0.0f), other(padded, 0.0f);
    std::vector<std::vector<std::complex<float>>> spec(kRing, std::vector<std::complex<float>>(kBins));
    std::vector<std::vector<float>> mag(kRing, std::vector<float>(kBins));
    std::vector<std::complex<float>> buf(kN), d(kN), bs(kN), ot(kN);
    std::vector<float> tmp;
    tmp.reserve(kRing);

    for (size_t t = 0; t < frames + kHalf; ++t) {
        if (t < frames) {
            // Analyse frame t into the ring.
            const long start = static_cast<long>(t * kHop);
            for (int i = 0; i < kN; ++i) buf[i] = {at(start + i) * window[i], 0.0f};
            fft(buf);
            auto& s = spec[t % kRing];
            auto& m = mag[t % kRing];
            for (int b = 0; b < kBins; ++b) {
                s[b] = buf[b];
                m[b] = std::abs(buf[b]);
            }
        }
        if (t < static_cast<size_t>(kHalf)) continue;
        const size_t c = t - kHalf;  // frame being separated: has kHalf frames on each side
        if (c >= frames) break;
        const auto& s = spec[c % kRing];
        const auto& m = mag[c % kRing];
        const size_t f0 = c >= static_cast<size_t>(kHalf) ? c - kHalf : 0;
        const size_t f1 = std::min(frames - 1, c + kHalf);

        for (int b = 0; b < kBins; ++b) {
            // Harmonic: steady over time. Percussive: spread over frequency.
            tmp.clear();
            for (size_t f = f0; f <= f1; ++f) tmp.push_back(mag[f % kRing][b]);
            const float h = median(tmp);
            tmp.clear();
            for (int k = std::max(0, b - kHalf); k <= std::min(kBins - 1, b + kHalf); ++k) tmp.push_back(m[k]);
            const float p = median(tmp);

            const float h2 = h * h, p2 = p * p;
            const float harmonic = h2 + p2 > 1e-20f ? h2 / (h2 + p2) : 0.5f;  // soft (Wiener) mask
            const std::complex<float> x = s[b];
            d[b] = x * (1.0f - harmonic);
            bs[b] = x * harmonic * bassWeight[b];
            ot[b] = x * harmonic * (1.0f - bassWeight[b]);
        }
        // Real signal: mirror to the negative frequencies, then inverse FFT and overlap-add.
        const long start = static_cast<long>(c * kHop);
        for (auto* v : {&d, &bs, &ot}) {
            for (int b = 1; b < kBins - 1; ++b) (*v)[kN - b] = std::conj((*v)[b]);
            ifft(*v);
        }
        for (int i = 0; i < kN; ++i) {
            const size_t idx = static_cast<size_t>(start + i);
            if (idx >= padded) break;
            const float w = window[i] * olaScale;
            drums[idx] += d[i].real() * w;
            bass[idx] += bs[i].real() * w;
            other[idx] += ot[i].real() * w;
        }
        if (progress && c % 64 == 0) progress(static_cast<float>(c) / static_cast<float>(frames));
        if (cancel && c % 64 == 0 && cancel->load()) return Stems{};
    }

    out.drums.assign(drums.begin() + kN, drums.begin() + kN + static_cast<long>(numSamples));
    out.bass.assign(bass.begin() + kN, bass.begin() + kN + static_cast<long>(numSamples));
    out.other.assign(other.begin() + kN, other.begin() + kN + static_cast<long>(numSamples));
    if (progress) progress(1.0f);
    return out;
}
