// Desktop test for the drum machine: step timing, MIDI export, loop render, WAV encoding.
// Build: g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/drum_machine_test.cpp app/src/main/cpp/DrumExport.cpp
#include <cassert>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <utility>
#include <vector>

#include "DrumExport.h"
#include "StepSequencer.h"

namespace {

void testSequencer() {
    StepSequencer seq;
    seq.setBpm(120);  // 16th = 0.125 s = 6000 frames at 48 kHz
    seq.setStep(0, 0, true);
    seq.setStep(5, 3, true);  // the sixth row (other) works too
    assert(seq.step(5, 3) && seq.rowMask(5) == 8u);
    seq.setStep(5, 3, false);
    seq.setStep(0, 4, true);
    assert(seq.step(0, 0) && seq.step(0, 4) && !seq.step(0, 1));
    seq.setStep(0, 4, false);
    assert(!seq.step(0, 4));
    assert(seq.rowMask(0) == 1u);

    // Nothing happens before play.
    int calls = 0;
    seq.process(512, 48000, [&](int, const StepSequencer::Hit&) { ++calls; });
    assert(calls == 0 && seq.currentStep() == -1);

    // Steps arrive every 6000 frames, at the right offset inside each buffer, 0..15 then 0 again.
    for (int s = 0; s < 16; ++s) seq.setStep(0, s, true);  // a hit on every step
    seq.play();
    std::vector<long> at;
    std::vector<int> steps;
    long frame = 0;
    for (int b = 0; b < 400; ++b) {  // 400 * 480 = 192000 frames = 32 steps
        seq.process(480, 48000, [&](int off, const StepSequencer::Hit& h) {
            const int st = h.step;
            assert(off >= 0 && off < 480);
            at.push_back(frame + off);
            steps.push_back(st);
        });
        frame += 480;
    }
    assert(at.size() == 32);
    for (size_t i = 0; i < at.size(); ++i) {
        assert(at[i] == static_cast<long>(i) * 6000);
        assert(steps[i] == static_cast<int>(i % 16));
    }
    seq.stop();
    assert(!seq.isPlaying() && seq.currentStep() == -1);
    std::puts("sequencer: 32 steps on time");
}

void testFeel() {
    // 120 BPM at 48 kHz: 6000 frames per step. Feel on: every step 60 ms (2880 frames) later,
    // plus its own offset: step 2 swung 30 ms late, step 1 rushed 20 ms early.
    StepSequencer seq;
    seq.setBpm(120);
    seq.setStepOffset(2, 30.0f);
    seq.setStepOffset(1, -20.0f);
    seq.setStepOffset(5, 500.0f);  // clamped to 60 ms
    seq.setVelocity(0, 2, 0.4f);
    assert(seq.velocity(0, 2) == 1.0f);  // feel off: full loudness
    seq.setFeelOn(true);
    assert(std::fabs(seq.velocity(0, 2) - 0.4f) < 1e-6f && seq.velocity(1, 2) == 1.0f);
    // The user's velocity (hat lane) applies with feel on (times the groove's) and off.
    seq.setUserVelocity(0, 2, 0.5f);
    assert(std::fabs(seq.velocity(0, 2) - 0.2f) < 1e-6f);
    seq.setFeelOn(false);
    assert(std::fabs(seq.velocity(0, 2) - 0.5f) < 1e-6f);
    seq.setUserVelocity(0, 2, 1.0f);
    seq.setFeelOn(true);
    for (int s = 0; s < 16; ++s) seq.setStep(0, s, true);  // a hit on every step
    seq.play();
    std::vector<long> at;
    std::vector<int> steps;
    long frame = 0;
    for (int b = 0; b < 400; ++b) {
        seq.process(480, 48000, [&](int off, const StepSequencer::Hit& h) {
            const int st = h.step;
            assert(off >= 0 && off < 480);
            at.push_back(frame + off);
            steps.push_back(st);
        });
        frame += 480;
    }
    const long lead = 2880;
    for (size_t i = 0; i < 16; ++i) {
        assert(steps[i] == static_cast<int>(i));
        long expect = static_cast<long>(i) * 6000 + lead;
        if (i == 1) expect -= 960;
        if (i == 2) expect += 1440;
        if (i == 5) expect += 2880;
        assert(std::labs(at[i] - expect) <= 1);
    }
    std::puts("groove feel: steps early/late as set, loudness per row and step");
}

uint32_t be(const std::vector<uint8_t>& b, size_t at, int n) {
    uint32_t v = 0;
    for (int i = 0; i < n; ++i) v = (v << 8) | b[at + i];
    return v;
}

void testMidi() {
    std::array<uint32_t, kExportRows> rows{};
    rows[0] = 0x0101;  // kick on steps 0 and 8
    rows[1] = 0x1010;  // snare on 4 and 12
    rows[2] = 0x5555;  // hats on every 8th
    rows[5] = 0x8000;  // other (clap) on the last 16th
    const auto m = makeDrumMidi(rows, 16, 2, 100.0f);
    assert(std::memcmp(m.data(), "MThd", 4) == 0 && be(m, 4, 4) == 6);
    assert(be(m, 8, 2) == 0 && be(m, 10, 2) == 1 && be(m, 12, 2) == 96);
    assert(std::memcmp(m.data() + 14, "MTrk", 4) == 0 && be(m, 18, 4) == m.size() - 22);

    // Walk the track: count note-ons per note, check the tempo and where it ends.
    size_t p = 22;
    uint32_t tick = 0, tempo = 0;
    int ons[128] = {0};
    bool ended = false;
    while (p < m.size()) {
        uint32_t d = 0;
        uint8_t c;
        do {
            c = m[p++];
            d = (d << 7) | (c & 0x7F);
        } while (c & 0x80);
        tick += d;
        const uint8_t st = m[p++];
        if (st == 0xFF) {
            const uint8_t type = m[p++];
            const uint8_t len = m[p++];
            if (type == 0x51) tempo = be(m, p, 3);
            if (type == 0x2F) ended = true;
            p += len;
        } else {
            const uint8_t note = m[p++], vel = m[p++];
            assert((st & 0x0F) == 9);  // drum channel
            if ((st & 0xF0) == 0x90 && vel > 0) ++ons[note];
        }
    }
    assert(ended && tick == 2 * 16 * 24);  // ends exactly after 2 bars
    assert(tempo == 600000);               // 100 BPM
    assert(ons[36] == 4 && ons[38] == 4 && ons[42] == 16 && ons[49] == 0 && ons[39] == 2);
    std::puts("midi: 2 bars, notes and tempo right");
}

void testLoopAndWav() {
    const int sr = 1000;  // small numbers: 120 BPM -> 125 frames per step, 2000 per bar
    std::array<std::vector<float>, kExportRows> sounds;
    sounds[0] = std::vector<float>(300, 0.5f);  // rings past the end of the bar
    std::array<uint32_t, kExportRows> rows{};
    rows[0] = 1u | (1u << 15);  // step 0 and the last step
    const auto loop = renderDrumLoop(sounds, rows, 16, 1, 120.0f, sr);
    assert(loop.size() == 2000);
    // The hit on the last step (frame 1875) rings 300 frames: 125 at the end, 175 wrapped
    // round onto step 0's hit. Together that peaks at 1.0, so all is turned down to 0.98.
    const float g = 0.98f;
    assert(std::fabs(loop[1900] - 0.5f * g) < 1e-5f);  // last hit
    assert(std::fabs(loop[100] - 1.0f * g) < 1e-5f);   // step 0 + wrapped tail
    assert(std::fabs(loop[250] - 0.5f * g) < 1e-5f);   // wrapped tail over, step 0 rings on
    assert(loop[1000] == 0.0f);
    float peak = 0;
    for (float v : loop) peak = std::max(peak, std::fabs(v));
    assert(peak <= 0.98f + 1e-6f);  // turned down instead of clipping

    // Velocities: row 2 (hi-hat) at 0.25 on step 4, everything else full.
    std::array<std::vector<float>, kExportRows> hat;
    hat[2] = std::vector<float>(10, 0.4f);
    std::array<uint32_t, kExportRows> hatRows{};
    hatRows[2] = 1u | (1u << 4);
    std::vector<float> vel(kExportRows * 16, 1.0f);
    vel[2 * 16 + 4] = 0.25f;
    const auto soft = renderDrumLoop(hat, hatRows, 16, 1, 120.0f, sr, vel);
    assert(std::fabs(soft[0] - 0.4f) < 1e-6f && std::fabs(soft[500] - 0.1f) < 1e-6f);
    const auto full = renderDrumLoop(hat, hatRows, 16, 1, 120.0f, sr);
    assert(std::fabs(full[500] - 0.4f) < 1e-6f);   // without velocities every hit is full

    const std::vector<float> s = {0.0f, 1.0f, -1.0f, 0.5f};
    const auto w = encodeWav16(s.data(), s.size(), 44100);
    assert(w.size() == 44 + 8);
    assert(std::memcmp(w.data(), "RIFF", 4) == 0 && std::memcmp(w.data() + 8, "WAVE", 4) == 0);
    auto le = [&](size_t at, int n) {
        uint32_t v = 0;
        for (int i = n - 1; i >= 0; --i) v = (v << 8) | w[at + i];
        return v;
    };
    assert(le(22, 2) == 1 && le(24, 4) == 44100 && le(34, 2) == 16 && le(40, 4) == 8);
    assert(static_cast<int16_t>(le(46, 2)) == 32767 && static_cast<int16_t>(le(48, 2)) == -32767);
    std::puts("loop wraps seamlessly; WAV header and samples right");
}

void testNudge() {
    // 120 BPM at 1000 Hz: a step every 125 frames; a 20 ms nudge moves the next steps 20 frames later.
    StepSequencer seq;
    seq.setBpm(120);
    for (int s = 0; s < 16; ++s) seq.setStep(0, s, true);  // a hit on every step
    seq.play();
    std::vector<int> at;
    seq.process(100, 1000, [&](int f, const StepSequencer::Hit&) { at.push_back(f); });
    seq.nudge(20);
    seq.process(100, 1000, [&](int f, const StepSequencer::Hit&) { at.push_back(100 + f); });
    seq.nudge(-10);
    seq.process(200, 1000, [&](int f, const StepSequencer::Hit&) { at.push_back(200 + f); });
    assert(at.size() == 4 && at[0] == 0 && at[1] == 145 && at[2] == 260 && at[3] == 385);
    std::puts("nudge moves the beat later and earlier");
    // Bend 2x: steps come twice as often while held, then back to normal.
    StepSequencer b;
    b.setBpm(120);
    for (int s = 0; s < 16; ++s) b.setStep(0, s, true);  // a hit on every step
    b.play();
    std::vector<int> bt;
    b.setBend(2.0f);
    b.process(130, 1000, [&](int f, const StepSequencer::Hit&) { bt.push_back(f); });
    b.setBend(1.0f);
    b.process(200, 1000, [&](int f, const StepSequencer::Hit&) { bt.push_back(130 + f); });
    assert(bt.size() == 5 && bt[1] == 62 && bt[2] == 125 && bt[3] == 187 && bt[4] == 312);
    std::puts("bend speeds the beat up while held");
}
}  // namespace

