#include "Analyzer.h"

#include "Fft.h"

#include <algorithm>
#include <cmath>
#include <complex>

namespace {

constexpr int kFftSize = 1024;
constexpr int kHop = 256;
constexpr double kPi = 3.14159265358979323846;

// Short-time power spectra, one per hop, frame starting at hop * index.
struct Spectrogram {
    int bins = kFftSize / 2 + 1;
    std::vector<std::vector<float>> power;  // [frame][bin]
    std::vector<float> rms;                 // [frame], time-domain RMS of the frame
};

Spectrogram computeSpectrogram(const float* x, size_t n) {
    Spectrogram s;
    std::vector<float> window(kFftSize);
    for (int i = 0; i < kFftSize; ++i)
        window[i] = static_cast<float>(0.5 - 0.5 * std::cos(2 * kPi * i / kFftSize));

    std::vector<std::complex<float>> buf(kFftSize);
    for (size_t start = 0; start < n; start += kHop) {
        double sumSq = 0;
        for (int i = 0; i < kFftSize; ++i) {
            const size_t idx = start + static_cast<size_t>(i);
            const float v = idx < n ? x[idx] : 0.0f;
            sumSq += static_cast<double>(v) * v;
            buf[i] = {v * window[i], 0.0f};
        }
        fft(buf);
        std::vector<float> p(s.bins);
        for (int b = 0; b < s.bins; ++b) p[b] = std::norm(buf[b]);
        s.power.push_back(std::move(p));
        s.rms.push_back(static_cast<float>(std::sqrt(sumSq / kFftSize)));
    }
    return s;
}

// Positive change in log spectrum between frames: high where something new starts.
std::vector<float> spectralFlux(const Spectrogram& s) {
    std::vector<float> flux(s.power.size(), 0.0f);
    for (size_t f = 1; f < s.power.size(); ++f) {
        float sum = 0;
        for (int b = 1; b < s.bins; ++b) {
            const float d = std::log1p(1000.0f * s.power[f][b]) - std::log1p(1000.0f * s.power[f - 1][b]);
            if (d > 0) sum += d;
        }
        flux[f] = sum;
    }
    return flux;
}

// Frames are coarse (a window spans ~23 ms). Find the first sample of the transient
// inside the frame, then step back a little so the chop keeps the very start.
size_t refineOnset(const float* x, size_t n, size_t pos) {
    const size_t end = std::min(n, pos + kFftSize + 2 * kHop);
    float m = 0;
    for (size_t i = pos; i < end; ++i) m = std::max(m, std::fabs(x[i]));
    // Level already there before this hit (other sounds still playing underneath).
    float background = 0;
    for (size_t i = pos >= kHop ? pos - kHop : 0; i < pos; ++i) background = std::max(background, std::fabs(x[i]));
    const float threshold = background + (m - background) * 0.2f;
    if (m <= background) return pos;
    for (size_t i = pos; i < end; ++i) {
        if (std::fabs(x[i]) >= threshold) {
            const size_t preRoll = 64;
            return i > pos + preRoll ? i - preRoll : pos;
        }
    }
    return pos;
}

}  // namespace

