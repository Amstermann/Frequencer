#include "MusicInfo.h"

#include "Analyzer.h"
#include "DrumExport.h"
#include "Fft.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <numeric>

namespace {

constexpr double kPi = 3.14159265358979323846;

std::vector<float> hann(int n) {
    std::vector<float> w(static_cast<size_t>(n));
    for (int i = 0; i < n; ++i) w[static_cast<size_t>(i)] = static_cast<float>(0.5 - 0.5 * std::cos(2 * kPi * i / n));
    return w;
}

// Onset strength per frame (positive change of the log spectrum), all bins and bass only.
struct OnsetEnvelope {
    int hop = 512;
    int fftSize = 1024;
    double frameRate = 0;
    std::vector<float> all;
    std::vector<float> low;
};

OnsetEnvelope onsetEnvelope(const float* x, size_t n, int sampleRate) {
    OnsetEnvelope e;
    // Same time resolution at any sample rate: ~11.6 ms hops at 44.1 kHz.
    e.hop = sampleRate > 60000 ? 1024 : 512;
    e.fftSize = 2 * e.hop;
    e.frameRate = static_cast<double>(sampleRate) / e.hop;
    const int bins = e.fftSize / 2 + 1;
    const int lowBins = std::max(2, static_cast<int>(150.0 * e.fftSize / sampleRate));
    const std::vector<float> window = hann(e.fftSize);
    std::vector<std::complex<float>> buf(static_cast<size_t>(e.fftSize));
    std::vector<float> prev(static_cast<size_t>(bins), 0.0f), cur(static_cast<size_t>(bins));
    float prevBass = 0;
    for (size_t start = 0; start < n; start += static_cast<size_t>(e.hop)) {
        for (int i = 0; i < e.fftSize; ++i) {
            const size_t idx = start + static_cast<size_t>(i);
            buf[static_cast<size_t>(i)] = {idx < n ? x[idx] * window[static_cast<size_t>(i)] : 0.0f, 0.0f};
        }
        fft(buf);
        float sum = 0, bass = 0;
        for (int b = 1; b < bins; ++b) {
            const float mag = std::abs(buf[static_cast<size_t>(b)]);
            cur[static_cast<size_t>(b)] = std::log1p(100.0f * mag);
            const float d = cur[static_cast<size_t>(b)] - prev[static_cast<size_t>(b)];
            if (d > 0) sum += d;
            if (b < lowBins) bass += mag;
        }
        // Bass: rise of the plain (not log) low-band level, so kicks beat broadband noise.
        e.all.push_back(start == 0 ? 0.0f : sum);
        e.low.push_back(start == 0 ? 0.0f : std::max(0.0f, bass - prevBass));
        prevBass = bass;
        prev.swap(cur);
    }
    // Keep only what stands out from its surroundings (~0.4 s), so loud passages don't win.
    auto localize = [&](std::vector<float>& v) {
        const size_t w = static_cast<size_t>(0.2 * e.frameRate) + 1;
        std::vector<double> prefix(v.size() + 1, 0.0);
        for (size_t i = 0; i < v.size(); ++i) prefix[i + 1] = prefix[i] + v[i];
        std::vector<float> out(v.size());
        for (size_t i = 0; i < v.size(); ++i) {
            const size_t a = i > w ? i - w : 0;
            const size_t b = std::min(v.size(), i + w + 1);
            const double mean = (prefix[b] - prefix[a]) / static_cast<double>(b - a);
            out[i] = std::max(0.0f, v[i] - static_cast<float>(mean));
        }
        v.swap(out);
    };
    localize(e.all);
    localize(e.low);
    return e;
}

// Frame index of an onset envelope -> seconds (the log spectrum jumps when the transient reaches mid-window).
double frameTime(const OnsetEnvelope& e, double frame) {
    return (frame * e.hop + e.fftSize * 0.5) / (e.frameRate * e.hop);
}

// Pitch-class energy (12 values) per frame, and the frame's loudness.
struct ChromaFrames {
    double frameSeconds = 0;
    std::vector<std::array<float, 12>> chroma;
    std::vector<float> rms;
};

ChromaFrames chromaFrames(const float* x, size_t n, int sampleRate) {
    ChromaFrames c;
    const int size = sampleRate > 60000 ? 16384 : 8192;
    const int hop = size / 2;
    c.frameSeconds = static_cast<double>(hop) / sampleRate;
    const std::vector<float> window = hann(size);
    // Which pitch class each bin belongs to (-1 = outside 65..2100 Hz).
    std::vector<int> pcOf(static_cast<size_t>(size / 2), -1);
    for (int b = 1; b < size / 2; ++b) {
        const double hz = static_cast<double>(b) * sampleRate / size;
        if (hz < 65 || hz > 2100) continue;
        const int midi = static_cast<int>(std::lround(69 + 12 * std::log2(hz / 440.0)));
        pcOf[static_cast<size_t>(b)] = ((midi % 12) + 12) % 12;
    }
    std::vector<std::complex<float>> buf(static_cast<size_t>(size));
    for (size_t start = 0; start + static_cast<size_t>(hop) <= n || start == 0; start += static_cast<size_t>(hop)) {
        double sumSq = 0;
        for (int i = 0; i < size; ++i) {
            const size_t idx = start + static_cast<size_t>(i);
            const float v = idx < n ? x[idx] : 0.0f;
            sumSq += static_cast<double>(v) * v;
            buf[static_cast<size_t>(i)] = {v * window[static_cast<size_t>(i)], 0.0f};
        }
        fft(buf);
        std::array<float, 12> ch{};
        for (int b = 1; b < size / 2; ++b) {
            const int pc = pcOf[static_cast<size_t>(b)];
            if (pc >= 0) ch[static_cast<size_t>(pc)] += std::abs(buf[static_cast<size_t>(b)]);
        }
        c.chroma.push_back(ch);
        c.rms.push_back(static_cast<float>(std::sqrt(sumSq / size)));
        if (start + static_cast<size_t>(size) >= n) break;
    }
    return c;
}

float pearson(const float* a, const float* b, int n) {
    double ma = 0, mb = 0;
    for (int i = 0; i < n; ++i) { ma += a[i]; mb += b[i]; }
    ma /= n;
    mb /= n;
    double sab = 0, saa = 0, sbb = 0;
    for (int i = 0; i < n; ++i) {
        sab += (a[i] - ma) * (b[i] - mb);
        saa += (a[i] - ma) * (a[i] - ma);
        sbb += (b[i] - mb) * (b[i] - mb);
    }
    return saa > 0 && sbb > 0 ? static_cast<float>(sab / std::sqrt(saa * sbb)) : 0.0f;
}

// Beat position (in beats, 0 = first downbeat) of a time, following the beat grid.
double beatPosition(const TempoInfo& t, double sec) {
    if (t.beats.size() < 2 || t.bpm <= 0) return sec * 2.0;  // no grid: 120 BPM from 0
    const auto& b = t.beats;
    const double period = 60.0 / t.bpm;
    double pos;
    if (sec <= b.front()) {
        pos = (sec - b.front()) / period;
    } else if (sec >= b.back()) {
        pos = static_cast<double>(b.size() - 1) + (sec - b.back()) / period;
    } else {
        const size_t i = static_cast<size_t>(std::upper_bound(b.begin(), b.end(), sec) - b.begin()) - 1;
        pos = static_cast<double>(i) + (sec - b[i]) / (b[i + 1] - b[i]);
    }
    return pos - static_cast<double>(t.firstDownbeat);
}

int drumOf(SoundType t) {
    switch (t) {
        case SoundType::Kick: return 0;
        case SoundType::Snare: return 1;
        case SoundType::HiHat: return 2;
        case SoundType::Crash: return 3;
        case SoundType::Tom: return 4;
        default: return 5;
    }
}

}  // namespace

