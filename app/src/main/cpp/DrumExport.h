#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <vector>

// Turning a drum machine pattern into files: a MIDI file of the notes, a seamless audio
// loop, and mono 16-bit WAV encoding (also used to save sounds).

constexpr int kExportRows = 6;  // kick, snare, hi-hat, crash, tom, other (same order as the pads)

// General MIDI drum notes for the rows: kick 36, snare 38, closed hi-hat 42, crash 49, tom 45,
// other 39 (hand clap).
extern const std::array<int, kExportRows> kGmDrumNotes;

// Mono 16-bit PCM WAV file bytes.
std::vector<uint8_t> encodeWav16(const float* samples, size_t numSamples, int sampleRate);

// One drum note for writeDrumMidi.
struct MidiNote {
    uint32_t tick = 0;
    int note = 36;
    int velocity = 100;
    uint32_t length = 24;
};

// Standard MIDI file (type 0, `ppq` ticks per quarter, 4/4, tempo `bpm`) with these notes on
// the drum channel (10). The track ends at endTick.
std::vector<uint8_t> writeDrumMidi(std::vector<MidiNote> notes, int ppq, float bpm, uint32_t endTick);

// Standard MIDI file (type 0, 96 ticks per quarter) on the drum channel (10): the pattern
// (bit s of rows[r] = row r plays on 16th step s, `steps` steps per bar) repeated `bars` times.
std::vector<uint8_t> makeDrumMidi(const std::array<uint32_t, kExportRows>& rows, int steps, int bars, float bpm);

// The pattern played with these sounds (each mono, at `sampleRate`), `bars` bars long.
// Ringing that runs past the end is wrapped round to the start, so the loop repeats
// seamlessly. Turned down if it would clip. [velocities], when it holds kExportRows x steps
// values (row by row), sets each hit's loudness (0..1), e.g. the hi-hat velocity lane.
std::vector<float> renderDrumLoop(const std::array<std::vector<float>, kExportRows>& sounds,
                                  const std::array<uint32_t, kExportRows>& rows, int steps, int bars, float bpm,
                                  int sampleRate, const std::vector<float>& velocities = {});
