// Desktop test for SineOscillator. Build: g++ -std=c++17 -I app/src/main/cpp app/src/test/cpp/sine_oscillator_test.cpp
#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

#include "SineOscillator.h"

int main() {
    const int sr = 48000, ch = 2, frames = sr;  // 1 second stereo
    SineOscillator osc;
    osc.setSampleRate(sr);
    osc.setFrequency(440.0f);
    std::vector<float> buf(frames * ch);

    // Off: silence.
    osc.render(buf.data(), frames, ch);
    for (float s : buf) assert(s == 0.0f);

    // On: correct pitch (count rising zero crossings), bounded level, channels equal.
    osc.setOn(true);
    osc.render(buf.data(), frames, ch);
    int crossings = 0; float peak = 0;
    for (int i = 1; i < frames; ++i) {
        if (buf[(i - 1) * ch] < 0 && buf[i * ch] >= 0) ++crossings;
        peak = std::fmax(peak, std::fabs(buf[i * ch]));
        assert(buf[i * ch] == buf[i * ch + 1]);
    }
    assert(crossings >= 439 && crossings <= 441);
    assert(peak > 0.29f && peak <= 0.3f + 1e-6f);

    // Ramp: first sample after start is near zero (no click).
    SineOscillator o2; o2.setSampleRate(sr); o2.setFrequency(1000); o2.setOn(true);
    float first[4]; o2.render(first, 2, 2);
    assert(std::fabs(first[2]) < 0.01f);

    // Off again: fades to silence within 10 ms.
    osc.setOn(false);
    osc.render(buf.data(), sr / 100, ch);
    assert(std::fabs(buf[(sr / 100 - 1) * ch]) < 1e-6f);

    std::printf("SineOscillator tests passed (%d crossings, peak %.3f)\n", crossings, peak);
    return 0;
}