std::vector<size_t> detectOnsets(const float* samples, size_t numSamples, int sampleRate,
                                 float sensitivity) {
    std::vector<size_t> onsets;
    if (numSamples == 0 || sampleRate <= 0) return onsets;
    sensitivity = std::clamp(sensitivity, 0.0f, 1.0f);

    const Spectrogram s = computeSpectrogram(samples, numSamples);
    const std::vector<float> flux = spectralFlux(s);
    const float maxFlux = *std::max_element(flux.begin(), flux.end());
    const float peakRms = *std::max_element(s.rms.begin(), s.rms.end());
    if (maxFlux <= 0 || peakRms <= 1e-4f) return onsets;

    // More sensitivity: lower threshold and shorter minimum gap between chops.
    const float delta = maxFlux * (0.35f - 0.30f * sensitivity);
    const double minGapSec = 0.30 - 0.25 * sensitivity;
    const size_t minGapFrames = std::max<size_t>(1, static_cast<size_t>(minGapSec * sampleRate / kHop));
    const int localWin = 8;

    // Two detectors, combined:
    //  - spectral flux peaks catch hits inside dense material (drums over a pad),
    //  - level jumps catch notes rising out of quiet, even pure tones with little flux.
    const float riseDb = 12.0f - 8.0f * sensitivity;
    std::vector<size_t> candidates;
    for (size_t f = 1; f + 1 < flux.size(); ++f) {
        if (s.rms[std::min(f + 1, s.rms.size() - 1)] < peakRms * 0.02f) continue;  // near-silence

        bool hit = false;
        if (flux[f] >= flux[f - 1] && flux[f] >= flux[f + 1]) {
            const size_t a = f > static_cast<size_t>(localWin) ? f - localWin : 0;
            const size_t b = std::min(flux.size(), f + localWin + 1);
            float mean = 0;
            for (size_t i = a; i < b; ++i) mean += flux[i];
            mean /= static_cast<float>(b - a);
            hit = flux[f] >= mean + delta;
        }
        if (!hit) {
            const size_t back = f >= 3 ? f - 3 : 0;
            float before = s.rms[back];
            for (size_t i = back; i < f; ++i) before = std::min(before, s.rms[i]);
            const float now = s.rms[f + 1];
            hit = 20.0f * std::log10((now + 1e-6f) / (before + peakRms * 1e-3f)) >= riseDb;
        }
        if (hit) candidates.push_back(f > 0 ? f - 1 : 0);  // detectors fire a frame late
    }
    // The first audible frame always starts a chop.
    for (size_t f = 0; f < s.rms.size(); ++f) {
        if (s.rms[f] > peakRms * 0.05f) {
            candidates.insert(candidates.begin(), f > 0 ? f - 1 : 0);
            break;
        }
    }
    for (size_t f : candidates) {
        const size_t pos = refineOnset(samples, numSamples, f * kHop);
        if (!onsets.empty() && pos < onsets.back() + minGapFrames * kHop) continue;
        onsets.push_back(pos);
    }
    return onsets;
}

float detectPitchYin(const float* x, size_t n, int sampleRate, float* clarity) {
    // Window long enough for ~30 Hz.
    const size_t maxTau = std::min<size_t>(n / 2, static_cast<size_t>(sampleRate / 30));
    const size_t minTau = std::max<size_t>(2, static_cast<size_t>(sampleRate / 2000));
    if (clarity) *clarity = 0;
    if (maxTau <= minTau + 2) return 0;
    const size_t w = maxTau;

    std::vector<float> d(maxTau + 1, 0.0f);
    for (size_t tau = 1; tau <= maxTau; ++tau) {
        double sum = 0;
        for (size_t i = 0; i < w; ++i) {
            const double diff = static_cast<double>(x[i]) - x[i + tau];
            sum += diff * diff;
        }
        d[tau] = static_cast<float>(sum);
    }
    // Cumulative mean normalised difference.
    std::vector<float> cmnd(maxTau + 1, 1.0f);
    double running = 0;
    for (size_t tau = 1; tau <= maxTau; ++tau) {
        running += d[tau];
        cmnd[tau] = running > 0 ? static_cast<float>(d[tau] * tau / running) : 1.0f;
    }

    size_t best = 0;
    for (size_t tau = minTau; tau < maxTau; ++tau) {
        if (cmnd[tau] < 0.15f) {
            while (tau + 1 < maxTau && cmnd[tau + 1] < cmnd[tau]) ++tau;
            best = tau;
            break;
        }
    }
    if (best == 0) {
        // No clear dip: take the global minimum, but report low clarity.
        best = static_cast<size_t>(std::min_element(cmnd.begin() + minTau, cmnd.begin() + maxTau) - cmnd.begin());
    }
    if (clarity) *clarity = std::clamp(1.0f - cmnd[best], 0.0f, 1.0f);

    // Parabolic interpolation for sub-sample accuracy.
    double tauExact = static_cast<double>(best);
    if (best > 1 && best + 1 <= maxTau) {
        const double a = cmnd[best - 1], b = cmnd[best], c = cmnd[best + 1];
        const double denom = a - 2 * b + c;
        if (std::fabs(denom) > 1e-9) tauExact += 0.5 * (a - c) / denom;
    }
    return static_cast<float>(sampleRate / tauExact);
}

