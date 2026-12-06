// Desktop tests for the live effects:
// g++ -std=c++17 -O2 -pthread -I app/src/main/cpp app/src/test/cpp/master_fx_test.cpp -o master_fx_test && ./master_fx_test
#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

#include "MasterFx.h"

using fx::MasterFx;

static std::vector<float> sine(float hz, int n, int rate, float amp = 0.5f) {
    std::vector<float> x(static_cast<size_t>(n));
    for (int i = 0; i < n; ++i) x[i] = amp * static_cast<float>(std::sin(2 * fx::kPi * hz * i / rate));
    return x;
}
static double rms(const std::vector<float>& x, size_t a, size_t b) {
    double s = 0;
    for (size_t i = a; i < b; ++i) s += x[i] * x[i];
    return std::sqrt(s / static_cast<double>(b - a));
}
static int crossings(const std::vector<float>& x, size_t a, size_t b) {
    int c = 0;
    for (size_t i = a + 1; i < b; ++i) if (x[i - 1] < 0 && x[i] >= 0) ++c;
    return c;
}
static std::vector<float> one(int type, float amount, const std::vector<float>& x, int rate, float bpm = 120) {
    return MasterFx::render(x.data(), x.size(), rate, bpm, {type}, {amount}, false);
}

static void testEveryEffectIsSafe() {
    const int rate = 48000;
    std::vector<float> x = sine(220, rate, rate);
    for (int i = 0; i < rate; i += 997) x[i] = 0.9f;  // some clicks
    for (int t = 0; t < fx::COUNT; ++t)
        for (float a : {0.01f, 0.5f, 1.0f}) {
            const auto y = one(t, a, x, rate);
            assert(y.size() == x.size());
            for (float v : y) assert(std::isfinite(v) && v >= -1.0f && v <= 1.0f);
        }
    // Amount 0 is off.
    for (int t = 0; t < fx::COUNT; ++t) assert(one(t, 0.0f, x, rate) == x);
    std::puts("all 18 effects stay finite and in range; amount 0 leaves the sound alone");
}

static void testLiveMatchesOffline() {
    // The live chain in odd-sized stereo buffers gives the same as the offline render.
    const int rate = 44100;
    const auto x = sine(330, rate / 2, rate);
    const std::vector<int> chain = {fx::GATE, fx::REVERB, fx::DELAY, fx::CUTTER};
    const std::vector<float> amounts = {0.6f, 0.4f, 0.5f, 0.7f};
    const auto want = MasterFx::render(x.data(), x.size(), rate, 100, chain, amounts, false);
    MasterFx m;
    m.setRate(rate);
    m.setChain(chain);
    m.setBpm(100);
    for (size_t s = 0; s < amounts.size(); ++s) m.setAmount(static_cast<int>(s), amounts[s]);
    std::vector<float> got;
    for (size_t done = 0; done < x.size();) {
        const size_t n = std::min<size_t>(x.size() - done, 37 + done % 300);
        std::vector<float> buf(2 * n);
        for (size_t i = 0; i < n; ++i) buf[2 * i] = buf[2 * i + 1] = x[done + i];
        m.process(buf.data(), static_cast<int>(n), 2);
        for (size_t i = 0; i < n; ++i) got.push_back(std::clamp(buf[2 * i], -1.0f, 1.0f));
        done += n;
    }
    for (size_t i = 0; i < x.size(); ++i) assert(std::fabs(got[i] - want[i]) < 1e-5f);
    std::puts("live chain in small stereo buffers = offline render");
}

static void testSomeEffectsDoWhatTheySay() {
    const int rate = 48000;
    // Delay: a click comes back 0.3 s later.
    std::vector<float> click(rate, 0.0f);
    click[0] = 0.8f;
    const auto d = one(fx::DELAY, 0.5f, click, rate);
    assert(std::fabs(d[14400] - 0.4f) < 1e-6f && d[100] == 0.0f);
    // Gate at 120 BPM: open at the start of each 1/16 (6000 samples), shut at the end.
    const std::vector<float> ones(rate, 0.5f);
    const auto g = one(fx::GATE, 1.0f, ones, rate);
    assert(g[500] == 0.5f && g[5900] == 0.0f && g[6500] == 0.5f);
    // Filter all the way: a 5 kHz tone is gone, 100 Hz stays.
    assert(rms(one(fx::FILTER, 1.0f, sine(5000, rate, rate), rate), rate / 2, rate) < 0.01);
    assert(rms(one(fx::FILTER, 1.0f, sine(100, rate, rate), rate), rate / 2, rate) > 0.3);
    // Pitch +12: twice the crossings; near the bottom (-11, as 0 is off): about half.
    const auto s = sine(200, rate, rate);
    const int up = crossings(one(fx::PITCH, 1.0f, s, rate), rate / 4, rate);
    const int down = crossings(one(fx::PITCH, 0.01f, s, rate), rate / 4, rate);
    assert(std::abs(up - 300) < 15 && std::abs(down - 80) < 6);
    // Reverse: a rising ramp comes out falling within each chunk (one chunk later).
    std::vector<float> ramp(rate);
    for (int i = 0; i < rate; ++i) ramp[i] = static_cast<float>(i % 1500) / 3000.0f;
    const auto r = one(fx::REVERSE, 0.0f + 1e-4f, ramp, rate);  // chunk = 1/16 = 6000
    assert(r[6010] > r[6100] && r[6100] > r[7000]);
    // Stutter at full: the second 1/16 of a beat repeats the first.
    const auto st = one(fx::STUTTER, 1.0f, s, rate);
    assert(std::fabs(st[6000 + 123] - s[123]) < 1e-6f && std::fabs(st[24000 + 6123] - s[24000 + 123]) < 1e-6f);
    std::puts("delay, gate, filter, pitch, reverse and stutter do what they say");
}

static void testChainKeepsTails() {
    // Changing the chain keeps a unit that stays in place, so its echo carries on.
    const int rate = 48000;
    MasterFx m;
    m.setRate(rate);
    m.setChain({fx::DELAY});
    m.setAmount(0, 0.5f);
    std::vector<float> buf(2 * 1000, 0.0f);
    buf[0] = buf[1] = 0.8f;
    m.process(buf.data(), 1000, 2);
    m.setChain({fx::DELAY, fx::CRUSH});
    m.setAmount(1, 0.0f);
    std::vector<float> rest(2 * 14000, 0.0f);
    m.process(rest.data(), 14000, 2);
    assert(std::fabs(rest[2 * (14400 - 1000)] - 0.4f) < 1e-6f);
    // Off: nothing changes.
    m.setOn(false);
    std::vector<float> dry(2 * 100, 0.3f);
    m.process(dry.data(), 100, 2);
    for (float v : dry) assert(v == 0.3f);
    std::puts("echo carries on when the chain changes; off is dry");
}

static void testLoopRender() {
    // Loop render: a click at the end echoes round to the start.
    const int rate = 48000;
    std::vector<float> x(rate, 0.0f);
    x[rate - 100] = 0.8f;
    const auto y = MasterFx::render(x.data(), x.size(), rate, 120, {fx::DELAY}, {0.5f}, true);
    assert(std::fabs(y[14400 - 100] - 0.4f) < 1e-6f);
    std::puts("loop render wraps tails round");
}

int main() {
    testEveryEffectIsSafe();
    testLiveMatchesOffline();
    testSomeEffectsDoWhatTheySay();
    testChainKeepsTails();
    testLoopRender();
    std::puts("MasterFx tests passed");
    return 0;
}
