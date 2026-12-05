#pragma once

#include <array>
#include <atomic>
#include <cstdint>

// Drum machine clock: a pattern of kRows rows (one per drum) by kSteps 16th-note steps.
// The UI thread edits the pattern and tempo; the audio thread calls process() once per
// buffer and gets told, sample-accurately, which steps start inside that buffer.
class StepSequencer {
public:
    static constexpr int kRows = 6;  // kick, snare, hi-hat, crash, tom, other
    static constexpr int kSteps = 16;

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
    // Step being heard now (for the UI), or -1 when stopped.
    int currentStep() const { return current_.load(); }

    // Audio thread. Calls onStep(frameOffset, step) for every step that starts within the
    // next numFrames frames, in order. Steps are 16th notes at the current tempo.
    template <typename OnStep>
    void process(int numFrames, int sampleRate, OnStep onStep) {
        if (!playing_.load() || sampleRate <= 0) return;
        const double perStep = sampleRate * 60.0 / bpm_.load() / 4.0;
        if (restart_.exchange(false)) {
            next_ = 0;  // first step right at the start of this buffer
            step_ = 0;
        }
        while (next_ < numFrames) {
            const int at = next_ < 0 ? 0 : static_cast<int>(next_);
            onStep(at, step_);
            current_.store(step_);
            step_ = (step_ + 1) % kSteps;
            next_ += perStep;
        }
        next_ -= numFrames;
    }

private:
    std::array<std::atomic<uint32_t>, kRows> rows_{};
    std::atomic<float> bpm_{120.0f};
    std::atomic<bool> playing_{false};
    std::atomic<bool> restart_{false};
    std::atomic<int> current_{-1};
    double next_ = 0;  // frames until the next step (audio thread only)
    int step_ = 0;     // next step to play (audio thread only)
};