TempoInfo detectTempo(const float* x, size_t n, int sampleRate) {
    TempoInfo info;
    if (n < static_cast<size_t>(sampleRate) * 3) return info;  // too short for a tempo
    const OnsetEnvelope e = onsetEnvelope(x, n, sampleRate);
    const std::vector<float>& env = e.all;
    const size_t frames = env.size();
    const double mean = std::accumulate(env.begin(), env.end(), 0.0) / static_cast<double>(frames);

    const int minLag = static_cast<int>(std::floor(60.0 * e.frameRate / 180.0));
    const int maxLag = static_cast<int>(std::ceil(60.0 * e.frameRate / 70.0));
    const int acLen = 2 * maxLag + 2;
    std::vector<double> ac(static_cast<size_t>(acLen), 0.0);
    for (int lag = 0; lag < acLen; ++lag) {
        double s = 0;
        for (size_t i = 0; i + static_cast<size_t>(lag) < frames; ++i)
            s += (env[i] - mean) * (env[i + static_cast<size_t>(lag)] - mean);
        ac[static_cast<size_t>(lag)] = s / static_cast<double>(frames - static_cast<size_t>(lag));
    }
    if (ac[0] <= 0) return info;

    // Score each tempo: its own periodicity plus the bar-level one, gently preferring ~120 BPM
    // so the doubled or halved tempo doesn't win.
    auto score = [&](int lag) {
        const double bpm = 60.0 * e.frameRate / lag;
        const double oct = std::log2(bpm / 120.0) / 0.9;
        return (ac[static_cast<size_t>(lag)] + 0.5 * ac[static_cast<size_t>(2 * lag)]) * std::exp(-0.5 * oct * oct);
    };
    int best = minLag;
    for (int lag = minLag; lag <= maxLag; ++lag)
        if (score(lag) > score(best)) best = lag;
    double lagExact = best;
    if (best > minLag && best < maxLag) {
        const double a = score(best - 1), b = score(best), c = score(best + 1);
        const double den = a - 2 * b + c;
        if (den < 0) lagExact += 0.5 * (a - c) / den;
    }
    const float conf = static_cast<float>(std::clamp(2.0 * ac[static_cast<size_t>(best)] / ac[0], 0.0, 1.0));
    if (conf < 0.05f) return info;
    info.bpm = static_cast<float>(60.0 * e.frameRate / lagExact);
    info.confidence = conf;

    // Beat phase: where a grid of this period lands on the most onset strength.
    const double period = lagExact;
    double phase = 0, phaseScore = -1;
    for (int p = 0; p < static_cast<int>(std::ceil(period)); ++p) {
        double s = 0;
        for (double t = p; t < static_cast<double>(frames); t += period)
            s += env[std::min(frames - 1, static_cast<size_t>(std::lround(t)))];
        if (s > phaseScore) {
            phaseScore = s;
            phase = p;
        }
    }
    // Follow the beat: each beat snaps to the strongest onset near where it is expected.
    std::vector<double> beatFrames;
    const double sigma = 0.08 * period;
    const int reach = static_cast<int>(0.15 * period) + 1;
    for (double t = phase; t < static_cast<double>(frames);) {
        const int c = static_cast<int>(std::lround(t));
        double bestW = 0, at = t;
        for (int i = std::max(0, c - reach); i <= std::min(static_cast<int>(frames) - 1, c + reach); ++i) {
            const double w = env[static_cast<size_t>(i)] * std::exp(-0.5 * ((i - t) / sigma) * ((i - t) / sigma));
            if (w > bestW) {
                bestW = w;
                at = i;
            }
        }
        // Only move a little towards the onset, so one off-beat hit can't drag the grid.
        const double beat = bestW > mean ? 0.5 * (t + at) : t;
        beatFrames.push_back(beat);
        t = beat + period;
    }
    for (double f : beatFrames) info.beats.push_back(frameTime(e, f));
    // Exact tempo: the straight line through the followed beats.
    if (info.beats.size() >= 8) {
        const double m = static_cast<double>(info.beats.size());
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (size_t i = 0; i < info.beats.size(); ++i) {
            const double xi = static_cast<double>(i);
            sx += xi;
            sy += info.beats[i];
            sxx += xi * xi;
            sxy += xi * info.beats[i];
        }
        const double slope = (m * sxy - sx * sy) / (m * sxx - sx * sx);
        if (slope > 0) info.bpm = static_cast<float>(60.0 / slope);
    }

    // Downbeat: of the 4 beat positions, the one with the most bass hits (kick on the 1).
    double bestD = -1;
    for (int d = 0; d < 4; ++d) {
        double s = 0;
        for (size_t k = static_cast<size_t>(d); k < beatFrames.size(); k += 4) {
            const size_t f = std::min(frames - 1, static_cast<size_t>(std::lround(beatFrames[k])));
            s += e.low[f] + 0.25 * env[f];
        }

        if (s > bestD) {
            bestD = s;
            info.firstDownbeat = d;
        }
    }
    if (static_cast<size_t>(info.firstDownbeat) >= info.beats.size()) info.firstDownbeat = 0;
    return info;
}