namespace {

SoundType classify(const Chop& c) {
    const bool pitched = c.clarity > 0.75f && c.pitchHz > 0 && c.flatness < 0.25f;
    const bool fastAttack = c.attackSeconds < 0.03f;

    // Kick: short, fast, almost all energy in the lows (pitched 808-style kicks included).
    // A steady pitched note at 75 Hz or above that lasts is a bass, not a kick.
    if (c.seconds < 0.8f && fastAttack && c.lowRatio > 0.5f && c.centroidHz < 600 &&
        !(pitched && c.pitchHz >= 75 && c.seconds >= 0.5f)) return SoundType::Kick;

    if (!pitched) {
        if (c.seconds >= 3.0f) return SoundType::Drone;  // long noisy texture
        // Hats and crashes have next to no low end; a crash rings on much longer.
        if (c.centroidHz > 5000 && c.lowRatio < 0.03f)
            return c.seconds >= 0.45f ? SoundType::Crash : SoundType::HiHat;
        // Snares are noisy too but keep some body.
        if (c.centroidHz > 700 && c.seconds < 1.0f) return SoundType::Snare;
        return SoundType::Perc;
    }
    if (c.seconds >= 4.0f) return SoundType::Drone;
    if (c.pitchHz < 60) return SoundType::SubBass;
    if (c.pitchHz < 250) return SoundType::Bass;
    if (c.attackSeconds > 0.08f || c.seconds >= 1.5f) return SoundType::Pad;
    return SoundType::Keys;
}

// For a drum track: every hit is one of the five drums.
SoundType classifyDrum(const Chop& c) {
    // Pitch is measured a little later for drums (see measure), when a kick has settled
    // to its low fundamental while a tom still rings at its higher note.
    const bool tonal = c.clarity > 0.6f && c.pitchHz > 0;
    if (tonal && c.pitchHz < 75 && c.centroidHz < 800) return SoundType::Kick;
    if (tonal && c.pitchHz >= 75 && c.pitchHz < 400 && c.centroidHz < 2000) return SoundType::Tom;
    if (c.lowRatio > 0.6f && c.centroidHz < 400) return SoundType::Kick;
    if (c.centroidHz > 4500 && c.lowRatio < 0.05f)
        return c.seconds >= 0.45f ? SoundType::Crash : SoundType::HiHat;
    if (c.centroidHz > 3000 && c.seconds >= 0.8f) return SoundType::Crash;
    return SoundType::Snare;
}

void measure(const float* x, int sampleRate, Chop& c, double pitchDelaySec) {
    const size_t n = c.end - c.start;
    const float* seg = x + c.start;
    c.seconds = static_cast<float>(n) / sampleRate;

    const Spectrogram s = computeSpectrogram(seg, n);
    float peakRms = 0;
    for (float r : s.rms) peakRms = std::max(peakRms, r);
    // Attack: time until the level first reaches 90% of its peak.
    size_t peakFrame = 0;
    while (peakFrame + 1 < s.rms.size() && s.rms[peakFrame] < peakRms * 0.9f) ++peakFrame;
    c.attackSeconds = static_cast<float>(peakFrame * kHop) / sampleRate;

    // Energy-weighted averages over frames.
    const float binHz = static_cast<float>(sampleRate) / kFftSize;
    const int lowBins = static_cast<int>(150.0f / binHz) + 1;
    double wSum = 0, centroid = 0, flat = 0, low = 0;
    // Only frames where the sound itself is loud: quieter frames are mostly its tail
    // mixed with whatever plays underneath, which would blur the measurements.
    for (size_t f = 0; f < s.power.size(); ++f) {
        if (s.rms[f] < peakRms * 0.3f) continue;
        const auto& p = s.power[f];
        double total = 0, weighted = 0, logSum = 0, lowE = 0;
        for (int b = 1; b < s.bins; ++b) {
            total += p[b];
            weighted += p[b] * b * binHz;
            logSum += std::log(p[b] + 1e-12);
            if (b <= lowBins) lowE += p[b];
        }
        if (total <= 1e-9) continue;
        const double geo = std::exp(logSum / (s.bins - 1));
        const double arith = total / (s.bins - 1);
        centroid += weighted;  // weighted by total energy: sum(p*f) over frames
        flat += total * (geo / arith);
        low += lowE;
        wSum += total;
    }
    if (wSum > 0) {
        c.centroidHz = static_cast<float>(centroid / wSum);
        c.flatness = static_cast<float>(flat / wSum);
        c.lowRatio = static_cast<float>(low / wSum);
    }

    // Pitch from the steady part just after the attack.
    const size_t pitchStart = std::min(n, peakFrame * kHop + static_cast<size_t>(pitchDelaySec * sampleRate));
    const size_t pitchLen = std::min(n - pitchStart, static_cast<size_t>(sampleRate / 30) * 2 + 1);
    float clarity = 0;
    const float f0 = detectPitchYin(seg + pitchStart, pitchLen, sampleRate, &clarity);
    c.clarity = clarity;
    c.pitchHz = clarity > 0.75f ? f0 : 0.0f;
}

}  // namespace

