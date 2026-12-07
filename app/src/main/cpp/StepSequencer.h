#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>

// Drum machine clock: a pattern of kRows rows (one per drum) by kSteps 16th-note steps.
// The UI thread edits the pattern and tempo; the audio thread calls process() once per
// buffer and gets told, sample-accurately, which steps start inside that buffer.
// Groove feel (optional): each step can be played early or late by up to kMaxShiftMs, and
// each row/step has its own loudness, e.g. taken from a drum groove found in a song.
// Each row (lane) runs on its own clock: its own rate (steps per quarter note), length
// (it loops after that many steps, so lanes of different lengths make polymeters),
// direction (forward, backward, pendulum, random) and swing. Each step has its own chance,
// roll (1..4 hits inside the step), nudge (ms early or late), pitch (semitones) and decay.
// Global swing and humanize (random timing and loudness) apply to every lane.
class StepSequencer {
public:
    enum Direction { kForward = 0, kBackward = 1, kPendulum = 2, kRandom = 3 };
    static constexpr float kMaxNudgeMs = 60.0f;
    static constexpr float kHumanizeMs = 20.0f;   // timing spread at humanize 1
    // One hit to play: which pad, how loud, pitched how far and how long it rings (1 = whole sound).
    struct Hit {
        int row = 0;
        int step = 0;
        float gain = 1.0f;
        float semitones = 0.0f;
        float decay = 1.0f;
    };
    static constexpr int kRows = 6;  // kick, snare, hi-hat, crash, tom, other
    static constexpr int kSteps = 16;
    static constexpr float kMaxShiftMs = 60.0f;

