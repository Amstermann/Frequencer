#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <vector>

// Musical facts about a whole sound: tempo and beat grid, key, the drum groove, and the
// song's parts (intro, verse, chorus...). Pure C++ (no Android), unit tested on a desktop.

struct TempoInfo {
    float bpm = 0;          // 0 = no steady beat found
    float confidence = 0;   // 0..1
    std::vector<double> beats;  // beat times in seconds
    int firstDownbeat = 0;  // index in beats of the first "1" of a bar (4/4 assumed)
    std::vector<double> downbeats;  // bar starts, when known from elsewhere (AI beat finder)
};

// Finds the tempo (70..180 BPM) and every beat, following small tempo drift.
TempoInfo detectTempo(const float* samples, size_t numSamples, int sampleRate);

struct KeyInfo {
    int tonic = -1;  // 0 = C .. 11 = B; -1 = no key found
    bool minor = false;
    float confidence = 0;  // 0..1
};

// Finds the key from the average pitch-class content (Krumhansl key profiles).
KeyInfo detectKey(const float* samples, size_t numSamples, int sampleRate);

// One drum hit of a groove.
struct GrooveHit {
    double seconds = 0;
    int drum = 5;          // 0 kick, 1 snare, 2 hi-hat, 3 crash, 4 tom, 5 other
    float velocity = 0.8f;  // 0..1
};

// Every drum hit of a drum track (best: the drums stem), sorted into the 6 drum rows,
// with its loudness. progress gets 0..1.
std::vector<GrooveHit> detectGrooveHits(const float* samples, size_t numSamples, int sampleRate,
                                        float sensitivity, const std::function<void(float)>& progress = nullptr);

// MIDI file of the hits on the tempo grid: bar 1 starts at the first downbeat. quantize =
// notes moved onto 16ths; else the real timing (the groove) is kept. Velocities are kept.
std::vector<uint8_t> grooveMidi(const std::vector<GrooveHit>& hits, const TempoInfo& tempo, bool quantize);

// The groove as a template: for each of the 16 sixteenths of a bar, the average timing
// offset in ms (late > 0), the average velocity (0..1) and how many hits were there.
// Returned as 48 floats: [offset, velocity, count] x 16.
std::vector<float> grooveTemplate(const std::vector<GrooveHit>& hits, const TempoInfo& tempo);

// The first 16 steps the hits fill most often, as one bit mask per drum row (6 rows), so the
// groove can be played in the drum machine.
std::vector<uint32_t> groovePattern(const std::vector<GrooveHit>& hits, const TempoInfo& tempo);

// Average loudness (0..1) of each drum row on each of the 16 steps: 6 x 16 floats, row by
// row (0 where the row never plays that step).
std::vector<float> grooveVelocities(const std::vector<GrooveHit>& hits, const TempoInfo& tempo);

enum class PartLabel : int { Intro = 0, Verse = 1, Chorus = 2, Bridge = 3, Outro = 4, Part = 5 };

struct SongPart {
    double start = 0;  // seconds
    double end = 0;
    PartLabel label = PartLabel::Part;
    int group = 0;  // parts with the same group sound alike (e.g. every chorus)
};

// Splits a song into parts where the music changes (on bar lines when the tempo is known)
// and names them from repetition and loudness: a rough guess the user can correct.
std::vector<SongPart> detectSongParts(const float* samples, size_t numSamples, int sampleRate,
                                      const TempoInfo& tempo);

// The onset nearest to `pos` (sample index) within maxDistance samples where a sound starts
// (start of its attack), or pos itself if there is none.
size_t nearestAttack(const float* samples, size_t numSamples, int sampleRate, size_t pos, size_t maxDistance);
