#include "AudioEngine.h"

#include <cmath>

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
    // The effects bus, made here (the stream is not running yet), never on the audio thread.
    fxBus_.assign(static_cast<size_t>(std::max(stream_->getBufferCapacityInFrames(), 8192)) *
                      static_cast<size_t>(stream_->getChannelCount()), 0.0f);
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
    const size_t total = static_cast<size_t>(numFrames) * static_cast<size_t>(channels);
    // Each source goes to the effects bus or straight out, as its FX switch says.
    float* bus = total <= fxBus_.size() ? fxBus_.data() : nullptr;
    std::fill(out, out + total, 0.0f);
    if (bus) std::fill(bus, bus + total, 0.0f);
    auto to = [&](int source) { return bus && fxSends_[source].load() ? bus : out; };
    float* soundOut = to(kSendSound);
    osc_.render(soundOut, numFrames, channels);  // writes (the buffer is silent before it)
    player_.render(soundOut, numFrames, channels);  // adds
    // Pads, split at every step the sequencer starts in this buffer so each hit is
    // sample-accurate: render up to the step, trigger its pads, carry on. A kit pad played by
    // the drum machine counts as Drums, tapped as Pads; the preview pad as Previews.
    int done = 0;
    auto renderPads = [&](int upTo) {
        if (upTo <= done) return;
        for (int i = 0; i < kPadCount; ++i) {
            const int source = i == kPreviewPad ? kSendPreview : (padFromSeq_[i].load() ? kSendDrums : kSendPads);
            pads_[i].render(to(source) + done * channels, upTo - done, channels);
        }
        done = upTo;
    };
    seq_.process(numFrames, stream->getSampleRate(), [&](int at, const StepSequencer::Hit& h) {
        renderPads(at);
        SamplePlayer& pad = pads_[h.row];
        pad.setGain(h.gain);
        pad.setRate(h.semitones == 0.0f ? 1.0f : std::pow(2.0f, h.semitones / 12.0f));
        pad.setDecay(h.decay);
        padFromSeq_[h.row].store(true);
        pad.play();
    });
    renderPads(numFrames);
    if (bus) {
        fx_.process(bus, numFrames, channels);  // effects on the sources sent to them
        for (size_t i = 0; i < total; ++i) out[i] += bus[i];
    }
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