std::vector<Chop> analyzeSound(const float* samples, size_t numSamples, int sampleRate,
                               float sensitivity, size_t from, size_t to, bool drumsOnly,
                               const std::function<void(float)>& progress) {
    std::vector<Chop> chops;
    to = std::min(to, numSamples);
    if (from >= to || sampleRate <= 0) return chops;
    const float* x = samples + from;
    const size_t n = to - from;

    if (progress) progress(0.0f);
    const std::vector<size_t> onsets = detectOnsets(x, n, sampleRate, sensitivity);
    if (progress) progress(0.3f);  // finding the notes is about a third of the work
    float peak = 0;
    for (size_t i = 0; i < n; ++i) peak = std::max(peak, std::fabs(x[i]));

    for (size_t i = 0; i < onsets.size(); ++i) {
        if (progress && i % 8 == 0) progress(0.3f + 0.7f * static_cast<float>(i) / static_cast<float>(onsets.size()));
        Chop c;
        c.start = onsets[i];
        c.end = i + 1 < onsets.size() ? onsets[i + 1] : n;
        // Trim the silent tail so durations reflect the sound, not the gap after it.
        float segPeak = 0;
        for (size_t k = c.start; k < c.end; ++k) segPeak = std::max(segPeak, std::fabs(x[k]));
        if (segPeak < peak * 0.03f) continue;  // too quiet to be a sound of its own
        size_t last = c.end;
        const size_t block = 256;
        while (last > c.start + block) {
            float m = 0;
            for (size_t k = last - block; k < last; ++k) m = std::max(m, std::fabs(x[k]));
            if (m > segPeak * 0.01f) break;
            last -= block;
        }
        c.end = last;
        if (c.end - c.start < static_cast<size_t>(0.02 * sampleRate)) continue;

        measure(x, sampleRate, c, drumsOnly ? 0.06 : 0.02);
        c.type = drumsOnly ? classifyDrum(c) : classify(c);
        c.start += from;
        c.end += from;
        chops.push_back(c);
    }
    if (progress) progress(1.0f);
    return chops;
}
