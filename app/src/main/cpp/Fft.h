#pragma once

#include <cmath>
#include <complex>
#include <utility>
#include <vector>

// In-place iterative radix-2 FFT. Size must be a power of two.
inline void fft(std::vector<std::complex<float>>& a) {
    const size_t n = a.size();
    for (size_t i = 1, j = 0; i < n; ++i) {
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) std::swap(a[i], a[j]);
    }
    for (size_t len = 2; len <= n; len <<= 1) {
        const double ang = -2 * 3.14159265358979323846 / static_cast<double>(len);
        const std::complex<float> wl(static_cast<float>(std::cos(ang)), static_cast<float>(std::sin(ang)));
        for (size_t i = 0; i < n; i += len) {
            std::complex<float> w(1, 0);
            for (size_t k = 0; k < len / 2; ++k) {
                const auto u = a[i + k];
                const auto v = a[i + k + len / 2] * w;
                a[i + k] = u + v;
                a[i + k + len / 2] = u - v;
                w *= wl;
            }
        }
    }
}

// Inverse FFT (scaled by 1/n), in place.
inline void ifft(std::vector<std::complex<float>>& a) {
    for (auto& v : a) v = std::conj(v);
    fft(a);
    const float scale = 1.0f / static_cast<float>(a.size());
    for (auto& v : a) v = std::conj(v) * scale;
}
