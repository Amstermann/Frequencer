#pragma once

#include <atomic>
#include <cstddef>
#include <functional>
#include <vector>

// Splits a mono sound into three stems with signal processing (no AI model):
//  - drums: percussive part (harmonic/percussive separation by median filtering),
//  - bass:  harmonic part below ~200 Hz,
//  - other: harmonic part above that (keys, pads, leads, most of the vocals).
// The three stems add back up to (almost exactly) the original.
struct Stems {
    std::vector<float> drums;
    std::vector<float> bass;
    std::vector<float> other;
};

// progress (optional) is called with 0..1 as the work advances.
// cancel (optional): when it becomes true the work stops and empty stems are returned.
Stems separateStems(const float* samples, size_t numSamples, int sampleRate,
                    const std::function<void(float)>& progress = nullptr,
                    const std::atomic<bool>* cancel = nullptr);
