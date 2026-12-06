#include "AudioEngine.h"

#include <android/log.h>
#include <algorithm>

#include "Resampler.h"

#define LOG_TAG "FrequncerAudio"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

bool AudioEngine::openStream() {
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setDataCallback(this)
        ->setErrorCallback(this);

    oboe::Result result = builder.openStream(stream_);
    if (result != oboe::Result::OK) {
        LOGE("openStream failed: %s", oboe::convertToText(result));
        stream_.reset();
        return false;
    }
    osc_.setSampleRate(stream_->getSampleRate());
    fx_.setRate(stream_->getSampleRate());
    if (stream_->getSampleRate() != streamRate_) {
        streamRate_ = stream_->getSampleRate();
        reloadSampleForStream();
    }
    return true;
}

void AudioEngine::loadSample(const float* data, size_t numFrames, int sampleRate) {
    std::lock_guard<std::mutex> guard(lock_);
    sourceSample_.assign(data, data + numFrames);
    sourceRight_.clear();
    sourceRate_ = sampleRate;
    reloadSampleForStream();
}

void AudioEngine::loadSampleStereo(const float* left, const float* right, size_t numFrames, int sampleRate) {
    std::lock_guard<std::mutex> guard(lock_);
    sourceSample_.assign(left, left + numFrames);
    sourceRight_.assign(right, right + numFrames);
    sourceRate_ = sampleRate;
    reloadSampleForStream();
}

void AudioEngine::loadPad(int pad, const float* data, size_t numFrames, int sampleRate) {
    if (pad < 0 || pad >= kPadCount) return;
    std::lock_guard<std::mutex> guard(lock_);
    padSources_[pad].assign(data, data + numFrames);
    padRates_[pad] = sampleRate;
    if (streamRate_ > 0)
        pads_[pad].setSample(resampleLinear(data, numFrames, sampleRate, streamRate_));
}

void AudioEngine::reloadSampleForStream() {
    if (streamRate_ <= 0) return;
    for (int i = 0; i < kPadCount; ++i) {
        if (!padSources_[i].empty())
            pads_[i].setSample(resampleLinear(padSources_[i].data(), padSources_[i].size(),
                                              padRates_[i], streamRate_));
    }
    if (sourceSample_.empty()) return;
    auto left = resampleLinear(sourceSample_.data(), sourceSample_.size(), sourceRate_, streamRate_);
    std::vector<float> right;
    if (sourceRight_.size() == sourceSample_.size())
        right = resampleLinear(sourceRight_.data(), sourceRight_.size(), sourceRate_, streamRate_);
    player_.setSample(std::move(left), std::move(right));
}

bool AudioEngine::start() {
    std::lock_guard<std::mutex> guard(lock_);
    if (stream_) return true;
    if (!openStream()) return false;
    oboe::Result result = stream_->requestStart();
    if (result != oboe::Result::OK) {
        LOGE("requestStart failed: %s", oboe::convertToText(result));
        stream_->close();
        stream_.reset();
        return false;
    }
    return true;
}

void AudioEngine::stop() {
    std::lock_guard<std::mutex> guard(lock_);
    if (!stream_) return;
    stream_->stop();
    stream_->close();
    stream_.reset();
}

oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream* stream,
                                                   void* audioData,
                                                   int32_t numFrames) {
    auto* out = static_cast<float*>(audioData);
    const int channels = stream->getChannelCount();
    osc_.render(out, numFrames, channels);  // writes the buffer
    player_.render(out, numFrames, channels);  // adds to it
    // Pads, split at every step the sequencer starts in this buffer so each hit is
    // sample-accurate: render up to the step, trigger its pads, carry on.
    int done = 0;
    auto renderPads = [&](int upTo) {
        if (upTo <= done) return;
        for (auto& pad : pads_) pad.render(out + done * channels, upTo - done, channels);
        done = upTo;
    };
    seq_.process(numFrames, stream->getSampleRate(), [&](int at, int step) {
        renderPads(at);
        for (int row = 0; row < StepSequencer::kRows; ++row)
            if (seq_.step(row, step)) {
                pads_[row].setGain(seq_.velocity(row, step));
                pads_[row].play();
            }
    });
    renderPads(numFrames);
    fx_.process(out, numFrames, channels);  // effects on everything above
    metro_.render(out, numFrames, channels, stream->getSampleRate());  // the click stays dry
    for (int i = 0; i < numFrames * channels; ++i) out[i] = std::clamp(out[i], -1.0f, 1.0f);
    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::onErrorAfterClose(oboe::AudioStream*, oboe::Result error) {
    // Typically the output device changed (headphones plugged in or out). Reopen.
    LOGE("stream closed: %s, restarting", oboe::convertToText(error));
    {
        std::lock_guard<std::mutex> guard(lock_);
        stream_.reset();
    }
    start();
}
