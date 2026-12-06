#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <memory>
#include <mutex>
#include <vector>

// The 18 effects, running live on everything the app plays (the metronome stays dry), and
// offline on a whole sound with the same code. Each effect has one amount, 0..1; 0 = off.
// No Oboe dependency, so it can be tested on a desktop.
namespace fx {

// Same order as EFFECTS in NewPages.kt.
enum Type {
    DELAY, TEMPO_DELAY, REVERB, TIMBRE, CRUSH, PITCH, COMB, RING_MOD, STUTTER,
    GATE, FILTER, CUTTER, REVERSE, DOUBLER, TALKBOX, FLANGER, COMPRESSOR, DISTORTION, COUNT
};

constexpr double kPi = 3.14159265358979323846;

// 12 dB/octave low- or high-pass (RBJ, Q 0.707), state kept when the frequency changes.
struct Biquad {
    double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
    double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
    void set(int rate, float hz, bool lowPass) {
        const double f = std::clamp(static_cast<double>(hz), 20.0, rate * 0.45);
        const double w0 = 2 * kPi * f / rate;
        const double alpha = std::sin(w0) / (2 * 0.7071);
        const double c = std::cos(w0);
        const double a0 = 1 + alpha;
        if (lowPass) { b0 = (1 - c) / 2; b1 = 1 - c; b2 = (1 - c) / 2; }
        else { b0 = (1 + c) / 2; b1 = -(1 + c); b2 = (1 + c) / 2; }
        b0 /= a0; b1 /= a0; b2 /= a0;
        a1 = -2 * c / a0;
        a2 = (1 - alpha) / a0;
    }
    float run(float x) {
        const double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        x2 = x1; x1 = x; y2 = y1; y1 = y;
        return static_cast<float>(y);
    }
};

// Delay line: push one sample at a time, read what was pushed d samples ago (d >= 1).
struct Ring {
    std::vector<float> buf;
    size_t w = 0;
    void init(size_t n) { buf.assign(std::max<size_t>(n, 2), 0.0f); w = 0; }
    size_t size() const { return buf.size(); }
    void push(float x) { buf[w] = x; if (++w == buf.size()) w = 0; }
    float read(size_t d) const {
        d = std::clamp<size_t>(d, 1, buf.size());
        return buf[(w + buf.size() - d) % buf.size()];
    }
    float readFrac(float d) const {
        d = std::clamp(d, 1.0f, static_cast<float>(buf.size() - 1));
        const size_t a = static_cast<size_t>(d);
        const float t = d - static_cast<float>(a);
        return read(a) * (1 - t) + read(a + 1) * t;
    }
};

// One effect on one channel with all its state. Made on the UI thread (it allocates),
// run on the audio thread (it does not).
class Unit {
public:
    Unit(int type, int rate, int channel) : type_(type), rate_(rate), channel_(channel) {
        const auto sec = [rate](double s) { return static_cast<size_t>(rate * s) + 4; };
        const size_t maxBeat = sec(1.5);  // 40 BPM
        switch (type) {
            case DELAY: case TEMPO_DELAY: ring_.init(sec(2.0)); break;
            case REVERB: {
                const double k = rate / 44100.0;
                const int spread = channel == 1 ? 23 : 0;
                const int combs[4] = {1116, 1188, 1277, 1356};
                for (int i = 0; i < 4; ++i) comb_[i].init(static_cast<size_t>((combs[i] + spread) * k));
                ap_[0].init(static_cast<size_t>((556 + spread) * k));
                ap_[1].init(static_cast<size_t>((441 + spread) * k));
                break;
            }
            case TIMBRE: bq_.set(rate, 800.0f, true); break;
            case PITCH: ring_.init(sec(0.06)); break;
            case COMB: ring_.init(sec(0.011)); break;
            case STUTTER: ring_.init(maxBeat / 4 + 2); break;
            case CUTTER: ring_.init(sec(6.0)); break;
            case REVERSE: ring_.init(sec(4.2)); break;
            case DOUBLER: ring_.init(sec(0.03)); break;
            case FLANGER: ring_.init(sec(0.01)); break;
            case DISTORTION: bq_.set(rate, 6000.0f, true); break;
            default: break;
        }
    }
    int type() const { return type_; }