KeyInfo detectKey(const float* x, size_t n, int sampleRate) {
    KeyInfo key;
    if (n < static_cast<size_t>(sampleRate)) return key;
    const ChromaFrames c = chromaFrames(x, n, sampleRate);
    std::array<float, 12> sum{};
    for (const auto& ch : c.chroma)
        for (int i = 0; i < 12; ++i) sum[static_cast<size_t>(i)] += ch[static_cast<size_t>(i)];
    if (*std::max_element(sum.begin(), sum.end()) <= 0) return key;

    static const float kMajor[12] = {6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f};
    static const float kMinor[12] = {6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f};
    float best = -2, second = -2;
    for (int k = 0; k < 24; ++k) {
        float rotated[12];
        for (int pc = 0; pc < 12; ++pc) rotated[pc] = (k < 12 ? kMajor : kMinor)[(pc - k % 12 + 12) % 12];
        const float r = pearson(sum.data(), rotated, 12);
        if (r > best) {
            second = best;
            best = r;
            key.tonic = k % 12;
            key.minor = k >= 12;
        } else if (r > second) {
            second = r;
        }
    }
    key.confidence = std::clamp((best - second) * 8.0f + std::max(0.0f, best - 0.5f), 0.0f, 1.0f);
    // No clear key: weak match, or pitch content as flat as noise (e.g. drums only).
    const float peak = *std::max_element(sum.begin(), sum.end());
    const float avg = std::accumulate(sum.begin(), sum.end(), 0.0f) / 12.0f;
    if (best < 0.3f || peak < 1.5f * avg) {
        key.tonic = -1;
        key.confidence = 0;
    }
    return key;
}

