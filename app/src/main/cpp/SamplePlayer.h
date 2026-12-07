#pragma once

#include <algorithm>
#include <atomic>
#include <mutex>
#include <utility>
#include <vector>

// Plays one mono sample between a start and end locator, mixed into the output buffer.
// Locators and the play position are fractions of the sample length (0..1), so they
// don't depend on the sample rate.
// setSample() runs on the UI thread; render() runs on the audio thread and never
// blocks or frees memory: if the UI thread holds the lock, that block is skipped.
class SamplePlayer {
public:
    // Drum pads: a new hit lets the one before ring on (a tail) instead of cutting it, and a
    // new sample loaded while one is sounding waits for the next hit (so nothing is cut off).
    void setPadMode(bool on) { padMode_ = on; }

    // [right], when given and as long as [data], makes the sample stereo (data is then the left).
    void setSample(std::vector<float> data, std::vector<float> right = {}) {
        std::vector<float> old, oldRight;
        if (right.size() != data.size()) right.clear();
        if (padMode_) {
            std::lock_guard<std::mutex> guard(lock_);
            if (playing_.load() || tailActive_.load()) {
                // Still sounding: the new sample waits in pending_ for the next hit.
                if (tailSrc_ == &pending_) {
                    // The tail is playing the waiting sample: keep that one alive for it.
                    old.swap(tailKeep_);
                    tailKeep_.swap(pending_);
                    tailSrc_ = &tailKeep_;
                }
                old.swap(pending_);   // anything that was waiting is replaced
                pending_ = std::move(data);
                hasPending_ = true;
                return;  // `old` is freed here, on the calling (UI) thread
            }
        }
        {
            std::lock_guard<std::mutex> guard(lock_);
            hasPending_ = false;
            tailActive_.store(false);
            tailSrc_ = nullptr;
            playing_.store(false);
            position_ = 0;
            positionFrac_.store(-1.0f);
            old.swap(data_);
            oldRight.swap(right_);
            data_ = std::move(data);
            right_ = std::move(right);
        }
        // `old` and `oldRight` are freed here, outside the lock, on the calling (UI) thread.
    }

    // Balance -1 (left) .. 1 (right); 0 plays both sides at full level.
    void setPan(float p) { pan_.store(std::clamp(p, -1.0f, 1.0f)); }

    void setRange(float start, float end) {
        start = std::clamp(start, 0.0f, 1.0f);
        end = std::clamp(end, 0.0f, 1.0f);
        if (end < start) std::swap(start, end);
        startFrac_.store(start);
        endFrac_.store(end);
    }

    // Where Play starts (fraction), e.g. where the user tapped. Outside the locators,
    // or negative, Play starts at the start locator. While playing, it jumps there.
    void setCue(float frac) {
        cueFrac_.store(frac);
        if (playing_.load()) restart_.store(true);
    }

    // Loudness (0..1) for the next renders, e.g. a drum hit's velocity.
    void setGain(float g) { gain_.store(std::clamp(g, 0.0f, 1.0f)); }
    // For the next play(): speed (2 = an octave up, 0.5 = an octave down) and decay (0..1:
    // the hit fades out over that share of its length; 1 = plays out in full).
    void setRate(float r) { rate_.store(std::clamp(r, 0.25f, 4.0f)); }
    void setDecay(float d) { decay_.store(std::clamp(d, 0.0f, 1.0f)); }

    // Looping: at the end locator, play goes on from the start locator instead of stopping.
    void setLooping(bool on) { looping_.store(on); }
    bool isLooping() const { return looping_.load(); }

    // Current play position as a fraction of the sample, or -1 when not playing.
    float position() const { return positionFrac_.load(); }

    void play() {
        restart_.store(true);
        playing_.store(true);
    }
    void stop() {
        playing_.store(false);
        sounding_.store(false);
        tailActive_.store(false);
        positionFrac_.store(-1.0f);
    }
    bool isPlaying() const { return playing_.load(); }