    // [x] in place, [n] samples, amount [a] (> 0), [beat] samples per beat, [clock] = the
    // number of samples played since the clock started, at x[0].
    void process(float* x, int n, float a, int beat, int64_t clock) {
        beat = std::max(beat, 8);
        const float rate = static_cast<float>(rate_);
        switch (type_) {
            case DELAY: case TEMPO_DELAY: {
                const size_t d = type_ == DELAY ? static_cast<size_t>(rate * 0.3f)
                                                : static_cast<size_t>(beat) * 3 / 4;
                const float fb = type_ == DELAY ? 0.3f + 0.5f * a : 0.45f;
                for (int i = 0; i < n; ++i) {
                    const float bd = ring_.read(d);
                    ring_.push(x[i] + bd * fb);
                    x[i] = x[i] + a * bd;
                }
                break;
            }
            case REVERB: {
                const float room = 0.72f + 0.25f * a;
                for (int i = 0; i < n; ++i) {
                    float wet = 0;
                    for (int k = 0; k < 4; ++k) {
                        const float out = comb_[k].read(comb_[k].size());
                        lp_[k] = out * 0.7f + lp_[k] * 0.3f;
                        comb_[k].push(x[i] * 0.25f + lp_[k] * room);
                        wet += out;
                    }
                    for (auto& ap : ap_) {
                        const float b = ap.read(ap.size());
                        const float out = -wet + b;
                        ap.push(wet + b * 0.5f);
                        wet = out;
                    }
                    x[i] = x[i] * (1 - 0.8f * a) + wet * 0.8f * a + x[i] * 0.2f * a;
                }
                break;
            }
            case TIMBRE:
                for (int i = 0; i < n; ++i) {
                    const float low = bq_.run(x[i]);
                    x[i] = low * 2 * (1 - a) + (x[i] - low) * 2 * a;
                }
                break;
            case CRUSH: {
                const float levels = std::pow(2.0f, 16.0f - 13.0f * a);
                const int hold = 1 + static_cast<int>(a * 15);
                for (int i = 0; i < n; ++i) {
                    if (count_ >= hold) count_ = 0;
                    if (count_++ == 0) held_ = static_cast<float>(static_cast<int>(x[i] * levels)) / levels;
                    x[i] = held_;
                }
                break;
            }
            case PITCH: {
                const int st = static_cast<int>((a - 0.5f) * 24.0f);
                const float ratio = std::pow(2.0f, st / 12.0f);
                const float win = rate * 0.05f;
                for (int i = 0; i < n; ++i) {
                    ring_.push(x[i]);
                    if (st == 0) continue;
                    // Two read heads half a window apart, sliding at (1 - ratio), cross-faded.
                    phase_ += 1.0 - ratio;
                    while (phase_ < 0) phase_ += win;
                    while (phase_ >= win) phase_ -= win;
                    float d2 = static_cast<float>(phase_) + win / 2;
                    if (d2 >= win) d2 -= win;
                    const float d1 = static_cast<float>(phase_);
                    const float g1 = 1 - std::fabs(2 * d1 / win - 1);
                    const float g2 = 1 - std::fabs(2 * d2 / win - 1);
                    x[i] = ring_.readFrac(d1 + 1) * g1 + ring_.readFrac(d2 + 1) * g2;
                }
                break;
            }
            case COMB: {
                const size_t d = std::max<size_t>(1, static_cast<size_t>(rate * (0.001f + 0.009f * (1 - a))));
                const float fb = 0.5f + 0.4f * a;
                const float m = 0.5f + 0.5f * a;
                for (int i = 0; i < n; ++i) {
                    const float y = x[i] + ring_.read(d) * fb;
                    ring_.push(y);
                    x[i] = x[i] * (1 - m) + y * (1 - fb) * m;
                }
                break;
            }
            case RING_MOD: {
                const double hz = 30.0 * std::pow(2.0, a * 5.0);
                const float m = 0.4f + 0.6f * a;
                for (int i = 0; i < n; ++i) {
                    const float s = x[i] * static_cast<float>(std::sin(phase_));
                    phase_ += 2 * kPi * hz / rate;
                    if (phase_ > 2 * kPi) phase_ -= 2 * kPi;
                    x[i] = x[i] * (1 - m) + s * m;
                }
                break;
            }
            case STUTTER: {
                // In each beat the first 1/16 note repeats for [a] of the beat.
                const int64_t slice = std::min<int64_t>(beat / 4, static_cast<int64_t>(ring_.size()) - 1);
                const int64_t rep = static_cast<int64_t>(beat * a);
                for (int i = 0; i < n; ++i) {
                    const int64_t p = (clock + i) % beat;
                    if (p < slice) ring_.buf[static_cast<size_t>(p)] = x[i];
                    else if (p < rep) x[i] = ring_.buf[static_cast<size_t>(p % slice)];
                }
                break;
            }
            case GATE: {
                const int64_t step = std::max(1, beat / 4);
                const int64_t open = std::max<int64_t>(1, static_cast<int64_t>(step * (1 - 0.85f * a)));
                const int64_t ramp = std::max<int64_t>(1, std::min<int64_t>(64, open / 4));
                for (int i = 0; i < n; ++i) {
                    const int64_t p = (clock + i) % step;
                    float g = 0;
                    if (p < ramp) g = static_cast<float>(p) / ramp;
                    else if (p < open) g = 1;
                    else if (p < open + ramp) g = 1 - static_cast<float>(p - open) / ramp;
                    x[i] *= g;
                }
                break;
            }
            case FILTER: {
                if (std::fabs(a - lastA_) > 1e-4f) {
                    bq_.set(rate_, 20000.0f * std::pow(2.0f, -a * 7.0f), true);
                    lastA_ = a;
                }
                for (int i = 0; i < n; ++i) x[i] = bq_.run(x[i]);
                break;
            }
            case CUTTER: {
                // 1/8 notes: each one plays as it is, silent, or as one of the last 7 (same choices every time).
                const int64_t slice = std::min<int64_t>(std::max(1, beat / 2), static_cast<int64_t>(ring_.size()) / 8);
                for (int i = 0; i < n; ++i) {
                    const int64_t o = (clock + i) % slice;
                    if (o == 0 || cutBack_ < 0) {
                        const float r = nextRandom();
                        if (r < a * 0.35f) cutBack_ = 0;                                   // silent
                        else if (r < a * 0.9f) cutBack_ = 1 + static_cast<int>(nextRandom() * 7);  // an earlier one
                        else cutBack_ = 8;                                                  // as it is
                    }
                    ring_.push(x[i]);
                    if (cutBack_ == 0) x[i] = 0;
                    else if (cutBack_ < 8) x[i] = ring_.read(static_cast<size_t>(cutBack_ * slice) + 1);
                }
                break;
            }
            case REVERSE: {
                // Each chunk (1/16 note to a bar) plays the one before it backwards.
                int64_t chunk = static_cast<int64_t>(beat / 4.0f * std::pow(2.0f, a * 4.0f));
                chunk = std::clamp<int64_t>(chunk, 16, (static_cast<int64_t>(ring_.size()) - 2) / 2);
                for (int i = 0; i < n; ++i) {
                    const int64_t q = (clock + i) % chunk;
                    ring_.push(x[i]);
                    x[i] = ring_.read(static_cast<size_t>(2 * q + 2));
                }
                break;
            }
            case DOUBLER: {
                const float d1 = rate * 0.015f, d2 = rate * 0.023f, depth = rate * 0.002f;
                for (int i = 0; i < n; ++i) {
                    const double t = static_cast<double>(clock + i) / rate;
                    ring_.push(x[i]);
                    const float l = ring_.readFrac(d1 + depth * static_cast<float>(std::sin(2 * kPi * 0.8 * t)) + 1);
                    const float r = ring_.readFrac(d2 + depth * static_cast<float>(std::sin(2 * kPi * 1.1 * t + 1)) + 1);
                    x[i] = x[i] * (1 - 0.4f * a) + (l + r) * 0.5f * a;
                }
                break;
            }
            case TALKBOX: {
                static constexpr float f1[5] = {730, 530, 270, 570, 300};
                static constexpr float f2[5] = {1090, 1840, 2290, 840, 870};
                const float q = 0.12f;
                for (int i = 0; i < n; ++i) {
                    const int64_t at = clock + i;
                    if (at % 64 == 0 || c1_ == 0) {
                        const double pos = std::fmod(static_cast<double>(at) / beat, 5.0);
                        const int v = static_cast<int>(pos);
                        const float t = static_cast<float>(pos - v);
                        const int w = (v + 1) % 5;
                        c1_ = static_cast<float>(2 * std::sin(kPi * (f1[v] * (1 - t) + f1[w] * t) / rate));
                        c2_ = static_cast<float>(2 * std::sin(kPi * (f2[v] * (1 - t) + f2[w] * t) / rate));
                    }
                    const float h1 = x[i] - l1_ - q * b1_; b1_ += c1_ * h1; l1_ += c1_ * b1_;
                    const float h2 = x[i] - l2_ - q * b2_; b2_ += c2_ * h2; l2_ += c2_ * b2_;
                    const float y = (b1_ + b2_ * 0.7f) * 0.5f;
                    x[i] = x[i] * (1 - a) + y * a;
                }
                break;
            }
            case FLANGER: {
                const float base = rate * 0.003f, depth = rate * 0.0025f * (0.3f + a);
                for (int i = 0; i < n; ++i) {
                    const float d = base + depth * static_cast<float>(std::sin(2 * kPi * 0.35 * (clock + i) / rate));
                    const float yd = ring_.readFrac(d);
                    ring_.push(x[i] + yd * 0.6f * a);
                    x[i] = (x[i] + yd * a) / (1 + a * 0.6f);
                }
                break;
            }
            case COMPRESSOR: {
                const float threshold = -6.0f - 30.0f * a;
                const float ratio = 2.0f + 8.0f * a;
                const float att = static_cast<float>(std::exp(-1.0 / (rate * 0.005)));
                const float rel = static_cast<float>(std::exp(-1.0 / (rate * 0.08)));
                const float makeup = std::pow(10.0f, -threshold * (1 - 1 / ratio) / 20.0f * 0.6f);
                for (int i = 0; i < n; ++i) {
                    const float v = std::fabs(x[i]);
                    env_ = v > env_ ? att * env_ + (1 - att) * v : rel * env_ + (1 - rel) * v;
                    const float db = 20.0f * std::log10(std::max(env_, 1e-6f));
                    const float over = db - threshold;
                    const float gainDb = over > 0 ? -over * (1 - 1 / ratio) : 0.0f;
                    x[i] *= std::pow(10.0f, gainDb / 20.0f) * makeup;
                }
                break;
            }
            case DISTORTION: {
                const float g = 1 + 30 * a;
                for (int i = 0; i < n; ++i)
                    x[i] = bq_.run(std::clamp(x[i] * g, -0.6f, 0.6f) / 0.6f * 0.8f);
                break;
            }
            default: break;
        }
    }

private:
    float nextRandom() {
        seed_ = seed_ * 1664525u + 1013904223u;
        return static_cast<float>(seed_ >> 8) / 16777216.0f;
    }