    StepSequencer() {
        for (auto& row : velocity_)
            for (auto& v : row) v.store(1.0f);
        for (auto& row : userVelocity_)
            for (auto& v : row) v.store(1.0f);
        for (auto& o : offsetMs_) o.store(0.0f);
        for (int r = 0; r < kRows; ++r) {
            perQuarter_[r].store(4);
            length_[r].store(kSteps);
            direction_[r].store(kForward);
            swing_[r].store(0.0f);
            laneCurrent_[r].store(-1);
        }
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

    // Lane settings. [stepsPerQuarter]: 1 = quarter notes, 2 = 8ths, 3 = 8th triplets, 4 = 16ths,
    // 6 = 16th triplets, 8 = 32nds. [length] 1..kSteps. [swing] 0..1 delays every second step of
    // the lane by up to half a step.
    void setLane(int row, int stepsPerQuarter, int length, int direction, float swing) {
        if (row < 0 || row >= kRows) return;
        perQuarter_[row].store(std::clamp(stepsPerQuarter, 1, 16));
        length_[row].store(std::clamp(length, 1, kSteps));
        direction_[row].store(std::clamp(direction, 0, 3));
        swing_[row].store(std::clamp(swing, 0.0f, 1.0f));
    }
    int laneLength(int row) const { return row >= 0 && row < kRows ? length_[row].load() : kSteps; }
    // Swing (0..1) added to every lane's, and humanize (0..1): random timing and loudness.
    void setGlobal(float swing, float humanize) {
        globalSwing_.store(std::clamp(swing, 0.0f, 1.0f));
        humanize_.store(std::clamp(humanize, 0.0f, 1.0f));
    }
    // Per step: [chance] 0..1 that it plays, [roll] 1..4 hits, [nudgeMs] late (>0) or early,
    // [semitones] -24..24, [decay] 0..1 of the sound's length (1 = rings fully).
    void setStepParams(int row, int step, float chance, int roll, float nudgeMs, float semitones, float decay) {
        if (row < 0 || row >= kRows || step < 0 || step >= kSteps) return;
        StepParams& p = params_[row][step];
        p.chance.store(std::clamp(chance, 0.0f, 1.0f));
        p.roll.store(std::clamp(roll, 1, 4));
        p.nudgeMs.store(std::clamp(nudgeMs, -kMaxNudgeMs, kMaxNudgeMs));
        p.semitones.store(std::clamp(semitones, -24.0f, 24.0f));
        p.decay.store(std::clamp(decay, 0.02f, 1.0f));
    }
    // Step of this lane being heard now (for the UI), or -1 when stopped.
    int laneStep(int row) const { return row >= 0 && row < kRows ? laneCurrent_[row].load() : -1; }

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
        for (auto& c : laneCurrent_) c.store(-1);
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

    // Audio thread. Calls onHit(frameOffset, hit) for every hit that starts within the next
    // numFrames frames, in time order. Each lane steps at its own rate from the start of play.
    // With groove feel on, every hit is played kMaxShiftMs later plus its step's offset (for
    // lanes in 16ths). Early hits (nudge, humanize) are worked out a little ahead of time.
    template <typename OnHit>
    void process(int numFrames, int sampleRate, OnHit onHit) {
        if (!playing_.load() || sampleRate <= 0) {
            pendingCount_ = 0;
            return;
        }
        const double quarter = sampleRate * 60.0 / (bpm_.load() * bend_.load());
        if (restart_.exchange(false)) {
            for (int r = 0; r < kRows; ++r) {
                next_[r] = 0;  // first step right at the start of this buffer
                count_[r] = 0;
            }
            pendingCount_ = 0;
        }
        const bool feel = feelOn_.load();
        const double ms = sampleRate / 1000.0;
        const double shift = nudgeMs_.exchange(0.0f) * ms;
        const double lead = feel ? kMaxShiftMs * ms : 0.0;
        // Pending hits move with a nudge of the whole beat too.
        if (shift != 0)
            for (int i = 0; i < pendingCount_; ++i) pending_[i].at += shift;
        const float gSwing = globalSwing_.load();
        const float human = humanize_.load();
        for (int r = 0; r < kRows; ++r) {
            next_[r] += shift;
            const int div = perQuarter_[r].load();
            const double per = quarter / div;
            const int len = length_[r].load();
            const int dir = direction_[r].load();
            const float sw = std::min(1.0f, swing_[r].load() + gSwing);
            const uint32_t mask = rows_[r].load();
            // Work steps out early enough for the earliest hit this lane can have.
            float earlyMs = human > 0 ? human * kHumanizeMs : 0.0f;
            float nudgeEarly = 0;
            for (int s = 0; s < len; ++s) nudgeEarly = std::max(nudgeEarly, -params_[r][s].nudgeMs.load());
            const double ahead = (earlyMs + nudgeEarly) * ms;
            while (next_[r] - ahead < numFrames) {
                const long n = count_[r];
                const int s = stepAt(n, len, dir);
                double at = next_[r] + lead;
                if (n % 2 == 1) at += sw * 0.5 * per;
                if (feel && div == 4) at += offsetMs_[s].load() * ms;
                add({at, r, s, false, {}});  // the playhead passes this step
                if ((mask >> s) & 1u) {
                    const StepParams& p = params_[r][s];
                    if (p.chance.load() >= 1.0f || random01() < p.chance.load()) {
                        double t = at + p.nudgeMs.load() * ms;
                        float g = velocity(r, s);
                        if (human > 0) {
                            t += (random01() * 2.0f - 1.0f) * human * kHumanizeMs * ms;
                            g *= 1.0f - human * 0.3f * random01();
                        }
                        const int roll = p.roll.load();
                        for (int k = 0; k < roll; ++k)
                            add({t + k * per / roll, r, s, true,
                                 {r, s, k == 0 ? g : g * 0.8f, p.semitones.load(), p.decay.load()}});
                    }
                }
                ++count_[r];
                next_[r] += per;
            }
            next_[r] -= numFrames;
        }
        // Play what is due in this buffer, in time order; the rest waits.
        std::sort(pending_.begin(), pending_.begin() + pendingCount_,
                  [](const Pending& a, const Pending& b) { return a.at < b.at; });
        int kept = 0;
        for (int i = 0; i < pendingCount_; ++i) {
            Pending p = pending_[i];
            if (p.at < numFrames) {
                if (p.sound) onHit(p.at < 0 ? 0 : static_cast<int>(p.at), p.hit);
                else {
                    laneCurrent_[p.row].store(p.step);
                    if (p.row == 0) current_.store(p.step);
                }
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
    // Audio thread only: frames until each lane's next step, and steps it has played.
    std::array<double, kRows> next_{};
    std::array<long, kRows> count_{};
    std::array<std::atomic<int>, kRows> laneCurrent_{};
    std::array<std::atomic<int>, kRows> perQuarter_{};
    std::array<std::atomic<int>, kRows> length_{};
    std::array<std::atomic<int>, kRows> direction_{};
    std::array<std::atomic<float>, kRows> swing_{};
    std::atomic<float> globalSwing_{0.0f};
    std::atomic<float> humanize_{0.0f};
    struct StepParams {
        std::atomic<float> chance{1.0f};
        std::atomic<int> roll{1};
        std::atomic<float> nudgeMs{0.0f};
        std::atomic<float> semitones{0.0f};
        std::atomic<float> decay{1.0f};
    };
    std::array<std::array<StepParams, kSteps>, kRows> params_{};
    uint32_t seed_ = 0x9E3779B9u;
    float random01() {  // audio thread
        seed_ ^= seed_ << 13;
        seed_ ^= seed_ >> 17;
        seed_ ^= seed_ << 5;
        return (seed_ >> 8) * (1.0f / 16777216.0f);
    }
    // Step [n] of a lane (counting from play) for its length and direction.
    int stepAt(long n, int len, int dir) {
        switch (dir) {
            case kBackward: return len - 1 - static_cast<int>(n % len);
            case kPendulum: {
                if (len < 2) return 0;
                const int period = 2 * len - 2;
                const int p = static_cast<int>(n % period);
                return p < len ? p : period - p;
            }
            case kRandom: return static_cast<int>(random01() * len) % len;
            default: return static_cast<int>(n % len);
        }
    }

    std::array<std::array<std::atomic<float>, kSteps>, kRows> velocity_;
    std::array<std::array<std::atomic<float>, kSteps>, kRows> userVelocity_;
    std::array<std::atomic<float>, kSteps> offsetMs_;
    std::atomic<bool> feelOn_{false};
    std::atomic<float> nudgeMs_{0.0f};
    std::atomic<float> bend_{1.0f};
    // Steps whose time has been worked out but not reached yet (audio thread only).
    struct Pending {
        double at;
        int row;
        int step;
        bool sound;  // false: only moves the lane's playhead
        Hit hit;
    };
    void add(const Pending& p) {
        if (pendingCount_ < kMaxPending) pending_[pendingCount_++] = p;
    }
    static constexpr int kMaxPending = 512;
    std::array<Pending, kMaxPending> pending_{};
    int pendingCount_ = 0;
};
