#pragma once

#include <atomic>
#include <cmath>

// Click track: a short sine blip on every beat, higher and louder on the first beat of
// each 4-beat bar. Adds to the buffer. No Oboe dependency.
class Metronome {
public:
    // Turning it on (or calling again while on) starts a new bar right away.
    void set(bool on, float bpm) {
        bpm_.store(bpm > 20.0f ? bpm : 120.0f);
        if (on) restart_.store(true);
        on_.store(on);
    }
    bool isOn() const { return on_.load(); }
    // Loudness of the clicks, 0 (silent) .. 2 (twice the normal level).
    void setVolume(float v) { volume_.store(v < 0 ? 0 : (v > 2 ? 2 : v)); }

    void render(float* out, int numFrames, int channels, int sampleRate) {
        if (!on_.load()) {
            clickLeft_ = 0;
            return;
        }
        if (restart_.exchange(false)) {
            untilBeat_ = 0.0;
            beat_ = 0;
        }
        const double beatFrames = 60.0 / bpm_.load() * sampleRate;
        const int clickFrames = sampleRate / 40;  // 25 ms
        const float volume = volume_.load();
        for (int i = 0; i < numFrames; ++i) {
            if (untilBeat_ <= 0.0) {
                accent_ = beat_ % 4 == 0;
                beat_ = (beat_ + 1) % 4;
                clickLeft_ = clickFrames;
                phase_ = 0.0;
                untilBeat_ += beatFrames;
            }
            untilBeat_ -= 1.0;
            if (clickLeft_ > 0) {
                const float env = static_cast<float>(clickLeft_) / clickFrames;
                const float s = volume * (accent_ ? 0.5f : 0.3f) * env * env * static_cast<float>(std::sin(phase_));
                phase_ += kTwoPi * (accent_ ? 1600.0 : 1000.0) / sampleRate;
                --clickLeft_;
                for (int c = 0; c < channels; ++c) out[i * channels + c] += s;
            }
        }
    }

private:
    static constexpr double kTwoPi = 6.283185307179586;
    std::atomic<bool> on_{false};
    std::atomic<bool> restart_{false};
    std::atomic<float> bpm_{120.0f};
    std::atomic<float> volume_{1.0f};
    double untilBeat_ = 0.0;
    double phase_ = 0.0;
    int beat_ = 0;
    int clickLeft_ = 0;
    bool accent_ = false;
};
