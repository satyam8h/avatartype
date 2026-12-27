/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#include <algorithm>
#include <array>
#include <cmath>
#include <complex>

#include "recognizer.h"

namespace avatartype {

namespace {

constexpr int kFft = 512, kWindow = 400, kHop = 160, kBands = 80, kBins = kFft / 2 + 1;
constexpr double kPi = 3.14159265358979323846;

/** The mel scale of Slaney's toolbox: linear up to 1000 Hz, logarithmic above. */
double toMel(double hz) {
    return hz < 1000 ? hz * 3 / 200 : 15 + std::log(hz / 1000) * 27 / std::log(6.4);
}

double toHz(double mel) {
    return mel < 15 ? mel * 200 / 3 : 1000 * std::exp((mel - 15) * std::log(6.4) / 27);
}

struct Tables {
    std::array<float, kFft> window{};
    std::array<std::complex<float>, kFft / 2> turn;
    std::array<int, kFft> order{};
    std::vector<float> bands = std::vector<float>(kBands * kBins, 0.0f);
    std::array<int, kBands> first{}, last{};

    Tables() {
        for (int i = 0; i < kWindow; i++) {
            window[(kFft - kWindow) / 2 + i] = static_cast<float>(0.5 - 0.5 * std::cos(2 * kPi * i / (kWindow - 1)));
        }
        for (int i = 0; i < kFft / 2; i++) turn[i] = std::polar(1.0f, static_cast<float>(-2 * kPi * i / kFft));
        for (int i = 0; i < kFft; i++) {
            int r = 0;
            for (int b = 0; b < 9; b++) r |= (i >> b & 1) << (8 - b);
            order[i] = r;
        }
        const double top = toMel(Recognizer::kSampleRate / 2.0);
        for (int b = 0; b < kBands; b++) {
            const double low = toHz(top * b / (kBands + 1)), middle = toHz(top * (b + 1) / (kBands + 1)),
                         high = toHz(top * (b + 2) / (kBands + 1));
            first[b] = kBins;
            for (int i = 0; i < kBins; i++) {
                const double hz = static_cast<double>(i) * Recognizer::kSampleRate / kFft;
                const double w = std::max(0.0, std::min((hz - low) / (middle - low), (high - hz) / (high - middle)));
                if (w > 0) {
                    bands[b * kBins + i] = static_cast<float>(w * 2 / (high - low));
                    first[b] = std::min(first[b], i);
                    last[b] = i;
                }
            }
        }
    }
};

}  // namespace

std::vector<float> melFrames(const float *samples, const size_t count) {
    static const Tables tables;
    const int frames = static_cast<int>(count / kHop) + 1;
    std::vector<float> out(static_cast<size_t>(frames) * kBands);
    // Quieter low tones, louder high ones.
    std::vector<float> sound(count);
    for (size_t i = 0; i < count; i++) sound[i] = samples[i] - (i > 0 ? 0.97f * samples[i - 1] : 0.0f);
    std::array<std::complex<float>, kFft> z;
    std::array<float, kBins> power{};
    for (int f = 0; f < frames; f++) {
        const long start = static_cast<long>(f) * kHop - kFft / 2;
        for (int i = 0; i < kFft; i++) {
            const long at = start + i;
            z[tables.order[i]] = at >= 0 && at < static_cast<long>(count) ? sound[at] * tables.window[i] : 0.0f;
        }
        for (int size = 2; size <= kFft; size *= 2) {
            const int half = size / 2, step = kFft / size;
            for (int i = 0; i < kFft; i += size) {
                for (int k = 0; k < half; k++) {
                    const std::complex<float> w = tables.turn[k * step], b = z[i + k + half];
                    const std::complex<float> t(w.real() * b.real() - w.imag() * b.imag(),
                                                w.real() * b.imag() + w.imag() * b.real());
                    z[i + k + half] = z[i + k] - t;
                    z[i + k] += t;
                }
            }
        }
        for (int i = 0; i < kBins; i++) power[i] = z[i].real() * z[i].real() + z[i].imag() * z[i].imag();
        for (int b = 0; b < kBands; b++) {
            float sum = 0;
            for (int i = tables.first[b]; i <= tables.last[b]; i++) sum += tables.bands[b * kBins + i] * power[i];
            out[static_cast<size_t>(f) * kBands + b] = std::log(sum + 5.9604645e-8f);
        }
    }
    // Every band gets an average of 0 and a spread of 1, so loud and quiet voices look the same.
    for (int b = 0; b < kBands; b++) {
        double sum = 0, square = 0;
        for (int f = 0; f < frames; f++) sum += out[static_cast<size_t>(f) * kBands + b];
        const double mean = sum / frames;
        for (int f = 0; f < frames; f++) {
            const double d = out[static_cast<size_t>(f) * kBands + b] - mean;
            square += d * d;
        }
        const double spread = std::sqrt(square / std::max(1, frames - 1)) + 1e-5;
        for (int f = 0; f < frames; f++) {
            float &v = out[static_cast<size_t>(f) * kBands + b];
            v = static_cast<float>((v - mean) / spread);
        }
    }
    return out;
}

}  // namespace avatartype