    int type_, rate_, channel_;
    Ring ring_;
    std::array<Ring, 4> comb_;
    std::array<float, 4> lp_{};
    std::array<Ring, 2> ap_;
    Biquad bq_;
    float lastA_ = -1;
    int count_ = 0;
    float held_ = 0;
    double phase_ = 0;
    int cutBack_ = -1;
    uint32_t seed_ = 7;
    float c1_ = 0, c2_ = 0, l1_ = 0, b1_ = 0, l2_ = 0, b2_ = 0;
    float env_ = 0;
};

// The effect chain on the output: up to 18 effects in order, on the first two channels.
class MasterFx {
public:
    static constexpr int kMaxSlots = COUNT;

    // UI thread. Sets the effects, in order; an effect that stays in the same place keeps its
    // state (so its tail rings on). Builds what it needs here, never on the audio thread.
    void setChain(const std::vector<int>& types) {
        std::vector<int> t;
        for (int v : types) if (v >= 0 && v < COUNT && static_cast<int>(t.size()) < kMaxSlots) t.push_back(v);
        std::lock_guard<std::mutex> guard(lock_);
        wanted_ = t;
        rebuild();
    }
    // UI thread, or once before the stream starts: the stream's sample rate.
    void setRate(int rate) {
        std::lock_guard<std::mutex> guard(lock_);
        if (rate == rate_ || rate <= 0) return;
        rate_ = rate;
        units_.clear();  // made again at the new rate
        rebuild();
    }
    void setAmount(int slot, float a) {
        if (slot >= 0 && slot < kMaxSlots) amounts_[static_cast<size_t>(slot)].store(std::clamp(a, 0.0f, 1.0f));
    }
    void setBpm(float bpm) { bpm_.store(std::clamp(bpm, 40.0f, 240.0f)); }
    void setOn(bool on) { on_.store(on); }
    bool isOn() const { return on_.load(); }
    // Starts the beat clock again, e.g. when the drum machine starts, so Gate, Stutter and
    // the rest line up with the pattern.
    void resetClock() { resetClock_.store(true); }

