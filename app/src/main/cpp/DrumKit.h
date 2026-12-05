#pragma once

#include <array>
#include <cstddef>
#include <functional>
#include <vector>

// Builds one clean one-shot sample for each drum in a drum track (best: a drums stem).
// 1. Every hit is cut out and given a fingerprint (its spectrum over the first 200 ms).
// 2. All hits are compared with each other and grouped: a hit joins the drum whose
//    typical hit it sounds most like. Hits that don't really match (other drums played at
//    the same time, fills, noise) are left out.
// 3. The purest, most typical hit of each drum is the reference; the hits that match it
//    are lined up with it and combined (waveform average for drums that repeat exactly,
//    like kicks and toms; median spectrum for noisy ones, like hats), so bleed cancels.
// 4. The result is cleaned up so it sounds right on its own.
enum class Drum : int { Kick = 0, Snare = 1, HiHat = 2, Crash = 3, Tom = 4 };
constexpr int kDrumCount = 5;

// One hit in the drum track, and which drum it was grouped with (-1 = none of them).
struct DrumHit {
    size_t start = 0;
    size_t end = 0;
    int drum = -1;
};

struct DrumKit {
    std::vector<DrumHit> allHits;                       // every hit, in time order
    std::array<std::vector<float>, kDrumCount> sounds;  // empty when that drum wasn't found
    std::array<int, kDrumCount> hits{};                 // how many hits were combined
    std::array<int, kDrumCount> found{};                // how many hits sounded like this drum
};

// progress (optional) gets 0..1 as the work advances.
// userHits (optional): the hits with the drum the user put each one in (-1 or >= kDrumCount =
// not in the kit). Then no hits are searched or grouped: each drum is built only from the
// hits the user gave it (steps 3 and 4 above).
DrumKit buildDrumKit(const float* samples, size_t numSamples, int sampleRate, float sensitivity,
                     const std::function<void(float)>& progress = nullptr,
                     const std::vector<DrumHit>* userHits = nullptr);

// Exposed for tests: cleanup applied to every rebuilt drum.
void cleanUpDrum(std::vector<float>& x, int sampleRate, Drum drum);