    // Adds the sample to an interleaved buffer.
    void render(float* out, int numFrames, int channels) {
        if (!playing_.load() && !tailActive_.load()) return;
        std::unique_lock<std::mutex> guard(lock_, std::try_to_lock);
        if (!guard.owns_lock()) return;
        if (padMode_ && playing_.load() && restart_.load()) {
            // A new hit: the one still sounding goes on as the tail.
            const size_t endNow = static_cast<size_t>(endFrac_.load() * static_cast<float>(data_.size()));
            if (sounding_.load() && position_ < endNow) {
                tailSrc_ = &data_;
                tailF_ = fpos_;
                tailRate_ = curRate_;
                tailEnvLen_ = envLen_;
                tailEnvDone_ = envDone_;
                tailEnd_ = endNow;
                tailGl_ = lastGl_;
                tailGr_ = lastGr_;
                tailActive_.store(true);
            }
            if (hasPending_) {
                // The waiting sample comes in now; the old one stays alive for the tail.
                data_.swap(pending_);
                right_.clear();
                hasPending_ = false;
                if (tailSrc_ == &data_) tailSrc_ = &pending_;
            }
        }
        if (tailActive_.load()) renderTail(out, numFrames, channels);
        if (!playing_.load()) return;
        const size_t size = data_.size();
        const size_t end = static_cast<size_t>(endFrac_.load() * static_cast<float>(size));
        if (restart_.exchange(false)) {
            const float start = startFrac_.load();
            const float cue = cueFrac_.load();
            const float from = (cue >= start && cue < endFrac_.load()) ? cue : start;
            position_ = static_cast<size_t>(from * static_cast<float>(size));
            fpos_ = static_cast<double>(position_);
            curRate_ = rate_.load();
            const float decay = decay_.load();
            envLen_ = decay < 1.0f ? std::max(32.0, decay * static_cast<double>(end - std::min(end, position_)) / curRate_) : 0.0;
            envDone_ = 0;
        }

        const bool loop = looping_.load();
        const float gain = gain_.load();
        const float pan = pan_.load();
        const float gl = gain * std::min(1.0f, 1.0f - pan);
        const float gr = gain * std::min(1.0f, 1.0f + pan);
        const bool stereo = !right_.empty();
        lastGl_ = gl;
        lastGr_ = gr;
        sounding_.store(true);
        const size_t loopStart = std::min(end, static_cast<size_t>(startFrac_.load() * static_cast<float>(size)));
        if (curRate_ == 1.0f && envLen_ <= 0) {
            for (int i = 0; i < numFrames; ++i, ++position_) {
                if (position_ >= end) {
                    if (!loop || end <= loopStart) break;
                    position_ = loopStart;
                }
                const float l = data_[position_];
                if (channels >= 2) {
                    out[i * channels] += l * gl;
                    out[i * channels + 1] += (stereo ? right_[position_] : l) * gr;
                    for (int c = 2; c < channels; ++c) out[i * channels + c] += l * gain;
                } else {
                    out[i] += (stereo ? .5f * (l + right_[position_]) : l) * gain;
                }
            }
            fpos_ = static_cast<double>(position_);
        } else {
            // Pitched (read at [curRate_] with linear interpolation) and/or fading out.
            for (int i = 0; i < numFrames; ++i) {
                if (fpos_ >= static_cast<double>(end)) {
                    if (!loop || end <= loopStart) break;
                    fpos_ = static_cast<double>(loopStart);
                }
                float e = 1.0f;
                if (envLen_ > 0) {
                    const double left = 1.0 - envDone_ / envLen_;
                    if (left <= 0) {
                        fpos_ = static_cast<double>(end);
                        break;
                    }
                    e = static_cast<float>(left * left);
                    envDone_ += 1;
                }
                const size_t k = static_cast<size_t>(fpos_);
                const size_t k2 = k + 1 < end ? k + 1 : k;
                const float fr = static_cast<float>(fpos_ - static_cast<double>(k));
                const float l = (data_[k] + fr * (data_[k2] - data_[k])) * e;
                const float r = stereo ? (right_[k] + fr * (right_[k2] - right_[k])) * e : l;
                if (channels >= 2) {
                    out[i * channels] += l * gl;
                    out[i * channels + 1] += r * gr;
                    for (int c = 2; c < channels; ++c) out[i * channels + c] += l * gain;
                } else {
                    out[i] += (stereo ? .5f * (l + r) : l) * gain;
                }
                fpos_ += curRate_;
            }
            position_ = static_cast<size_t>(fpos_);
        }
        if (position_ >= end && !(loop && end > loopStart)) {
            playing_.store(false);
            sounding_.store(false);
            positionFrac_.store(-1.0f);
        } else {
            positionFrac_.store(static_cast<float>(position_) / static_cast<float>(size));
        }
    }

private:
    // Under lock_, audio thread: the previous hit ringing on to its end.
    void renderTail(float* out, int numFrames, int channels) {
        const std::vector<float>* src = tailSrc_;
        if (!src) { tailActive_.store(false); return; }
        const size_t n = std::min(tailEnd_, src->size());
        const double end = static_cast<double>(n);
        bool done = false;
        for (int i = 0; i < numFrames; ++i) {
            if (tailF_ >= end) { done = true; break; }
            float e = 1.0f;
            if (tailEnvLen_ > 0) {
                const double left = 1.0 - tailEnvDone_ / tailEnvLen_;
                if (left <= 0) { done = true; break; }
                e = static_cast<float>(left * left);
                tailEnvDone_ += 1;
            }
            const size_t k = static_cast<size_t>(tailF_);
            const size_t k2 = k + 1 < n ? k + 1 : k;
            const float fr = static_cast<float>(tailF_ - static_cast<double>(k));
            const float v = ((*src)[k] + fr * ((*src)[k2] - (*src)[k])) * e;
            if (channels >= 2) {
                out[i * channels] += v * tailGl_;
                out[i * channels + 1] += v * tailGr_;
            } else {
                out[i] += v * .5f * (tailGl_ + tailGr_);
            }
            tailF_ += tailRate_;
        }
        if (done || tailF_ >= end) {
            tailActive_.store(false);
            tailSrc_ = nullptr;
        }
    }