    // Audio thread: runs the chain on an interleaved buffer.
    void process(float* out, int frames, int channels) {
        if (resetClock_.exchange(false)) clock_ = 0;
        const int64_t start = clock_;
        clock_ += frames;
        if (!on_.load() || frames <= 0) return;
        std::unique_lock<std::mutex> guard(lock_, std::try_to_lock);
        if (!guard.owns_lock() || units_.empty() || rate_ <= 0) return;
        const int beat = static_cast<int>(60.0f / bpm_.load() * rate_);
        const int chans = std::min(channels, 2);
        for (int done = 0; done < frames; done += kBlock) {
            const int n = std::min(kBlock, frames - done);
            for (int c = 0; c < chans; ++c) {
                for (int i = 0; i < n; ++i) scratch_[i] = out[(done + i) * channels + c];
                for (size_t s = 0; s < units_.size(); ++s) {
                    const float a = amounts_[s].load();
                    if (a > 0.0f && units_[s][c]) units_[s][c]->process(scratch_.data(), n, a, beat, start + done);
                }
                for (int i = 0; i < n; ++i) out[(done + i) * channels + c] = scratch_[i];
            }
            // A third channel and on (rare) gets the first channel's result.
            for (int c = 2; c < channels; ++c)
                for (int i = 0; i < n; ++i) out[(done + i) * channels + c] = out[(done + i) * channels];
        }
    }

