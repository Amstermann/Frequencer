#pragma once

#include <memory>
#include <mutex>
#include <oboe/Oboe.h>

#include "SineOscillator.h"

// Owns the low-latency Oboe output stream. Step 1: plays a test tone.
class AudioEngine : public oboe::AudioStreamDataCallback,
                    public oboe::AudioStreamErrorCallback {
public:
    bool start();
    void stop();
    void setToneOn(bool on) { osc_.setOn(on); }
    void setFrequency(float hz) { osc_.setFrequency(hz); }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream,
                                          void* audioData,
                                          int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override;

private:
    bool openStream();

    std::mutex lock_;
    std::shared_ptr<oboe::AudioStream> stream_;
    SineOscillator osc_;
};
