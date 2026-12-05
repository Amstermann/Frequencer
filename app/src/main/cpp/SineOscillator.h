#pragma once

#include <atomic>
#include <cmath>

// Plain sine generator with a short gain ramp so start/stop doesn't click.
// No Oboe dependency, so it can be unit tested on a desktop machine.
class SineOscillator {
public:
    void setSampleRate(int sampleRate) {
        sampleRate_ = sampleRate > 0 ? sampleRate : 48000;
        // ~5 ms ramp
        rampStep_ = 1.0f / (0.005f * static_cast<float>(sampleRate_));
    }

    void setFrequency(float hz) { frequency_.store(hz); }
    void setOn(bool on) { on_.store(on); }
    bool isOn() const { return on_.load(); }

    // Fills a mono or interleaved multi-channel float buffer.
    void render(float* out, int numFrames, int channels) {
        const float target = on_.load() ? kAmplitude : 0.0f;
        const double phaseInc = kTwoPi * frequency_.load() / sampleRate_;
        for (int i = 0; i < numFrames; ++i) {
            if (gain_ < target) gain_ = std::fmin(target, gain_ + rampStep_ * kAmplitude);
            else if (gain_ > target) gain_ = std::fmax(target, gain_ - rampStep_ * kAmplitude);

            const float s = gain_ * static_cast<float>(std::sin(phase_));
            phase_ += phaseInc;
            if (phase_ >= kTwoPi) phase_ -= kTwoPi;
            for (int c = 0; c < channels; ++c) out[i * channels + c] = s;
        }
    }

private:
    static constexpr double kTwoPi = 6.283185307179586;
    static constexpr float kAmplitude = 0.3f;

    std::atomic<float> frequency_{440.0f};
    std::atomic<bool> on_{false};
    int sampleRate_ = 48000;
    float rampStep_ = 1.0f / 240.0f;
    float gain_ = 0.0f;
    double phase_ = 0.0;
};
