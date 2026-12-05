#pragma once

#include <cstddef>
#include <vector>

// Linear-interpolation sample rate conversion. Good enough for loading sounds;
// a higher quality resampler can replace it later without changing callers.
inline std::vector<float> resampleLinear(const float* in, size_t numIn, int inRate, int outRate) {
    if (numIn == 0 || inRate <= 0 || outRate <= 0) return {};
    if (inRate == outRate) return std::vector<float>(in, in + numIn);

    const double step = static_cast<double>(inRate) / outRate;
    const size_t numOut = static_cast<size_t>(static_cast<double>(numIn) / step);
    std::vector<float> out(numOut);
    for (size_t i = 0; i < numOut; ++i) {
        const double pos = static_cast<double>(i) * step;
        const size_t i0 = static_cast<size_t>(pos);
        const size_t i1 = i0 + 1 < numIn ? i0 + 1 : i0;
        const float frac = static_cast<float>(pos - static_cast<double>(i0));
        out[i] = in[i0] + (in[i1] - in[i0]) * frac;
    }
    return out;
}
