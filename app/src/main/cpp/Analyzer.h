#pragma once

#include <cstddef>
#include <functional>
#include <vector>

// Finds the hits/notes in a mono sound, measures each one, and sorts it into a sound type.
// Pure C++ (no Android), so it is unit tested on a desktop machine.

enum class SoundType : int {
    Kick = 0,
    Snare = 1,
    HiHat = 2,
    SubBass = 3,
    Bass = 4,
    Keys = 5,
    Pad = 6,
    Drone = 7,
    Perc = 8,  // short noisy hit that is none of the drums above
    Crash = 9,
    Tom = 10,
};

struct Chop {
    size_t start = 0;  // sample index
    size_t end = 0;    // sample index (exclusive)
    SoundType type = SoundType::Perc;
    float pitchHz = 0;  // 0 when unpitched
    // Measurements, kept so the rules can be tuned and shown in the app later.
    float seconds = 0;
    float attackSeconds = 0;
    float centroidHz = 0;   // brightness
    float flatness = 0;     // 0 = tonal, 1 = noise
    float lowRatio = 0;     // share of energy below 150 Hz
    float clarity = 0;      // 0..1, how clearly pitched
};

// sensitivity 0..1: how many chops to make (the "chop amount").
// Only the range [from, to) of the sound is analysed.
// drumsOnly: the sound is a drum track (e.g. a drums stem), so every hit is sorted into
// kick, snare, hi-hat, crash or tom.
std::vector<Chop> analyzeSound(const float* samples, size_t numSamples, int sampleRate,
                               float sensitivity, size_t from, size_t to, bool drumsOnly = false,
                               const std::function<void(float)>& progress = nullptr);

// Exposed for tests.
std::vector<size_t> detectOnsets(const float* samples, size_t numSamples, int sampleRate,
                                 float sensitivity);
float detectPitchYin(const float* samples, size_t numSamples, int sampleRate, float* clarity);