    bool padMode_ = false;
    std::vector<float> pending_;
    bool hasPending_ = false;
    std::vector<float> tailKeep_;
    const std::vector<float>* tailSrc_ = nullptr;
    size_t tailEnd_ = 0;
    double tailF_ = 0, tailEnvLen_ = 0, tailEnvDone_ = 0;
    float tailRate_ = 1.0f;
    // The hit playing now: exact read position, speed, and fade (output frames; 0 = none).
    double fpos_ = 0, envLen_ = 0, envDone_ = 0;
    float curRate_ = 1.0f;
    std::atomic<float> rate_{1.0f};
    std::atomic<float> decay_{1.0f};
    float tailGl_ = 1, tailGr_ = 1, lastGl_ = 1, lastGr_ = 1;
    std::atomic<bool> sounding_{false};
    std::atomic<bool> tailActive_{false};
    std::mutex lock_;
    std::vector<float> data_;
    std::vector<float> right_;
    size_t position_ = 0;
    std::atomic<bool> playing_{false};
    std::atomic<bool> restart_{false};
    std::atomic<bool> looping_{false};
    std::atomic<float> gain_{1.0f};
    std::atomic<float> pan_{0.0f};
    std::atomic<float> startFrac_{0.0f};
    std::atomic<float> endFrac_{1.0f};
    std::atomic<float> positionFrac_{-1.0f};
    std::atomic<float> cueFrac_{-1.0f};
};