std::vector<GrooveHit> detectGrooveHits(const float* x, size_t n, int sampleRate, float sensitivity,
                                        const std::function<void(float)>& progress) {
    std::vector<GrooveHit> hits;
    const std::vector<Chop> chops = analyzeSound(x, n, sampleRate, sensitivity, 0, n, true, progress);
    std::vector<float> peaks;
    for (const Chop& c : chops) {
        const size_t end = std::min(c.end, c.start + static_cast<size_t>(0.05 * sampleRate));
        float p = 0;
        for (size_t i = c.start; i < end; ++i) p = std::max(p, std::fabs(x[i]));
        peaks.push_back(p);
    }
    const float top = peaks.empty() ? 0.0f : *std::max_element(peaks.begin(), peaks.end());
    for (size_t i = 0; i < chops.size(); ++i) {
        GrooveHit h;
        h.seconds = static_cast<double>(chops[i].start) / sampleRate;
        h.drum = drumOf(chops[i].type);
        h.velocity = top > 0 ? std::clamp(std::sqrt(peaks[i] / top), 0.1f, 1.0f) : 0.8f;
        hits.push_back(h);
    }
    if (progress) progress(1.0f);
    return hits;
}

std::vector<uint8_t> grooveMidi(const std::vector<GrooveHit>& hits, const TempoInfo& tempo, bool quantize) {
    constexpr int kPpq = 480;
    const float bpm = tempo.bpm > 0 ? tempo.bpm : 120.0f;
    std::vector<double> pos;
    double minPos = 0, maxPos = 0;
    for (const GrooveHit& h : hits) {
        double p = beatPosition(tempo, h.seconds);
        if (quantize) p = std::round(p * 4.0) / 4.0;
        pos.push_back(p);
        minPos = std::min(minPos, p);
        maxPos = std::max(maxPos, p);
    }
    // Hits before the first downbeat (a pick-up) move whole bars later, so none is negative.
    const double shift = minPos < 0 ? 4.0 * std::ceil(-minPos / 4.0 - 1e-9) : 0.0;
    std::vector<MidiNote> notes;
    for (size_t i = 0; i < hits.size(); ++i) {
        MidiNote m;
        m.tick = static_cast<uint32_t>(std::max(0L, std::lround((pos[i] + shift) * kPpq)));
        m.note = kGmDrumNotes[static_cast<size_t>(std::clamp(hits[i].drum, 0, kExportRows - 1))];
        m.velocity = static_cast<int>(std::lround(hits[i].velocity * 127.0f));
        m.length = kPpq / 8;
        notes.push_back(m);
    }
    const double bars = std::max(1.0, std::ceil((maxPos + shift + 1e-6) / 4.0));
    return writeDrumMidi(std::move(notes), kPpq, bpm, static_cast<uint32_t>(bars * 4 * kPpq));
}

