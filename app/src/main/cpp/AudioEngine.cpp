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
    if (stream_->getSampleRate() != streamRate_) {
        streamRate_ = stream_->getSampleRate();
        reloadSampleForStream();
    }
    return true;
}

void AudioEngine::loadSample(const float* data, size_t numFrames, int sampleRate) {
    std::lock_guard<std::mutex> guard(lock_);
    sourceSample_.assign(data, data + numFrames);
    sourceRate_ = sampleRate;
    reloadSampleForStream();
}

void AudioEngine::reloadSampleForStream() {
    if (sourceSample_.empty() || streamRate_ <= 0) return;
    player_.setSample(resampleLinear(sourceSample_.data(), sourceSample_.size(),
                                     sourceRate_, streamRate_));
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
