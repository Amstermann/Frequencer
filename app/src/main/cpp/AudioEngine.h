#pragma once

#include <array>
#include <atomic>
#include <memory>
#include <mutex>
#include <vector>
#include <oboe/Oboe.h>

#include "MasterFx.h"
#include "Metronome.h"
#include "SamplePlayer.h"
#include "SineOscillator.h"
#include "StepSequencer.h"

// Owns the low-latency Oboe output stream. Plays a test tone, one loaded sample
// and a bank of one-shot pads.
class AudioEngine : public oboe::AudioStreamDataCallback,
                    public oboe::AudioStreamErrorCallback {
public:
    // Pad hits ring on, and a sample changed while one sounds waits for the next hit.
    AudioEngine() { for (auto& p : pads_) p.setPadMode(true); }

    bool start();
    void stop();
    void setToneOn(bool on) { osc_.setOn(on); }
    void setFrequency(float hz) { osc_.setFrequency(hz); }

    // Mono sample at its own rate; converted to the stream's rate here.
    void loadSample(const float* data, size_t numFrames, int sampleRate);
    // Stereo sample (two channels of the same length), e.g. the stem mix with its pans.
    void loadSampleStereo(const float* left, const float* right, size_t numFrames, int sampleRate);
    void playSample() { player_.play(); }
    void stopSample() { player_.stop(); }
    bool isSamplePlaying() const { return player_.isPlaying(); }
    void setSampleRange(float start, float end) { player_.setRange(start, end); }
    float samplePosition() const { return player_.position(); }
    void setSampleCue(float frac) { player_.setCue(frac); }
    void setSampleLoop(bool on) { player_.setLooping(on); }

    // Pads: one-shot sounds that play over everything else. 0..5 are the drum kit
    // (kick, snare, hi-hat, crash, tom, other; also played by the sequencer); 6 is for previews.
    static constexpr int kPadCount = 7;
    static constexpr int kPreviewPad = 6;
    void loadPad(int pad, const float* data, size_t numFrames, int sampleRate);
    void triggerPad(int pad) {
        if (pad >= 0 && pad < kPadCount) {
            padFromSeq_[pad].store(false);
            pads_[pad].setGain(1.0f);
            pads_[pad].setRate(1.0f);
            pads_[pad].setDecay(1.0f);
            pads_[pad].play();
        }
    }

    void setPadPan(int pad, float pan) {
        if (pad >= 0 && pad < kPadCount) pads_[pad].setPan(pan);
    }

    void setMetronome(bool on, float bpm) { metro_.set(on, bpm); }
    void setMetronomeVolume(float v) { metro_.setVolume(v); }

    // Drum machine: plays the kit pads from a 16-step pattern.
    StepSequencer& sequencer() { return seq_; }

    // Live effects on the sources switched on (never the metronome).
    fx::MasterFx& effects() { return fx_; }
    static constexpr int kSendDrums = 0, kSendPads = 1, kSendSound = 2, kSendPreview = 3, kSendCount = 4;
    void setFxSend(int source, bool on) {
        if (source >= 0 && source < kSendCount) fxSends_[source].store(on);
    }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream,
                                          void* audioData,
                                          int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override;

private:
    bool openStream();

    std::mutex lock_;
    std::shared_ptr<oboe::AudioStream> stream_;
    void reloadSampleForStream();

    SineOscillator osc_;
    Metronome metro_;
    fx::MasterFx fx_;
    std::vector<float> fxBus_;
    std::array<std::atomic<bool>, kSendCount> fxSends_{true, true, true, true};
    std::array<std::atomic<bool>, kPadCount> padFromSeq_{};
    SamplePlayer player_;
    StepSequencer seq_;
    // Original sample, kept so it can be converted again if the stream's rate changes.
    std::vector<float> sourceSample_;
    std::vector<float> sourceRight_;   // empty for a mono sample
    int sourceRate_ = 0;
    std::array<SamplePlayer, kPadCount> pads_;
    std::array<std::vector<float>, kPadCount> padSources_;
    std::array<int, kPadCount> padRates_{};
    int streamRate_ = 0;
};
