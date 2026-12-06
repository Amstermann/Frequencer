#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>

// Drum machine clock: a pattern of kRows rows (one per drum) by kSteps 16th-note steps.
// The UI thread edits the pattern and tempo; the audio thread calls process() once per
// buffer and gets told, sample-accurately, which steps start inside that buffer.
// Groove feel (optional): each step can be played early or late by up to kMaxShiftMs, and
// each row/step has its own loudness, e.g. taken from a drum groove found in a song.
class StepSequencer {
public:
    static constexpr int kRows = 6;  // kick, snare, hi-hat, crash, tom, other
    static constexpr int kSteps = 16;
    static constexpr float kMaxShiftMs = 60.0f;

    StepSequencer() {
        for (auto& row : velocity_)
            for (auto& v : row) v.store(1.0f);
        for (auto& row : userVelocity_)
            for (auto& v : row) v.store(1.0f);
        for (auto& o : offsetMs_) o.store(0.0f);
    }

    // Groove feel: timing of each step in ms (late > 0) and loudness per row and step.
    void setFeelOn(bool on) { feelOn_.store(on); }
    bool feelOn() const { return feelOn_.load(); }
    void setStepOffset(int step, float ms) {
        if (step >= 0 && step < kSteps) offsetMs_[step].store(std::clamp(ms, -kMaxShiftMs, kMaxShiftMs));
    }
    void setVelocity(int row, int step, float v) {
        if (row >= 0 && row < kRows && step >= 0 && step < kSteps) velocity_[row][step].store(std::clamp(v, 0.0f, 1.0f));
    }
    // Loudness the user set for a row's step (e.g. the hi-hat velocity lane), with or without feel.
    void setUserVelocity(int row, int step, float v) {
        if (row >= 0 && row < kRows && step >= 0 && step < kSteps) userVelocity_[row][step].store(std::clamp(v, 0.0f, 1.0f));
    }
    // Loudness to play this row's hit on this step: the user's, times the groove's when feel is on.
    float velocity(int row, int step) const {
        if (row < 0 || row >= kRows || step < 0 || step >= kSteps) return 1.0f;
        const float user = userVelocity_[row][step].load();
        return feelOn_.load() ? user * velocity_[row][step].load() : user;
    }

    void setStep(int row, int step, bool on) {
        if (row < 0 || row >= kRows || step < 0 || step >= kSteps) return;
        const uint32_t bit = 1u << step;
        if (on) rows_[row].fetch_or(bit);
        else rows_[row].fetch_and(~bit);
    }
    bool step(int row, int step) const {
        if (row < 0 || row >= kRows || step < 0 || step >= kSteps) return false;
        return (rows_[row].load() >> step) & 1u;
    }
    uint32_t rowMask(int row) const { return row >= 0 && row < kRows ? rows_[row].load() : 0; }

    void setBpm(float bpm) { bpm_.store(bpm < 20 ? 20 : (bpm > 300 ? 300 : bpm)); }
    float bpm() const { return bpm_.load(); }

    void play() {
        restart_.store(true);
        playing_.store(true);
    }
    void stop() {
        playing_.store(false);
        current_.store(-1);
    }
    bool isPlaying() const { return playing_.load(); }
    // Like a DJ's jog wheel: plays faster (>1) or slower (<1) while held, so the beat drifts
    // ahead or behind; 1 = normal.
    void setBend(float f) { bend_.store(std::clamp(f, 0.5f, 2.0f)); }
    // Moves the beat [ms] later (or earlier when negative) from the next buffer on, to line
    // it up with something else playing.
    void nudge(float ms) {
        float cur = nudgeMs_.load();
        while (!nudgeMs_.compare_exchange_weak(cur, cur + ms)) {}
    }
    // Step being heard now (for the UI), or -1 when stopped.
    int currentStep() const { return current_.load(); }

    // Audio thread. Calls onStep(frameOffset, step) for every step that starts within the
    // next numFrames frames, in order. Steps are 16th notes at the current tempo. With groove
    // feel on, every step is played kMaxShiftMs later plus its own offset (so early steps work).
    template <typename OnStep>
    void process(int numFrames, int sampleRate, OnStep onStep) {
        if (!playing_.load() || sampleRate <= 0) {
            pendingCount_ = 0;
            return;
        }
        const double perStep = sampleRate * 60.0 / (bpm_.load() * bend_.load()) / 4.0;
        if (restart_.exchange(false)) {
            next_ = 0;  // first step right at the start of this buffer
            step_ = 0;
            pendingCount_ = 0;
        }
        const bool feel = feelOn_.load();
        const double msToFrames = sampleRate / 1000.0;
        next_ += nudgeMs_.exchange(0.0f) * msToFrames;
        const double lead = feel ? kMaxShiftMs * msToFrames : 0.0;
        while (next_ < numFrames) {
            const double off = feel ? offsetMs_[step_].load() * msToFrames : 0.0;
            if (pendingCount_ < kMaxPending) pending_[pendingCount_++] = {next_ + lead + off, step_};
            step_ = (step_ + 1) % kSteps;
            next_ += perStep;
        }
        next_ -= numFrames;
        // Play what is due in this buffer, in time order; the rest waits.
        std::sort(pending_.begin(), pending_.begin() + pendingCount_,
                  [](const Pending& a, const Pending& b) { return a.at < b.at; });
        int kept = 0;
        for (int i = 0; i < pendingCount_; ++i) {
            Pending p = pending_[i];
            if (p.at < numFrames) {
                onStep(p.at < 0 ? 0 : static_cast<int>(p.at), p.step);
                current_.store(p.step);
            } else {
                p.at -= numFrames;
                pending_[kept++] = p;
            }
        }
        pendingCount_ = kept;
    }

private:
    std::array<std::atomic<uint32_t>, kRows> rows_{};
    std::atomic<float> bpm_{120.0f};
    std::atomic<bool> playing_{false};
    std::atomic<bool> restart_{false};
    std::atomic<int> current_{-1};
    double next_ = 0;  // frames until the next step (audio thread only)
    int step_ = 0;     // next step to play (audio thread only)

    std::array<std::array<std::atomic<float>, kSteps>, kRows> velocity_;
    std::array<std::array<std::atomic<float>, kSteps>, kRows> userVelocity_;
    std::array<std::atomic<float>, kSteps> offsetMs_;
    std::atomic<bool> feelOn_{false};
    std::atomic<float> nudgeMs_{0.0f};
    std::atomic<float> bend_{1.0f};
    // Steps whose time has been worked out but not reached yet (audio thread only).
    struct Pending {
        double at;
        int step;
    };
    static constexpr int kMaxPending = 16;
    std::array<Pending, kMaxPending> pending_{};
    int pendingCount_ = 0;
};