// Runs [frames] frames in buffers of 100 at 1000 Hz and returns (frame, hit) of each hit.
std::vector<std::pair<long, StepSequencer::Hit>> run(StepSequencer& seq, int frames) {
    std::vector<std::pair<long, StepSequencer::Hit>> out;
    for (long f = 0; f < frames; f += 100)
        seq.process(100, 1000, [&](int off, const StepSequencer::Hit& h) { out.push_back({f + off, h}); });
    return out;
}

void testLanes() {
    // 120 BPM at 1000 Hz: a quarter is 500 frames, a 16th 125.
    {   // Rate: kick in 8ths (250 frames), hats in 32nds (62.5), each lane on its own clock.
        StepSequencer seq;
        seq.setBpm(120);
        seq.setLane(0, 2, 16, StepSequencer::kForward, 0);
        seq.setLane(2, 8, 16, StepSequencer::kForward, 0);
        for (int s = 0; s < 16; ++s) { seq.setStep(0, s, true); seq.setStep(2, s, true); }
        seq.play();
        auto h = run(seq, 1000);
        int kicks = 0, hats = 0;
        for (auto& [f, hit] : h) {
            if (hit.row == 0) { assert(f == kicks * 250); ++kicks; }
            if (hit.row == 2) { assert(std::labs(f - static_cast<long>(hats * 62.5)) <= 1); ++hats; }
        }
        assert(kicks == 4 && hats == 16);
    }
    {   // Length 3 loops 0,1,2,0,1,2; backward 2,1,0; pendulum 0,1,2,1,0,1.
        StepSequencer seq;
        seq.setBpm(120);
        for (int r = 0; r < 3; ++r) for (int s = 0; s < 16; ++s) seq.setStep(r, s, true);
        seq.setLane(0, 4, 3, StepSequencer::kForward, 0);
        seq.setLane(1, 4, 3, StepSequencer::kBackward, 0);
        seq.setLane(2, 4, 3, StepSequencer::kPendulum, 0);
        seq.play();
        std::vector<int> a, b, c;
        for (auto& [f, hit] : run(seq, 700)) (hit.row == 0 ? a : hit.row == 1 ? b : c).push_back(hit.step);
        assert((a == std::vector<int>{0, 1, 2, 0, 1, 2}));
        assert((b == std::vector<int>{2, 1, 0, 2, 1, 0}));
        assert((c == std::vector<int>{0, 1, 2, 1, 0, 1}));
        assert(seq.laneStep(0) == 2 && seq.laneLength(0) == 3);
    }
    {   // Swing 0.5 on the lane + global 0.2 = 0.7: every second step 0.35 * 125 frames late.
        StepSequencer seq;
        seq.setBpm(120);
        for (int s = 0; s < 16; ++s) seq.setStep(0, s, true);
        seq.setLane(0, 4, 16, StepSequencer::kForward, 0.5f);
        seq.setGlobal(0.2f, 0);
        seq.play();
        auto h = run(seq, 500);
        assert(h.size() == 4 && h[0].first == 0 && h[1].first == 125 + 43 && h[2].first == 250 && h[3].first == 375 + 43);
    }
    {   // Per step: chance 0 never plays, roll 3 = three hits in the step, nudge -20 ms early,
        // pitch and decay handed to the pad, velocity kept.
        StepSequencer seq;
        seq.setBpm(120);
        for (int s = 0; s < 4; ++s) seq.setStep(0, s, true);
        seq.setStepParams(0, 1, 0.0f, 1, 0, 0, 1);
        seq.setStepParams(0, 2, 1.0f, 3, 0, 7, 0.5f);
        seq.setStepParams(0, 3, 1.0f, 1, -20, 0, 1);
        seq.setUserVelocity(0, 2, 0.5f);
        seq.play();
        auto h = run(seq, 500);
        assert(h.size() == 5);
        assert(h[0].first == 0 && h[0].second.step == 0);
        assert(h[1].first == 250 && h[2].first == 291 && h[3].first == 333);  // roll: 250, 291.7, 333.3
        assert(h[1].second.semitones == 7 && h[1].second.decay == 0.5f && h[1].second.gain == 0.5f);
        assert(std::fabs(h[2].second.gain - 0.4f) < 1e-6f);                    // later roll hits a bit softer
        assert(h[4].first == 355 && h[4].second.step == 3);                      // 375 - 20
        // Chance 0.5 plays about half the time.
        StepSequencer c;
        c.setBpm(120);
        for (int s = 0; s < 16; ++s) { c.setStep(0, s, true); c.setStepParams(0, s, 0.5f, 1, 0, 0, 1); }
        c.play();
        const size_t n = run(c, 125 * 400).size();
        assert(n > 160 && n < 240);
    }
    {   // Humanize 1: hits within 20 ms of the grid, and not all on it.
        StepSequencer seq;
        seq.setBpm(120);
        for (int s = 0; s < 16; ++s) seq.setStep(0, s, true);
        seq.setGlobal(0, 1.0f);
        seq.play();
        auto h = run(seq, 125 * 40);
        int off = 0;
        for (auto& [f, hit] : h) {
            const long grid = static_cast<long>(std::lround(f / 125.0)) * 125;
            assert(std::labs(f - grid) <= 20 && hit.gain <= 1.0f && hit.gain >= 0.69f);
            if (f != grid) ++off;
        }
        assert(h.size() >= 39 && h.size() <= 41 && off > 20);
    }
    std::puts("lanes: rate, length, direction, swing; steps: chance, roll, nudge, pitch, decay; humanize");
}

int main() {
    testNudge();
    testSequencer();
    testFeel();
    testMidi();
    testLoopAndWav();
    testLanes();
    std::puts("Drum machine tests passed");
    return 0;
}
