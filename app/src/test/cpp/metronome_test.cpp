// Desktop test for Metronome. Build: g++ -std=c++17 -I app/src/main/cpp app/src/test/cpp/metronome_test.cpp
#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

#include "Metronome.h"

// Frames where a click starts (signal rises from silence).
static std::vector<int> onsets(const std::vector<float>& b, int ch) {
    std::vector<int> at;
    bool quiet = true;
    int silent = 0;
    for (size_t i = 0; i < b.size() / ch; ++i) {
        float v = std::fabs(b[i * ch]);
        if (v > 1e-4f && quiet) { at.push_back((int)i); quiet = false; }
        if (v <= 1e-4f) { if (++silent > 2000) quiet = true; } else silent = 0;
    }
    return at;
}

int main() {
    const int sr = 48000, ch = 2, frames = sr * 2;  // 2 s
    Metronome m;
    std::vector<float> buf(frames * ch, 0.0f);

    m.render(buf.data(), frames, ch, sr);  // off: untouched
    for (float s : buf) assert(s == 0.0f);

    m.set(true, 120.0f);  // 2 beats a second
    // Render in odd-sized blocks, like an audio callback.
    for (int done = 0; done < frames;) {
        int n = std::min(441, frames - done);
        m.render(buf.data() + done * ch, n, ch, sr);
        done += n;
    }
    auto at = onsets(buf, ch);
    assert(at.size() == 4);
    for (size_t i = 0; i < at.size(); ++i) assert(std::abs(at[i] - (int)i * sr / 2) <= 2);
    float accent = 0, normal = 0;
    for (int i = 0; i < 1200; ++i) {
        accent = std::fmax(accent, std::fabs(buf[i * ch]));
        normal = std::fmax(normal, std::fabs(buf[(sr / 2 + i) * ch]));
        assert(buf[i * ch] == buf[i * ch + 1]);
    }
    assert(accent > normal && accent <= 0.5f && normal <= 0.3f);
    std::puts("metronome_test passed");
}
