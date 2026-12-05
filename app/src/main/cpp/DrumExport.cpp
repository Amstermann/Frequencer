#include "DrumExport.h"

#include <algorithm>
#include <cmath>

const std::array<int, kExportRows> kGmDrumNotes = {36, 38, 42, 49, 45, 39};

namespace {

void put16(std::vector<uint8_t>& b, uint32_t v) {  // little endian
    b.push_back(static_cast<uint8_t>(v));
    b.push_back(static_cast<uint8_t>(v >> 8));
}
void put32(std::vector<uint8_t>& b, uint32_t v) {
    put16(b, v & 0xFFFF);
    put16(b, v >> 16);
}
void putText(std::vector<uint8_t>& b, const char* s) {
    for (; *s; ++s) b.push_back(static_cast<uint8_t>(*s));
}
void putBE(std::vector<uint8_t>& b, uint32_t v, int bytes) {
    for (int i = bytes - 1; i >= 0; --i) b.push_back(static_cast<uint8_t>(v >> (8 * i)));
}
void putVarLen(std::vector<uint8_t>& b, uint32_t v) {
    uint8_t tmp[5];
    int n = 0;
    tmp[n++] = v & 0x7F;
    while (v >>= 7) tmp[n++] = static_cast<uint8_t>((v & 0x7F) | 0x80);
    while (n) b.push_back(tmp[--n]);
}

}  // namespace

std::vector<uint8_t> encodeWav16(const float* samples, size_t numSamples, int sampleRate) {
    std::vector<uint8_t> b;
    const uint32_t dataBytes = static_cast<uint32_t>(numSamples * 2);
    b.reserve(44 + dataBytes);
    putText(b, "RIFF");
    put32(b, 36 + dataBytes);
    putText(b, "WAVE");
    putText(b, "fmt ");
    put32(b, 16);
    put16(b, 1);  // PCM
    put16(b, 1);  // mono
    put32(b, static_cast<uint32_t>(sampleRate));
    put32(b, static_cast<uint32_t>(sampleRate) * 2);
    put16(b, 2);   // block align
    put16(b, 16);  // bits
    putText(b, "data");
    put32(b, dataBytes);
    for (size_t i = 0; i < numSamples; ++i) {
        const float s = std::clamp(samples[i], -1.0f, 1.0f);
        const int v = static_cast<int>(std::lround(s * 32767.0f));
        put16(b, static_cast<uint16_t>(static_cast<int16_t>(v)));
    }
    return b;
}

std::vector<uint8_t> makeDrumMidi(const std::array<uint32_t, kExportRows>& rows, int steps, int bars, float bpm) {
    constexpr int kPpq = 96;
    const int ticksPerStep = kPpq / 4;  // 16th notes
    const int noteLen = ticksPerStep / 2;
    struct Ev { uint32_t tick; bool on; int note; };
    std::vector<Ev> evs;
    for (int bar = 0; bar < bars; ++bar)
        for (int s = 0; s < steps; ++s)
            for (int r = 0; r < kExportRows; ++r) {
                if (!((rows[r] >> s) & 1u)) continue;
                const uint32_t t = static_cast<uint32_t>((bar * steps + s) * ticksPerStep);
                evs.push_back({t, true, kGmDrumNotes[r]});
                evs.push_back({t + noteLen, false, kGmDrumNotes[r]});
            }
    // By time; at the same tick, note-offs first.
    std::stable_sort(evs.begin(), evs.end(), [](const Ev& a, const Ev& b) {
        return a.tick != b.tick ? a.tick < b.tick : (!a.on && b.on);
    });

    std::vector<uint8_t> track;
    const uint32_t usPerQuarter = static_cast<uint32_t>(std::lround(60000000.0 / std::max(20.0f, bpm)));
    putVarLen(track, 0);  // tempo
    track.insert(track.end(), {0xFF, 0x51, 0x03});
    putBE(track, usPerQuarter, 3);
    putVarLen(track, 0);  // 4/4
    track.insert(track.end(), {0xFF, 0x58, 0x04, 0x04, 0x02, 0x18, 0x08});
    uint32_t last = 0;
    for (const Ev& e : evs) {
        putVarLen(track, e.tick - last);
        last = e.tick;
        track.push_back(e.on ? 0x99 : 0x89);  // channel 10
        track.push_back(static_cast<uint8_t>(e.note));
        track.push_back(e.on ? 100 : 0);
    }
    // End of track exactly at the end of the loop, so it repeats in time.
    const uint32_t end = static_cast<uint32_t>(bars * steps * ticksPerStep);
    putVarLen(track, end > last ? end - last : 0);
    track.insert(track.end(), {0xFF, 0x2F, 0x00});

    std::vector<uint8_t> b;
    putText(b, "MThd");
    putBE(b, 6, 4);
    putBE(b, 0, 2);  // type 0
    putBE(b, 1, 2);  // one track
    putBE(b, kPpq, 2);
    putText(b, "MTrk");
    putBE(b, static_cast<uint32_t>(track.size()), 4);
    b.insert(b.end(), track.begin(), track.end());
    return b;
}

std::vector<float> renderDrumLoop(const std::array<std::vector<float>, kExportRows>& sounds,
                                  const std::array<uint32_t, kExportRows>& rows, int steps, int bars, float bpm,
                                  int sampleRate) {
    if (steps <= 0 || bars <= 0 || sampleRate <= 0) return {};
    const double perStep = sampleRate * 60.0 / std::max(20.0f, bpm) / 4.0;
    const size_t len = static_cast<size_t>(std::llround(perStep * steps * bars));
    std::vector<float> out(len, 0.0f);
    if (len == 0) return out;
    for (int bar = 0; bar < bars; ++bar)
        for (int s = 0; s < steps; ++s)
            for (int r = 0; r < kExportRows; ++r) {
                if (!((rows[r] >> s) & 1u) || sounds[r].empty()) continue;
                const size_t at = static_cast<size_t>(std::llround(perStep * (bar * steps + s)));
                for (size_t i = 0; i < sounds[r].size(); ++i) out[(at + i) % len] += sounds[r][i];
            }
    float peak = 0;
    for (float v : out) peak = std::max(peak, std::fabs(v));
    if (peak > 0.98f) {
        const float g = 0.98f / peak;
        for (float& v : out) v *= g;
    }
    return out;
}
