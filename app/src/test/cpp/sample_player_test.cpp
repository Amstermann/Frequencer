// Desktop test for Resampler and SamplePlayer.
// Build: g++ -std=c++17 -pthread -I app/src/main/cpp app/src/test/cpp/sample_player_test.cpp
#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

#include "Resampler.h"
#include "SamplePlayer.h"

static void testResampler() {
    std::vector<float> ramp(441);
    for (size_t i = 0; i < ramp.size(); ++i) ramp[i] = static_cast<float>(i);

    // Same rate: copy.
    assert(resampleLinear(ramp.data(), ramp.size(), 48000, 48000) == ramp);
    // 44.1k -> 48k: length scales, values stay on the ramp.
    auto up = resampleLinear(ramp.data(), ramp.size(), 44100, 48000);
    assert(up.size() == 480);
    for (size_t i = 0; i < up.size(); ++i) {
        const double expected = std::fmin(i * 44100.0 / 48000.0, 440.0);  // holds last value at the end
        assert(std::fabs(up[i] - static_cast<float>(expected)) < 1e-3f);
    }
    // Downsample halves length.
    assert(resampleLinear(ramp.data(), 440, 96000, 48000).size() == 220);
    // Empty / bad input.
    assert(resampleLinear(nullptr, 0, 44100, 48000).empty());
    assert(resampleLinear(ramp.data(), ramp.size(), 0, 48000).empty());
}

static void testPlayer() {
    SamplePlayer p;
    std::vector<float> buf(20, 0.0f);

    // Nothing loaded: render is a no-op even if play() was called.
    p.play();
    p.render(buf.data(), 10, 2);
    for (float s : buf) assert(s == 0.0f);

    p.setSample({0.1f, 0.2f, 0.3f});
    assert(!p.isPlaying());  // loading stops playback
    p.render(buf.data(), 10, 2);
    for (float s : buf) assert(s == 0.0f);

    // Plays once, adds into both channels, then stops by itself.
    std::fill(buf.begin(), buf.end(), 0.5f);
    p.play();
    p.render(buf.data(), 10, 2);
    assert(std::fabs(buf[0] - 0.6f) < 1e-6f && std::fabs(buf[1] - 0.6f) < 1e-6f);
    assert(std::fabs(buf[4] - 0.8f) < 1e-6f);
    assert(buf[6] == 0.5f);  // past the end: untouched
    assert(!p.isPlaying());

    // play() again restarts from the beginning; stop() halts mid-way.
    std::vector<float> mono(2, 0.0f);
    p.play();
    p.render(mono.data(), 2, 1);
    assert(std::fabs(mono[0] - 0.1f) < 1e-6f && std::fabs(mono[1] - 0.2f) < 1e-6f);
    p.stop();
    std::fill(mono.begin(), mono.end(), 0.0f);
    p.render(mono.data(), 2, 1);
    assert(mono[0] == 0.0f);
    p.play();
    p.render(mono.data(), 1, 1);
    assert(std::fabs(mono[0] - 0.1f) < 1e-6f);
}

static void testRange() {
    SamplePlayer p;
    std::vector<float> ramp(100);
    for (size_t i = 0; i < ramp.size(); ++i) ramp[i] = static_cast<float>(i);
    p.setSample(ramp);
    assert(p.position() < 0);

    // Plays only from 20% to 30%.
    p.setRange(0.2f, 0.3f);
    p.play();
    std::vector<float> out(5, 0.0f);
    p.render(out.data(), 5, 1);
    assert(out[0] == 20.0f && out[4] == 24.0f);
    assert(std::fabs(p.position() - 0.25f) < 1e-6f);
    std::vector<float> rest(10, 0.0f);
    p.render(rest.data(), 10, 1);
    assert(rest[4] == 29.0f && rest[5] == 0.0f);  // stops at the end locator
    assert(!p.isPlaying() && p.position() < 0);

    // Reversed locators are swapped; out-of-range values are clamped.
    p.setRange(0.9f, 0.5f);
    p.play();
    std::fill(out.begin(), out.end(), 0.0f);
    p.render(out.data(), 1, 1);
    assert(out[0] == 50.0f);
    p.setRange(-1.0f, 2.0f);
    p.play();
    p.render(out.data(), 1, 1);
    assert(p.position() > 0 && p.position() < 0.02f);

    // stop() clears the position.
    p.stop();
    assert(p.position() < 0);
}

static void testCue() {
    SamplePlayer p;
    std::vector<float> ramp(100);
    for (size_t i = 0; i < ramp.size(); ++i) ramp[i] = static_cast<float>(i);
    p.setSample(ramp);
    p.setRange(0.2f, 0.8f);
    std::vector<float> out(1, 0.0f);

    // Play starts at the tapped position.
    p.setCue(0.5f);
    p.play();
    p.render(out.data(), 1, 1);
    assert(out[0] == 50.0f);

    // A tap while playing jumps there.
    p.setCue(0.6f);
    out[0] = 0.0f;
    p.render(out.data(), 1, 1);
    assert(out[0] == 60.0f);

    // A cue outside the locators falls back to the start locator.
    p.stop();
    p.setCue(0.1f);
    p.play();
    out[0] = 0.0f;
    p.render(out.data(), 1, 1);
    assert(out[0] == 20.0f);
}

static void testLoop() {
    SamplePlayer p;
    std::vector<float> d(100);
    for (size_t i = 0; i < d.size(); ++i) d[i] = static_cast<float>(i);
    p.setSample(d);
    p.setRange(0.2f, 0.3f);  // samples 20..29
    p.setLooping(true);
    p.play();
    std::vector<float> out(35, 0.0f);
    p.render(out.data(), 35, 1);
    for (size_t i = 0; i < out.size(); ++i) assert(out[i] == static_cast<float>(20 + i % 10));
    assert(p.isPlaying());
    p.render(out.data(), 5, 1);  // carries on across buffers
    assert(p.isPlaying());
    p.setLooping(false);
    std::vector<float> rest(20, 0.0f);
    p.render(rest.data(), 20, 1);
    assert(!p.isPlaying());
    std::printf("loop repeats between the locators, stops when looping is turned off\n");
}

static void testPanAndStereo() {
    SamplePlayer p;
    p.setSample(std::vector<float>(10, 1.0f));
    p.play();
    std::vector<float> out(20, 0.0f);
    p.render(out.data(), 10, 2);
    assert(out[0] == 1.0f && out[1] == 1.0f);   // centred: both sides full
    p.setPan(-0.5f);
    p.play();
    std::fill(out.begin(), out.end(), 0.0f);
    p.render(out.data(), 10, 2);
    assert(out[0] == 1.0f && std::fabs(out[1] - 0.5f) < 1e-6f);   // half left: right turned down
    SamplePlayer s;
    s.setSample(std::vector<float>(10, 0.25f), std::vector<float>(10, -0.75f));
    s.play();
    std::fill(out.begin(), out.end(), 0.0f);
    s.render(out.data(), 10, 2);
    assert(out[0] == 0.25f && out[1] == -0.75f);   // stereo keeps its sides
    std::vector<float> mono(10, 0.0f);
    s.play();
    s.render(mono.data(), 10, 1);
    assert(std::fabs(mono[0] + 0.25f) < 1e-6f);    // on a mono output both sides are averaged
    std::printf("pan turns the far side down; stereo samples keep left and right\n");
}

int main() {
    testResampler();
    testPlayer();
    testRange();
    testCue();
    std::puts("Resampler and SamplePlayer tests passed");
    testLoop();
    testPanAndStereo();
    return 0;
}