    // The chain on a whole mono sound, offline. With [loop] the sound is run twice and the
    // second pass kept, so tails from the end come round to the start of a loop.
    static std::vector<float> render(const float* x, size_t n, int rate, float bpm,
                                     const std::vector<int>& types, const std::vector<float>& amounts, bool loop) {
        std::vector<float> y(x, x + n);
        if (n == 0 || rate <= 0) return y;
        MasterFx m;
        m.setRate(rate);
        m.setChain(types);
        m.setBpm(bpm);
        for (size_t s = 0; s < amounts.size(); ++s) m.setAmount(static_cast<int>(s), amounts[s]);
        m.setOn(true);
        if (loop) {
            std::vector<float> first(x, x + n);
            m.process(first.data(), static_cast<int>(n), 1);
            m.clock_ = 0;
        }
        for (size_t done = 0; done < n;) {
            const int k = static_cast<int>(std::min<size_t>(n - done, 1 << 20));
            m.process(y.data() + done, k, 1);
            done += static_cast<size_t>(k);
        }
        for (float& v : y) v = std::clamp(v, -1.0f, 1.0f);
        return y;
    }

private:
    static constexpr int kBlock = 256;

    // Under lock_: units for wanted_, reusing ones of the same type in the same place.
    void rebuild() {
        if (rate_ <= 0) return;
        std::vector<std::array<std::unique_ptr<Unit>, 2>> next(wanted_.size());
        for (size_t s = 0; s < wanted_.size(); ++s)
            for (int c = 0; c < 2; ++c) {
                if (s < units_.size() && units_[s][c] && units_[s][c]->type() == wanted_[s])
                    next[s][c] = std::move(units_[s][c]);
                else
                    next[s][c] = std::make_unique<Unit>(wanted_[s], rate_, c);
            }
        units_.swap(next);
        // `next` (the old units) is freed here, on this (UI) thread.
    }

    std::mutex lock_;
    std::vector<int> wanted_;
    std::vector<std::array<std::unique_ptr<Unit>, 2>> units_;
    int rate_ = 0;
    std::array<std::atomic<float>, kMaxSlots> amounts_{};
    std::atomic<float> bpm_{120.0f};
    std::atomic<bool> on_{true};
    std::atomic<bool> resetClock_{false};
    int64_t clock_ = 0;
    std::array<float, kBlock> scratch_{};
};

}  // namespace fx
