#pragma once

#include <atomic>
#include <mutex>
#include <utility>
#include <vector>

// Plays one mono sample, mixed into the output buffer.
// setSample() runs on the UI thread; render() runs on the audio thread and never
// blocks or frees memory: if the UI thread holds the lock, that block is skipped.
class SamplePlayer {
public:
    void setSample(std::vector<float> data) {
        std::vector<float> old;
        {
            std::lock_guard<std::mutex> guard(lock_);
            playing_.store(false);
            position_ = 0;
            old.swap(data_);
            data_ = std::move(data);
        }
        // `old` is freed here, outside the lock, on the calling (UI) thread.
    }

    void play() {
        restart_.store(true);
        playing_.store(true);
    }
    void stop() { playing_.store(false); }
    bool isPlaying() const { return playing_.load(); }

    // Adds the sample to an interleaved buffer.
    void render(float* out, int numFrames, int channels) {
        if (!playing_.load()) return;
        std::unique_lock<std::mutex> guard(lock_, std::try_to_lock);
        if (!guard.owns_lock()) return;
        if (restart_.exchange(false)) position_ = 0;

        const size_t size = data_.size();
        for (int i = 0; i < numFrames && position_ < size; ++i, ++position_) {
            const float s = data_[position_];
            for (int c = 0; c < channels; ++c) out[i * channels + c] += s;
        }
        if (position_ >= size) playing_.store(false);
    }

private:
    std::mutex lock_;
    std::vector<float> data_;
    size_t position_ = 0;
    std::atomic<bool> playing_{false};
    std::atomic<bool> restart_{false};
};
