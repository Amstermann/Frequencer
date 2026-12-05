#include "DrumKit.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <numeric>

#include "Analyzer.h"
#include "Fft.h"

namespace {

constexpr int kMaxHits = 16;  // more adds little once bleed has averaged out
constexpr float kGroup = 0.8f;   // fingerprint similarity to join a group of alike hits
constexpr float kMatch = 0.85f;  // fingerprint similarity a hit needs to the reference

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


// ---- Fingerprints: how a hit's spectrum looks over its first 200 ms. ----
constexpr int kFftN = 1024;
constexpr int kHopN = 256;
constexpr int kBands = 24;
constexpr int kSlices = 3;  // 0-30 ms (attack), 30-90 ms (body), 90-200 ms (decay)
constexpr int kPrint = kBands * kSlices;

struct Hit {
    const Chop* chop = nullptr;
    std::array<float, kPrint> print{};   // log band energies, mean removed
    std::array<double, kBands> bandEnergy{};  // over the first 90 ms, for purity
    double highAttack = 0, highTail = 0;      // energy above 5 kHz at 0-30 ms and 90-200 ms
    float peak = 0;
    float before = 0;  // level just before the hit (a previous hit still ringing), vs peak
    int label = -1;
};

const std::vector<float>& hannWindow() {
    static const std::vector<float> w = [] {
        std::vector<float> v(kFftN);
        for (int i = 0; i < kFftN; ++i) v[i] = 0.5f - 0.5f * std::cos(2.0f * 3.14159265f * i / kFftN);
        return v;
    }();
    return w;
}

float bandEdge(int b, int sr) {
    const float top = std::min(16000.0f, sr * 0.5f);
    return 40.0f * std::pow(top / 40.0f, static_cast<float>(b) / kBands);
}

// Bleed floor of the whole track: per band, the energy of a quiet frame (20th percentile).
// It is taken off every hit so a pad or hum under the drums doesn't decide what a hit is.
struct Floor {
    std::array<double, kBands> band{};  // energy per fingerprint band
    std::vector<float> bin;             // magnitude per FFT bin (kFftN frames, Hann)
};

Floor bleedFloor(const float* x, size_t len, int sr) {
    const auto& win = hannWindow();
    std::vector<std::array<double, kBands>> frames;
    std::vector<std::vector<float>> binMags(kFftN / 2 + 1);
    std::vector<std::complex<float>> buf(kFftN);
    const size_t step = std::max<size_t>(kFftN, len / 4000);  // at most ~4000 frames
    for (size_t pos = 0; pos + kFftN <= len; pos += step) {
        for (int i = 0; i < kFftN; ++i) buf[i] = {x[pos + i] * win[i], 0.0f};
        fft(buf);
        for (int k = 0; k <= kFftN / 2; ++k) binMags[k].push_back(std::abs(buf[k]));
        std::array<double, kBands> e{};
        int b = 0;
        for (int k = 1; k < kFftN / 2; ++k) {
            const float hz = static_cast<float>(k) * sr / kFftN;
            if (hz < bandEdge(0, sr)) continue;
            while (b < kBands - 1 && hz >= bandEdge(b + 1, sr)) ++b;
            if (hz >= bandEdge(kBands, sr)) break;
            e[b] += std::norm(buf[k]);
        }
        frames.push_back(e);
    }
    Floor floor;
    floor.bin.assign(kFftN / 2 + 1, 0.0f);
    if (frames.empty()) return floor;
    std::vector<double> v(frames.size());
    for (int b = 0; b < kBands; ++b) {
        for (size_t f = 0; f < frames.size(); ++f) v[f] = frames[f][b];
        std::nth_element(v.begin(), v.begin() + static_cast<long>(v.size() / 5), v.end());
        floor.band[b] = v[v.size() / 5];
    }
    for (int k = 0; k <= kFftN / 2; ++k) {
        auto& m = binMags[k];
        std::nth_element(m.begin(), m.begin() + static_cast<long>(m.size() / 5), m.end());
        floor.bin[k] = m[m.size() / 5];
    }
    return floor;
}

Hit fingerprint(const float* x, const Chop& c, int sr, const Floor& floor) {
    Hit h;
    h.chop = &c;
    h.peak = peakOf(x + c.start, c.end - c.start);
    const size_t pre = std::min<size_t>(c.start, static_cast<size_t>(0.02 * sr));
    h.before = h.peak > 0 ? peakOf(x + c.start - pre, pre) / h.peak : 0.0f;
    const auto& win = hannWindow();
    const double sliceEnd[kSlices] = {0.03, 0.09, 0.2};
    std::array<double, kPrint> e{};
    std::vector<std::complex<float>> buf(kFftN);
    const size_t len = c.end - c.start;
    for (size_t pos = 0; pos < len && pos < static_cast<size_t>(0.2 * sr); pos += kHopN) {
        const double t = static_cast<double>(pos) / sr;
        const int slice = t < sliceEnd[0] ? 0 : (t < sliceEnd[1] ? 1 : 2);
        for (int i = 0; i < kFftN; ++i) {
            const size_t j = pos + static_cast<size_t>(i);
            buf[i] = {j < len ? x[c.start + j] * win[i] : 0.0f, 0.0f};
        }
        fft(buf);
        std::array<double, kBands> fe{};
        int b = 0;
        for (int k = 1; k < kFftN / 2; ++k) {
            const float hz = static_cast<float>(k) * sr / kFftN;
            if (hz < bandEdge(0, sr)) continue;
            while (b < kBands - 1 && hz >= bandEdge(b + 1, sr)) ++b;
            if (hz >= bandEdge(kBands, sr)) break;
            fe[b] += std::norm(buf[k]);
        }
        for (b = 0; b < kBands; ++b) {
            const double p = std::max(0.0, fe[b] - 2.0 * floor.band[b]);  // what's above the bleed
            e[slice * kBands + b] += p;
            if (slice < 2) h.bandEnergy[b] += p;
            if (bandEdge(b, sr) >= 5000) (slice == 0 ? h.highAttack : h.highTail) += p;
        }
    }
    double mean = 0;
    for (int i = 0; i < kPrint; ++i) {
        h.print[i] = static_cast<float>(10.0 * std::log10(e[i] + 1e-12));
        mean += h.print[i];
    }
    mean /= kPrint;
    // Floor at 60 dB below the loudest cell so silence doesn't dominate the comparison.
    const float top = *std::max_element(h.print.begin(), h.print.end());
    for (float& v : h.print) v = std::max(v, top - 60.0f) - static_cast<float>(mean);
    return h;
}

// How alike two hits sound: correlation of their fingerprints over the first 90 ms
// (1 = same). The decay slice is left out: a hit is often cut short by the next one.
constexpr int kCompare = 2 * kBands;
float similarity(const Hit& a, const Hit& b) {
    double ma = 0, mb = 0;
    for (int i = 0; i < kCompare; ++i) {
        ma += a.print[i];
        mb += b.print[i];
    }
    ma /= kCompare;
    mb /= kCompare;
    double ab = 0, aa = 0, bb = 0;
    for (int i = 0; i < kCompare; ++i) {
        const double x = a.print[i] - ma, y = b.print[i] - mb;
        ab += x * y;
        aa += x * x;
        bb += y * y;
    }
    return static_cast<float>(ab / std::sqrt(aa * bb + 1e-12));
}

// Share of a hit's energy where this drum shouldn't have much: high end in a kick or tom
// means a hat or cymbal was hit too; low end in a hat or cymbal means a kick was.
float foreignShare(const Hit& h, Drum d, int sr) {
    float lo = 0, hi = 1e9f;  // the foreign range
    switch (d) {
        case Drum::Kick: lo = 4000; break;
        case Drum::Tom: lo = 5000; break;
        case Drum::Snare: hi = 90; break;
        case Drum::HiHat: hi = 300; break;
        case Drum::Crash: hi = 200; break;
    }
    double total = 0, foreign = 0;
    for (int b = 0; b < kBands; ++b) {
        const float mid = std::sqrt(bandEdge(b, sr) * bandEdge(b + 1, sr));
        total += h.bandEnergy[b];
        if (mid >= lo && mid < hi) foreign += h.bandEnergy[b];
    }
    return total > 0 ? static_cast<float>(foreign / total) : 0.0f;
}

// Combines hits whose waveforms differ (noisy drums): median magnitude per frequency
// and time across all hits, with the phase of the reference, back to a waveform.
// The track's steady bleed (`floor`, scaled by each hit's level match) is taken off first.
std::vector<float> spectralMedian(const std::vector<std::vector<float>>& hits, const std::vector<float>& gains,
                                  const Floor& floor, size_t len) {
    const auto& win = hannWindow();
    std::vector<float> out(len, 0.0f), norm(len, 0.0f);
    std::vector<std::complex<float>> ref(kFftN), buf(kFftN);
    std::vector<std::vector<float>> mags(kFftN / 2 + 1, std::vector<float>(hits.size()));
    for (size_t pos = 0; pos < len; pos += kHopN) {
        for (size_t h = 0; h < hits.size(); ++h) {
            for (int i = 0; i < kFftN; ++i) {
                const size_t j = pos + static_cast<size_t>(i);
                buf[i] = {j < hits[h].size() ? hits[h][j] * win[i] : 0.0f, 0.0f};
            }
            fft(buf);
            if (h == 0) ref = buf;
            for (int k = 0; k <= kFftN / 2; ++k)
                mags[k][h] = std::max(0.0f, std::abs(buf[k]) - 1.5f * gains[h] * floor.bin[k]);
        }
        for (int k = 0; k <= kFftN / 2; ++k) {
            auto& m = mags[k];
            std::nth_element(m.begin(), m.begin() + static_cast<long>(m.size() / 2), m.end());
            const float med = m[m.size() / 2];
            const float r = std::abs(ref[k]);
            const std::complex<float> v = r > 1e-12f ? ref[k] * (med / r) : std::complex<float>(0, 0);
            buf[k] = v;
            if (k > 0 && k < kFftN / 2) buf[kFftN - k] = std::conj(v);
        }
        ifft(buf);
        for (int i = 0; i < kFftN; ++i) {
            const size_t j = pos + static_cast<size_t>(i);
            if (j >= len) break;
            out[j] += buf[i].real() * win[i];
            norm[j] += win[i] * win[i];
        }
    }
    for (size_t i = 0; i < len; ++i) out[i] = norm[i] > 1e-3f ? out[i] / norm[i] : 0.0f;
    return out;
}


// A hit cut short by the next one (fast fills, busy beats) would end abruptly. Continue
// its sound past `validLen`: the last frame's spectrum keeps ringing at the measured decay
// rate (phase vocoder), cross-faded in, until it has died away or `maxLen` is reached.
void extendTail(std::vector<float>& x, size_t validLen, int sr, Drum drum, size_t maxLen) {
    constexpr int N = 2048, H = N / 4;
    validLen = std::min(validLen, x.size());
    if (validLen < static_cast<size_t>(N + H) || validLen >= maxLen) return;
    const float peak = peakOf(x.data(), validLen);
    const size_t w = static_cast<size_t>(0.02 * sr);
    auto rms = [&](size_t from) {
        double e = 0;
        for (size_t i = from; i < from + w; ++i) e += static_cast<double>(x[i]) * x[i];
        return std::sqrt(e / static_cast<double>(w));
    };
    const double r2 = rms(validLen - w), r1 = rms(validLen - 2 * w);
    // Only a hit that was still clearly sounding when it was cut (above -26 dB) needs a tail.
    double loudest = 0;  // loudest 20 ms of the hit (RMS, so noisy drums compare fairly)
    for (size_t b = 0; b + w <= validLen; b += w / 2) loudest = std::max(loudest, rms(b));
    if (peak <= 0 || r2 < loudest * 0.05) return;
    if (r2 >= r1) return;  // not dying away: what is left is bleed, not the drum

    // Decay per sample: measured, or a typical ring time for this drum if it isn't decaying.
    double t60 = 0.4;
    switch (drum) {
        case Drum::Kick: t60 = 0.5; break;
        case Drum::Tom: t60 = 0.6; break;
        case Drum::Snare: t60 = 0.3; break;
        case Drum::HiHat: t60 = 0.15; break;
        case Drum::Crash: t60 = 2.0; break;
    }
    double perSample = std::pow(0.001, 1.0 / (t60 * sr));
    if (r1 > 0 && r2 < r1) perSample = std::clamp(std::pow(r2 / r1, 1.0 / static_cast<double>(w)), 0.999, 0.99999);
    const double perHop = std::pow(perSample, H);

    std::vector<float> win(N);
    for (int i = 0; i < N; ++i) win[i] = 0.5f - 0.5f * std::cos(2.0f * 3.14159265f * i / N);
    const size_t p2 = validLen - N, p1 = p2 - H;
    std::vector<std::complex<float>> f1(N), f2(N);
    for (int i = 0; i < N; ++i) {
        f1[i] = {x[p1 + i] * win[i], 0.0f};
        f2[i] = {x[p2 + i] * win[i], 0.0f};
    }
    fft(f1);
    fft(f2);
    std::vector<double> mag(N / 2 + 1), phase(N / 2 + 1), omega(N / 2 + 1);
    const double twoPi = 2 * 3.14159265358979323846;
    for (int k = 0; k <= N / 2; ++k) {
        mag[k] = std::abs(f2[k]);
        phase[k] = std::arg(f2[k]);
        const double expected = twoPi * k * H / N;
        double d = phase[k] - std::arg(f1[k]) - expected;
        d -= twoPi * std::round(d / twoPi);
        omega[k] = (expected + d) / H;  // true frequency, radians per sample
    }

    // Until it is 70 dB down, within maxLen.
    const double hopsToSilence = std::log(0.0003 * peak / r2) / std::log(perHop);
    const size_t want = std::min(maxLen, validLen + static_cast<size_t>(std::max(0.0, hopsToSilence) * H) + N);
    std::vector<float> synth(want - p2 + N, 0.0f);
    std::vector<std::complex<float>> buf(N);
    for (size_t j = 0; j * H < want - p2; ++j) {
        const double g = std::pow(perHop, static_cast<double>(j));
        for (int k = 0; k <= N / 2; ++k) {
            const double ph = phase[k] + omega[k] * static_cast<double>(j * H);
            buf[k] = std::polar(static_cast<float>(mag[k] * g), static_cast<float>(ph));
            if (k > 0 && k < N / 2) buf[N - k] = std::conj(buf[k]);
        }
        ifft(buf);
        for (int i = 0; i < N; ++i) synth[j * H + i] += buf[i].real() * win[i] / 1.5f;
    }
    // Cross-fade from the real sound into the continuation over the last hop.
    x.resize(want, 0.0f);
    for (size_t t = validLen - H; t < want; ++t) {
        const float s = synth[t - p2];
        if (t < validLen) {
            const float a = static_cast<float>(t - (validLen - H)) / H;
            x[t] = x[t] * (1 - a) + s * a;
        } else {
            x[t] = s;
        }
    }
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

DrumKit buildDrumKit(const float* samples, size_t numSamples, int sampleRate, float sensitivity,
                     const std::function<void(float)>& progress, const std::vector<DrumHit>* userHits) {
    DrumKit kit;
    auto report = [&](float p) {
        if (progress) progress(p);
    };
    if (!samples || numSamples == 0 || sampleRate <= 0) return kit;
    report(0.0f);
    // Find every hit, also fast fills (16ths): the grouping below sorts out false ones.
    std::vector<Chop> chops;
    std::vector<int> userLabel;  // with userHits: the user's drum for each chop
    if (userHits) {
        for (const DrumHit& h : *userHits) {
            if (h.drum < 0 || h.drum >= kDrumCount) continue;
            Chop c;
            c.start = std::min(h.start, numSamples);
            c.end = std::clamp(h.end, c.start, numSamples);
            chops.push_back(c);
            userLabel.push_back(h.drum);
        }
        report(0.35f);
    } else {
        const float findAll = 0.8f + 0.2f * std::clamp(sensitivity, 0.0f, 1.0f);
        chops = analyzeSound(samples, numSamples, sampleRate, findAll, 0, numSamples, /*drumsOnly=*/true,
                             [&](float p) { report(0.35f * p); });  // finding hits: 0-35%
    }
    const Floor floor = bleedFloor(samples, numSamples, sampleRate);

    // 1. Fingerprint every hit; the first guess of what it is comes from the analyser
    // (or it is what the user chose).
    std::vector<Hit> hits;
    for (const Chop& c : chops) {
        const size_t ci = static_cast<size_t>(&c - chops.data());
        const int d = userHits ? userLabel[ci] : drumIndex(c.type);
        if (d < 0 || c.end - c.start < static_cast<size_t>(0.02 * sampleRate)) continue;
        hits.push_back(fingerprint(samples, c, sampleRate, floor));
        hits.back().label = d;
        if (hits.size() % 16 == 0) report(0.35f + 0.15f * static_cast<float>(&c - chops.data()) / chops.size());
    }
    const size_t n = hits.size();
    if (n == 0) return kit;
    std::vector<float> sim(n * n);
    for (size_t i = 0; i < n; ++i) {
        for (size_t j = i; j < n; ++j) sim[i * n + j] = sim[j * n + i] = i == j ? 1.0f : similarity(hits[i], hits[j]);
        if (i % 32 == 0) report(0.5f + 0.15f * static_cast<float>(i) / static_cast<float>(n));  // comparing: 50-65%
    }

    // The user's categories are used as they are; else group the hits by sound.
    if (!userHits) {
        // 2. Compare all hits with each other and group the ones that sound alike, without
        // trusting the first guess: loudest hits first, each joins the group whose typical hit
        // it matches best (if it matches well enough), else starts a new group. Then refine.
        std::vector<size_t> order(n);
        std::iota(order.begin(), order.end(), 0);
        std::sort(order.begin(), order.end(), [&](size_t x, size_t y) { return hits[x].peak > hits[y].peak; });
        std::vector<size_t> centres;
        std::vector<int> group(n, -1);
        for (size_t i : order) {
            int best = -1;
            float bestSim = kGroup;
            for (size_t g = 0; g < centres.size(); ++g)
                if (sim[i * n + centres[g]] >= bestSim) {
                    bestSim = sim[i * n + centres[g]];
                    best = static_cast<int>(g);
                }
            if (best < 0) {
                best = static_cast<int>(centres.size());
                centres.push_back(i);
            }
            group[i] = best;
        }
        const int groups = static_cast<int>(centres.size());
        for (int iter = 0; iter < 6; ++iter) {
            // Typical hit of each group: the one most like the rest of its group.
            for (int g = 0; g < groups; ++g) {
                double bestScore = -1e30;
                for (size_t i = 0; i < n; ++i) {
                    if (group[i] != g) continue;
                    double s = 0;
                    for (size_t j = 0; j < n; ++j)
                        if (group[j] == g) s += sim[i * n + j];
                    if (s > bestScore) {
                        bestScore = s;
                        centres[g] = i;
                    }
                }
            }
            bool changed = false;
            for (size_t i = 0; i < n; ++i) {
                int best = group[i];
                float bestSim = sim[i * n + centres[group[i]]];
                for (int g = 0; g < groups; ++g)
                    if (sim[i * n + centres[g]] > bestSim + 0.02f) {
                        bestSim = sim[i * n + centres[g]];
                        best = g;
                    }
                if (best != group[i]) {
                    group[i] = best;
                    changed = true;
                }
            }
            // Groups whose typical hits sound alike are one sound: merge them.
            for (int g = 0; g < groups; ++g)
                for (int o = g + 1; o < groups; ++o) {
                    bool gUsed = false, oUsed = false;
                    for (size_t i = 0; i < n; ++i) {
                        gUsed |= group[i] == g;
                        oUsed |= group[i] == o;
                    }
                    if (!gUsed || !oUsed || sim[centres[g] * n + centres[o]] < kGroup) continue;
                    for (size_t i = 0; i < n; ++i)
                        if (group[i] == o) group[i] = g;
                    changed = true;
                }
            if (!changed) break;
        }

        // 3. Name the groups: each drum takes the group that sounds most like that drum
        // (a kick group with hats in it scores lower than a clean kick group).
        std::vector<int> size(groups, 0);
        for (size_t i = 0; i < n; ++i) ++size[group[i]];
        struct Pick { double score; int drum; int group; };
        std::vector<Pick> picks;
        for (int g = 0; g < groups; ++g) {
            if (size[g] == 0) continue;
            const Hit& h = hits[centres[g]];
            const Chop& c = *h.chop;
            double total = 0, low = 0, body = 0, mid = 0, high = 0;
            for (int b = 0; b < kBands; ++b) {
                const float hz = std::sqrt(bandEdge(b, sampleRate) * bandEdge(b + 1, sampleRate));
                const double e = h.bandEnergy[b];
                total += e;
                if (hz < 150) low += e;
                else if (hz < 400) body += e;
                else if (hz < 5000) mid += e;
                else high += e;
            }
            if (total <= 0) continue;
            low /= total; body /= total; mid /= total; high /= total;
            const bool tonal = c.clarity > 0.7f && c.pitchHz >= 75 && c.pitchHz <= 400;
            // A cymbal keeps ringing in the highs after 90 ms (only measurable if the hit is long).
            const bool longRing = c.seconds >= 0.15f && h.highTail > 0.5 * h.highAttack;
            double score[kDrumCount];
            score[static_cast<int>(Drum::Kick)] = 2 * low - 3 * high - (tonal ? 0.5 : 0);
            score[static_cast<int>(Drum::Snare)] = mid + body + 0.5 * high - 1.5 * low - (tonal ? 0.3 : 0);
            score[static_cast<int>(Drum::HiHat)] = 2 * high - 3 * (low + body) - (longRing ? 1 : 0);
            score[static_cast<int>(Drum::Crash)] = (longRing ? 1.5 : -1) + high - (low + body);
            score[static_cast<int>(Drum::Tom)] = (tonal ? 1 : -1) + low + body - 3 * high;
            const double sizeBonus = 0.1 * std::log2(static_cast<double>(size[g]));
            for (int d = 0; d < kDrumCount; ++d) {
                if (size[g] < 2 && d != static_cast<int>(Drum::Crash)) continue;  // one-offs aren't the kit
                picks.push_back({score[d] + sizeBonus, d, g});
            }
        }
        std::sort(picks.begin(), picks.end(), [](const Pick& x, const Pick& y) { return x.score > y.score; });
        std::array<int, kDrumCount> drumGroup;
        drumGroup.fill(-1);
        std::vector<bool> taken(groups, false);
        for (const Pick& p : picks) {
            if (drumGroup[p.drum] >= 0 || taken[p.group] || p.score < 0.2) continue;
            drumGroup[p.drum] = p.group;
            taken[p.group] = true;
        }
        for (size_t i = 0; i < n; ++i) {
            hits[i].label = -1;
            for (int d = 0; d < kDrumCount; ++d)
                if (drumGroup[d] == group[i]) hits[i].label = d;
        }
    }

    const int maxLag = static_cast<int>(0.005 * sampleRate);
    struct Built {
        std::vector<float> sound;  // before cleanup, at the reference hit's level
        bool coherent = false;     // same waveform every hit (averaged)
        int used = 0;
    };
    // Builds one drum from the hits labelled d, reading the audio from `src`.
    auto buildOne = [&](int d, const float* src) {
        Built built;
        std::vector<size_t> members;
        for (size_t i = 0; i < n; ++i)
            if (hits[i].label == d) members.push_back(i);
        if (members.empty()) return built;

        // 3. Reference: the purest typical hit (most like the others, least of other drums in it).
        const Drum drum = static_cast<Drum>(d);
        float loudest = 0;
        for (size_t i : members) loudest = std::max(loudest, hits[i].peak);
        size_t ref = members[0];
        double bestScore = -1e30;
        for (size_t i : members) {
            double s = 0;
            for (size_t j : members) s += sim[i * n + j];
            s = s / static_cast<double>(members.size()) - 1.5 * foreignShare(hits[i], drum, sampleRate) -
                hits[i].before -  // not on top of a previous hit's tail
                (hits[i].peak < 0.25f * loudest ? 0.5 : 0.0);  // not a soft ghost note
            if (s > bestScore) {
                bestScore = s;
                ref = i;
            }
        }

        // Keep only hits that really sound like the reference, best matches first.
        std::vector<size_t> keep;
        for (size_t i : members)
            if (i == ref || sim[i * n + ref] >= kMatch) keep.push_back(i);
        std::sort(keep.begin(), keep.end(), [&](size_t a, size_t b) {
            if (a == ref || b == ref) return a == ref;
            return sim[a * n + ref] > sim[b * n + ref];
        });
        if (keep.size() > kMaxHits) keep.resize(kMaxHits);

        // Length: the median kept hit length, capped (crashes ring longest).
        std::vector<size_t> lengths;
        for (size_t i : keep) lengths.push_back(hits[i].chop->end - hits[i].chop->start);
        std::nth_element(lengths.begin(), lengths.begin() + static_cast<long>(lengths.size() / 2), lengths.end());
        const double maxSec = drum == Drum::Crash ? 3.0 : 1.2;
        const size_t len = std::clamp(lengths[lengths.size() / 2], static_cast<size_t>(0.05 * sampleRate),
                                      static_cast<size_t>(maxSec * sampleRate));

        // 4. Line every kept hit up with the reference and match its level.
        const Chop* first = hits[ref].chop;
        std::vector<float> refWave(src + first->start, src + first->start + std::min(len, first->end - first->start));
        const float refPeak = std::max(1e-6f, hits[ref].peak);
        const long guard = static_cast<long>(0.008 * sampleRate);
        std::vector<std::vector<float>> aligned;
        std::vector<float> gains;   // level match of each aligned hit
        std::vector<size_t> valid;  // samples of each aligned hit that belong to it
        for (size_t i : keep) {
            const Chop* h = hits[i].chop;
            const size_t avail = h->end - h->start;
            const int lag = i == ref ? 0 : bestLag(refWave, src + h->start, avail, maxLag);
            const float g = refPeak / std::max(1e-6f, hits[i].peak);
            std::vector<float> w(len, 0.0f);
            size_t last = 0;
            for (size_t k = 0; k < len; ++k) {
                const long j = static_cast<long>(h->start) + static_cast<long>(k) + lag;
                // Only up to this hit's own end, with a safety gap: then comes the next hit.
                if (j < static_cast<long>(h->start) || j >= static_cast<long>(h->end) - guard) continue;
                w[k] = src[j] * g;
                last = k + 1;
            }
            // A second hit inside this one (an onset the analyser missed, e.g. the same tom
            // twice fast): the level dies away and then jumps up again. Stop before it.
            const size_t blk = static_cast<size_t>(0.01 * sampleRate);   // step
            const size_t span = 3 * blk;                                  // longer than a low note's cycle
            double low = 1e30;
            for (size_t b = 0; b + span <= last; b += blk) {
                double e = 0;
                for (size_t k = b; k < b + span; ++k) e += static_cast<double>(w[k]) * w[k];
                if (b < static_cast<size_t>(0.03 * sampleRate)) continue;  // the attack itself
                if (e > 2.0 * low) {                                        // +3 dB jump
                    const size_t at = b + span - blk;  // the jump is in the newest block
                    last = at > static_cast<size_t>(guard) ? at - static_cast<size_t>(guard) : 0;
                    std::fill(w.begin() + static_cast<long>(last), w.end(), 0.0f);
                    break;
                }
                low = std::min(low, e);
            }
            aligned.push_back(std::move(w));
            gains.push_back(g);
            valid.push_back(last);
        }

        // 5. Combine. Drums that repeat sample-exactly (kick, tom, snare body) average
        // cleanly; noisy ones (hats, cymbals) differ every hit, so take the median spectrum.
        const size_t cw = std::min(len, static_cast<size_t>(0.05 * sampleRate));
        // Cymbals are judged on their highs only, so a kick played with every crash
        // doesn't make the crashes look identical.
        const bool highsOnly = drum == Drum::HiHat || drum == Drum::Crash;
        auto at = [&](size_t a, size_t k) -> double {
            const auto& v = aligned[a];
            if (!highsOnly) return v[k];
            return k >= 2 ? v[k] - 2.0 * v[k - 1] + v[k - 2] : 0.0;  // second difference
        };
        std::vector<double> waveMatch(aligned.size(), 1.0);
        for (size_t a = 1; a < aligned.size(); ++a) {
            double ab = 0, aa = 0, bb = 0;
            for (size_t k = 0; k < cw; ++k) {
                const double x = at(0, k), y = at(a, k);
                ab += x * y;
                aa += x * x;
                bb += y * y;
            }
            waveMatch[a] = ab / std::sqrt(aa * bb + 1e-30);
        }
        std::vector<double> sorted(waveMatch.begin() + 1, waveMatch.end());
        double coherence = 0;
        if (!sorted.empty()) {
            std::nth_element(sorted.begin(), sorted.begin() + static_cast<long>(sorted.size() / 2), sorted.end());
            coherence = sorted[sorted.size() / 2];
        }
        if (coherence >= 0.6) {
            // Same waveform every time: drop hits that don't line up with the reference
            // (e.g. a different tom, or a hit with something else on top).
            // Cut-off relative to how well the best hits match each other.
            std::vector<double> best(waveMatch.begin() + 1, waveMatch.end());
            std::sort(best.rbegin(), best.rend());
            const double top = best[std::min<size_t>(best.size() - 1, 1)];
            const double cut = std::max(0.6, top - 0.08);
            size_t w = 0;
            for (size_t a = 0; a < aligned.size(); ++a) {
                if (waveMatch[a] < cut) continue;
                if (w != a) {
                    aligned[w] = std::move(aligned[a]);
                    gains[w] = gains[a];
                    valid[w] = valid[a];
                }
                ++w;
            }
            aligned.resize(w);
            gains.resize(w);
            valid.resize(w);
        }

        std::vector<float> out(len, 0.0f);
        if (aligned.size() == 1) {
            out = aligned[0];
        } else if (coherence >= 0.6) {  // average
            std::vector<int> count(len, 0);
            for (size_t a = 0; a < aligned.size(); ++a) {
                for (size_t k = 0; k < valid[a]; ++k) {
                    out[k] += aligned[a][k];
                    ++count[k];
                }
            }
            for (size_t k = 0; k < len; ++k) out[k] = count[k] ? out[k] / static_cast<float>(count[k]) : 0.0f;
        } else {
            out = spectralMedian(aligned, gains, floor, len);
        }

        // Make it full: let a hit that was cut short by the next one ring out naturally.
        // Trust the combined sound as far as at least half of the hits reach (past that,
        // too few hits are left to cancel bleed), and continue it from there.
        std::vector<size_t> reach(valid);
        std::sort(reach.rbegin(), reach.rend());
        size_t ringing = reach[(reach.size() - 1) / 2];
        // The median spectrum fades out over its last frame (hits zeroed past their end).
        const bool usedMedian = aligned.size() > 1 && coherence < 0.6;
        if (usedMedian) ringing = ringing > static_cast<size_t>(kFftN) ? ringing - kFftN : 0;
        if (ringing < out.size()) std::fill(out.begin() + static_cast<long>(ringing), out.end(), 0.0f);
        extendTail(out, ringing, sampleRate, drum, static_cast<size_t>(maxSec * sampleRate));

        built.sound = std::move(out);
        built.coherent = coherence >= 0.6 && aligned.size() > 1;
        built.used = static_cast<int>(aligned.size());
        return built;
    };

    // Pass 1: build every drum from the track as it is.
    std::array<Built, kDrumCount> first;
    for (int d = 0; d < kDrumCount; ++d) {
        report(0.65f + 0.15f * static_cast<float>(d) / kDrumCount);  // building: 65-80%
        first[d] = buildOne(d, samples);
    }

    // Pass 2: drums that repeat exactly are now known, so take every one of their hits out
    // of the track (lined up and level-matched). What remains under each hit is the hit
    // itself, without the tail of the kick or tom before it. Then build every drum again,
    // each from that cleaner track with its own hits put back.
    struct Placed { size_t at; int drum; float gain; };
    std::vector<Placed> placed;
    for (size_t i = 0; i < n; ++i)
      for (int d = 0; d < kDrumCount; ++d) {
        if (!first[d].coherent) continue;
        const std::vector<float>& t = first[d].sound;
        const Chop* h = hits[i].chop;
        const size_t avail = h->end - h->start;
        const int lag = bestLag(t, samples + h->start, avail, maxLag);
        const long at = static_cast<long>(h->start) + lag;
        if (at < 0) continue;
        // Least-squares level over the hit's own part.
        double ab = 0, bb = 0;
        for (size_t k = 0; k < t.size() && static_cast<size_t>(at) + k < h->end; ++k) {
            ab += static_cast<double>(samples[at + static_cast<long>(k)]) * t[k];
            bb += static_cast<double>(t[k]) * t[k];
        }
        if (bb <= 0 || ab <= 0) continue;
        if (hits[i].label != d) {
            // Never inside another exactly-repeating drum's hits: those are already clean.
            if (hits[i].label >= 0 && first[hits[i].label].coherent) continue;
            // A hit of another drum (or of none) with this drum played at the same time,
            // like a kick under a crash: only if this drum's sound is clearly in it.
            const size_t m = std::min<size_t>({t.size(), h->end - static_cast<size_t>(at),
                                               static_cast<size_t>(0.05 * sampleRate)});
            double xy = 0, xx = 0, yy = 0;
            for (size_t k = 0; k < m; ++k) {
                const double x = samples[at + static_cast<long>(k)];
                xy += x * t[k];
                xx += x * x;
                yy += static_cast<double>(t[k]) * t[k];
            }
            if (xy / std::sqrt(xx * yy + 1e-30) < 0.5) continue;
        }
        placed.push_back({static_cast<size_t>(at), d, static_cast<float>(ab / bb)});
      }
    if (!placed.empty()) {
        std::vector<float> work(samples, samples + numSamples);
        auto apply = [&](int onlyDrum, float sign) {
            for (const Placed& p : placed) {
                if (onlyDrum >= 0 && p.drum != onlyDrum) continue;
                const std::vector<float>& t = first[p.drum].sound;
                for (size_t k = 0; k < t.size() && p.at + k < numSamples; ++k) work[p.at + k] += sign * p.gain * t[k];
            }
        };
        apply(-1, -1.0f);
        for (int d = 0; d < kDrumCount; ++d) {
            report(0.8f + 0.2f * static_cast<float>(d) / kDrumCount);  // cleaning: 80-100%
            apply(d, 1.0f);   // this drum's own hits back in
            Built again = buildOne(d, work.data());
            apply(d, -1.0f);
            if (!again.sound.empty()) first[d] = std::move(again);
        }
    }

    for (size_t i = 0; i < n; ++i) kit.allHits.push_back({hits[i].chop->start, hits[i].chop->end, hits[i].label});
    std::sort(kit.allHits.begin(), kit.allHits.end(), [](const DrumHit& x, const DrumHit& y) { return x.start < y.start; });

    for (int d = 0; d < kDrumCount; ++d) {
        if (first[d].sound.empty()) continue;
        cleanUpDrum(first[d].sound, sampleRate, static_cast<Drum>(d));
        kit.sounds[d] = std::move(first[d].sound);
        kit.hits[d] = first[d].used;
        for (size_t i = 0; i < n; ++i) kit.found[d] += hits[i].label == d;
    }
    report(1.0f);
    return kit;
}
