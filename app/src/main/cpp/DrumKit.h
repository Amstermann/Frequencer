#pragma once

#include <array>
#include <cstddef>
#include <vector>

// Builds a clean one-shot sample for each drum in a drum track (best: a drums stem).
// Every hit of a drum is found, the hits are lined up sample-accurately and averaged:
// the drum itself adds up while bleed from other instruments (different in every hit)
// averages away. The result is then cleaned up so it sounds right on its own.
enum class Drum : int { Kick = 0, Snare = 1, HiHat = 2, Crash = 3, Tom = 4 };
constexpr int kDrumCount = 5;

struct DrumKit {
    std::array<std::vector<float>, kDrumCount> sounds;  // empty when that drum wasn't found
    std::array<int, kDrumCount> hits{};                 // how many hits were combined
};

DrumKit buildDrumKit(const float* samples, size_t numSamples, int sampleRate, float sensitivity);

// Exposed for tests: cleanup applied to every rebuilt drum.
void cleanUpDrum(std::vector<float>& x, int sampleRate, Drum drum);