std::vector<float> grooveTemplate(const std::vector<GrooveHit>& hits, const TempoInfo& tempo) {
    std::vector<float> out(48, 0.0f);
    const double sixteenthMs = 60000.0 / (tempo.bpm > 0 ? tempo.bpm : 120.0) / 4.0;
    for (const GrooveHit& h : hits) {
        const double p = beatPosition(tempo, h.seconds) * 4.0;
        const long q = std::lround(p);
        const size_t slot = static_cast<size_t>(((q % 16) + 16) % 16);
        out[slot * 3] += static_cast<float>((p - static_cast<double>(q)) * sixteenthMs);
        out[slot * 3 + 1] += h.velocity;
        out[slot * 3 + 2] += 1.0f;
    }
    for (size_t s = 0; s < 16; ++s) {
        const float count = out[s * 3 + 2];
        if (count > 0) {
            out[s * 3] /= count;
            out[s * 3 + 1] /= count;
        }
    }
    return out;
}

std::vector<uint32_t> groovePattern(const std::vector<GrooveHit>& hits, const TempoInfo& tempo) {
    std::vector<uint32_t> rows(kExportRows, 0u);
    if (hits.empty()) return rows;
    std::array<std::array<int, 16>, kExportRows> count{};
    long firstBar = 0, lastBar = 0;
    bool any = false;
    for (const GrooveHit& h : hits) {
        const long q = std::lround(beatPosition(tempo, h.seconds) * 4.0);
        const long bar = q >= 0 ? q / 16 : (q - 15) / 16;
        firstBar = any ? std::min(firstBar, bar) : bar;
        lastBar = any ? std::max(lastBar, bar) : bar;
        any = true;
        count[static_cast<size_t>(std::clamp(h.drum, 0, kExportRows - 1))][static_cast<size_t>(((q % 16) + 16) % 16)]++;
    }
    const double bars = static_cast<double>(lastBar - firstBar + 1);
    for (size_t r = 0; r < static_cast<size_t>(kExportRows); ++r)
        for (size_t s = 0; s < 16; ++s)
            if (count[r][s] > 0 && count[r][s] >= std::max(1.0, 0.4 * bars)) rows[r] |= 1u << s;
    return rows;
}

std::vector<float> grooveVelocities(const std::vector<GrooveHit>& hits, const TempoInfo& tempo) {
    std::vector<float> sum(static_cast<size_t>(kExportRows) * 16, 0.0f), count(sum.size(), 0.0f);
    for (const GrooveHit& h : hits) {
        const long q = std::lround(beatPosition(tempo, h.seconds) * 4.0);
        const size_t i = static_cast<size_t>(std::clamp(h.drum, 0, kExportRows - 1)) * 16 +
                         static_cast<size_t>(((q % 16) + 16) % 16);
        sum[i] += h.velocity;
        count[i] += 1.0f;
    }
    for (size_t i = 0; i < sum.size(); ++i) sum[i] = count[i] > 0 ? sum[i] / count[i] : 0.0f;
    return sum;
}

std::vector<SongPart> detectSongParts(const float* x, size_t n, int sampleRate, const TempoInfo& tempo) {
    std::vector<SongPart> parts;
    const double length = static_cast<double>(n) / sampleRate;
    if (length <= 0) return parts;

    // Blocks: bars when there is a beat grid, else 2-second blocks.
    std::vector<double> edges{0.0};
    if (tempo.downbeats.size() >= 8) {
        for (double d : tempo.downbeats)
            if (d > edges.back() + 0.5) edges.push_back(d);
    } else if (tempo.bpm > 0 && tempo.beats.size() > static_cast<size_t>(tempo.firstDownbeat) + 8) {
        for (size_t k = static_cast<size_t>(tempo.firstDownbeat); k < tempo.beats.size(); k += 4)
            if (tempo.beats[k] > edges.back() + 0.5) edges.push_back(tempo.beats[k]);
    } else {
        for (double t = 2.0; t < length; t += 2.0) edges.push_back(t);
    }
    if (length > edges.back() + 0.5) edges.push_back(length);
    else edges.back() = length;
    const size_t blocks = edges.size() - 1;
    if (blocks < 8) {
        parts.push_back({0.0, length, PartLabel::Part, 0});
        return parts;
    }

    // Features per block: pitch content (normalised) and loudness in dB.
    const ChromaFrames c = chromaFrames(x, n, sampleRate);
    std::vector<std::array<float, 12>> chroma(blocks);
    std::vector<float> db(blocks, -90.0f);
    for (size_t b = 0; b < blocks; ++b) {
        std::array<float, 12> sum{};
        double sq = 0;
        int count = 0;
        for (size_t f = 0; f < c.chroma.size(); ++f) {
            const double t = (static_cast<double>(f) + 1.0) * c.frameSeconds;  // frame centre
            if (t < edges[b] || t >= edges[b + 1]) continue;
            for (int i = 0; i < 12; ++i) sum[static_cast<size_t>(i)] += c.chroma[f][static_cast<size_t>(i)];
            sq += static_cast<double>(c.rms[f]) * c.rms[f];
            ++count;
        }
        float norm = 0;
        for (float v : sum) norm += v * v;
        norm = std::sqrt(norm);
        for (int i = 0; i < 12; ++i) chroma[b][static_cast<size_t>(i)] = norm > 0 ? sum[static_cast<size_t>(i)] / norm : 0.0f;
        if (count > 0) db[b] = static_cast<float>(10.0 * std::log10(sq / count + 1e-12));
    }
    auto sim = [&](size_t i, size_t j) {
        float dot = 0;
        for (int k = 0; k < 12; ++k) dot += chroma[i][static_cast<size_t>(k)] * chroma[j][static_cast<size_t>(k)];
        return 0.7f * dot + 0.3f * std::exp(-std::fabs(db[i] - db[j]) / 6.0f);
    };

    // Novelty at each block edge: alike within each side, unlike across (checkerboard).
    const size_t L = 4;
    std::vector<float> novelty(blocks, 0.0f);
    for (size_t b = 2; b + 2 <= blocks; ++b) {
        const size_t a0 = b >= L ? b - L : 0;
        const size_t b1 = std::min(blocks, b + L);
        double within = 0, cross = 0;
        int nw = 0, nc = 0;
        for (size_t i = a0; i < b1; ++i)
            for (size_t j = i + 1; j < b1; ++j) {
                if ((i < b) == (j < b)) { within += sim(i, j); ++nw; }
                else { cross += sim(i, j); ++nc; }
            }
        if (nw > 0 && nc > 0) novelty[b] = static_cast<float>(within / nw - cross / nc);
    }
    double mean = 0, var = 0;
    for (float v : novelty) mean += v;
    mean /= static_cast<double>(blocks);
    for (float v : novelty) var += (v - mean) * (v - mean);
    const double threshold = mean + 0.5 * std::sqrt(var / static_cast<double>(blocks));

    // Strongest changes first, at least 4 blocks apart; changes on 4-bar lines are preferred.
    std::vector<size_t> order(blocks);
    std::iota(order.begin(), order.end(), 0);
    auto weight = [&](size_t b) { return novelty[b] * (b % 4 == 0 ? 1.15f : 1.0f); };
    std::sort(order.begin(), order.end(), [&](size_t a, size_t b) { return weight(a) > weight(b); });
    std::vector<size_t> cuts;
    for (size_t b : order) {
        if (novelty[b] <= threshold || novelty[b] <= 0.01f) break;
        if (b < 4 || b + 4 > blocks) continue;
        bool ok = true;
        for (size_t k : cuts) if ((b > k ? b - k : k - b) < 4) ok = false;
        if (ok) cuts.push_back(b);
    }
    std::sort(cuts.begin(), cuts.end());
    std::vector<size_t> bounds{0};
    bounds.insert(bounds.end(), cuts.begin(), cuts.end());
    bounds.push_back(blocks);
    const size_t segs = bounds.size() - 1;

    // Group parts that sound alike: same pitch content and similar loudness.
    std::vector<float> segDb(segs, 0.0f);
    for (size_t s = 0; s < segs; ++s) {
        for (size_t b = bounds[s]; b < bounds[s + 1]; ++b) segDb[s] += db[b];
        segDb[s] /= static_cast<float>(bounds[s + 1] - bounds[s]);
    }
    auto segSim = [&](size_t s, size_t t) {
        double sum = 0;
        int count = 0;
        for (size_t i = bounds[s]; i < bounds[s + 1]; ++i)
            for (size_t j = bounds[t]; j < bounds[t + 1]; ++j) { sum += sim(i, j); ++count; }
        return count ? sum / count : 0.0;
    };
    auto selfSim = [&](size_t s) { return segSim(s, s); };
    std::vector<int> group(segs);
    std::iota(group.begin(), group.end(), 0);
    for (size_t s = 0; s < segs; ++s)
        for (size_t t = 0; t < s; ++t) {
            if (group[s] != static_cast<int>(s)) break;
            const double alike = segSim(s, t) / std::max(1e-6, std::min(selfSim(s), selfSim(t)));
            if (alike > 0.97 && std::fabs(segDb[s] - segDb[t]) < 4.0f) group[s] = group[t];
        }

    // Names: the loudest repeated group is the chorus, other repeated groups are verses;
    // a one-off part is the intro at the start, the outro at the end, else a bridge.
    std::vector<int> groupCount(segs, 0);
    std::vector<double> groupDb(segs, 0.0);
    for (size_t s = 0; s < segs; ++s) {
        groupCount[static_cast<size_t>(group[s])]++;
        groupDb[static_cast<size_t>(group[s])] += segDb[s];
    }
    int chorus = -1;
    for (size_t g = 0; g < segs; ++g) {
        if (groupCount[g] < 2) continue;
        const double avg = groupDb[g] / groupCount[g];
        if (chorus < 0 || avg > groupDb[static_cast<size_t>(chorus)] / groupCount[static_cast<size_t>(chorus)])
            chorus = static_cast<int>(g);
    }
    for (size_t s = 0; s < segs; ++s) {
        SongPart p;
        p.start = edges[bounds[s]];
        p.end = edges[bounds[s + 1]];
        p.group = group[s];
        if (segs == 1) p.label = PartLabel::Part;
        else if (group[s] == chorus) p.label = PartLabel::Chorus;
        else if (groupCount[static_cast<size_t>(group[s])] >= 2) p.label = PartLabel::Verse;
        else if (s == 0) p.label = PartLabel::Intro;
        else if (s + 1 == segs) p.label = PartLabel::Outro;
        else p.label = PartLabel::Bridge;
        parts.push_back(p);
    }
    return parts;
}

size_t nearestAttack(const float* x, size_t n, int sampleRate, size_t pos, size_t maxDistance) {
    if (n == 0) return 0;
    pos = std::min(pos, n - 1);
    const size_t from = pos > maxDistance ? pos - maxDistance : 0;
    const size_t to = std::min(n, pos + maxDistance);
    const std::vector<size_t> onsets = detectOnsets(x + from, to - from, sampleRate, 0.6f);
    size_t best = pos;
    size_t bestDist = maxDistance + 1;
    for (size_t o : onsets) {
        const size_t at = from + o;
        const size_t d = at > pos ? at - pos : pos - at;
        if (d < bestDist) {
            bestDist = d;
            best = at;
        }
    }
    return best;
}
