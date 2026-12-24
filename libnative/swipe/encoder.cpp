/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#include "encoder.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace avatartype {

namespace {

constexpr int N = Encoder::kPoints;
constexpr int kFeatures = 8;
constexpr int kChannels = 128;
constexpr int kHalf = 256;
constexpr int kWide = 2 * kHalf;
constexpr int kSqueezed = 32;
constexpr int kKernel = 7;
constexpr int kAdapted = 256;
constexpr int kWaves = 8;
constexpr int kDilations[] = {1, 2, 3, 5, 8};
constexpr float kPi = 3.14159265f;

float halfToFloat(const uint16_t half) {
    const uint32_t sign = static_cast<uint32_t>(half & 0x8000) << 16;
    const int exponent = half >> 10 & 0x1f;
    const uint32_t fraction = half & 0x3ff;
    if (exponent == 0) {
        const float value = std::ldexp(static_cast<float>(fraction), -24);
        return sign ? -value : value;
    }
    const uint32_t bits = sign | static_cast<uint32_t>(exponent + 112) << 23 | fraction << 13;
    float value;
    memcpy(&value, &bits, sizeof(value));
    return value;
}

/** Limited, because e^x gets infinite otherwise and the fast maths used here can't handle that. */
float sigmoid(const float value) { return 1.0f / (1.0f + std::exp(std::clamp(-value, -30.0f, 30.0f))); }

/** out += in * matrix, with one row of the matrix for every value of in. */
void addProduct(const float *in, const int inCount, const float *matrix, const int outCount, float *__restrict out) {
    int i = 0;
    for (; i + 4 <= inCount; i += 4) {
        const float a = in[i], b = in[i + 1], c = in[i + 2], d = in[i + 3];
        const float *__restrict m = matrix + i * outCount;
        const float *__restrict n = m + outCount;
        const float *__restrict o = n + outCount;
        const float *__restrict p = o + outCount;
        for (int j = 0; j < outCount; ++j) {
            out[j] += a * m[j] + b * n[j] + c * o[j] + d * p[j];
        }
    }
    for (; i < inCount; ++i) {
        const float a = in[i];
        const float *__restrict m = matrix + i * outCount;
        for (int j = 0; j < outCount; ++j) out[j] += a * m[j];
    }
}

/** Slides a small window over the values. The ends are continued with the first and last value. */
void slide(const float *in, const float *kernel, float *out) {
    for (int t = 0; t < N; ++t) {
        float sum = 0;
        for (int k = 0; k < kKernel; ++k) {
            sum += kernel[k] * in[std::clamp(t + k - kKernel / 2, 0, N - 1)];
        }
        out[t] = sum;
    }
}

}  // namespace

bool Encoder::load(const unsigned char *data, const size_t size) {
    static const char kMagic[] = "AVSWIPE1";
    constexpr size_t kHeader = 12;
    constexpr size_t kBlockCount = kKernel * kChannels + kChannels + kChannels * kWide + kWide + 2 * kHalf
        + kHalf * kChannels + kChannels + kChannels * kSqueezed + kSqueezed + kSqueezed * kChannels + kChannels;
    constexpr size_t kCount = 3 * kKernel + kKernel * kFeatures * kChannels + kChannels + kBlocks * kBlockCount
        + 2 * kChannels * kAdapted + kAdapted + kAdapted + 1 + kAdapted * kWaves * kWaves + kWaves * kWaves;
    uint32_t count = 0;
    if (size != kHeader + 2 * kCount || memcmp(data, kMagic, 8) != 0) return false;
    memcpy(&count, data + 8, sizeof(count));
    if (count != kCount) return false;
    mWeights.resize(kCount);
    for (size_t i = 0; i < kCount; ++i) {
        uint16_t half;
        memcpy(&half, data + kHeader + 2 * i, sizeof(half));
        mWeights[i] = halfToFloat(half);
    }
    const float *next = mWeights.data();
    const auto take = [&next](const size_t length) {
        const float *start = next;
        next += length;
        return start;
    };
    mSlope = take(kKernel);
    mBend = take(kKernel);
    mTurn = take(kKernel);
    mInput = take(kKernel * kFeatures * kChannels);
    mInputBias = take(kChannels);
    for (Block &block : mBlocks) {
        block.depth = take(kKernel * kChannels);
        block.depthBias = take(kChannels);
        block.widen = take(kChannels * kWide);
        block.widenBias = take(kWide);
        block.scale = take(kHalf);
        block.shift = take(kHalf);
        block.narrow = take(kHalf * kChannels);
        block.narrowBias = take(kChannels);
        block.squeeze = take(kChannels * kSqueezed);
        block.squeezeBias = take(kSqueezed);
        block.excite = take(kSqueezed * kChannels);
        block.exciteBias = take(kChannels);
    }
    mAdapter = take(2 * kChannels * kAdapted);
    mAdapterBias = take(kAdapted);
    mIntent = take(kAdapted);
    mIntentBias = take(1);
    mPattern = take(kAdapted * kWaves * kWaves);
    mPatternBias = take(kWaves * kWaves);
    return true;
}

void Encoder::resample(const float *x, const float *y, const float *t, const int count, float *outX, float *outY) {
    // First to 60 points a second, then to kPoints.
    std::vector<float> evenX, evenY;
    const float duration = count > 0 ? t[count - 1] - t[0] : 0;
    if (count > 1 && duration > 1e-3f) {
        const int evenCount = std::max(2, static_cast<int>(std::nearbyint(duration * 0.06f)) + 1);
        evenX.resize(evenCount);
        evenY.resize(evenCount);
        int from = 0;
        for (int i = 0; i < evenCount; ++i) {
            const float at = t[0] + duration * i / (evenCount - 1);
            while (from + 2 < count && t[from + 1] < at) ++from;
            const float step = t[from + 1] - t[from];
            const float part = step > 0 ? std::clamp((at - t[from]) / step, 0.0f, 1.0f) : 1.0f;
            evenX[i] = x[from] + (x[from + 1] - x[from]) * part;
            evenY[i] = y[from] + (y[from + 1] - y[from]) * part;
        }
    } else {
        evenX.assign(x, x + count);
        evenY.assign(y, y + count);
    }
    const int evenCount = static_cast<int>(evenX.size());
    for (int i = 0; i < kPoints; ++i) {
        const float at = static_cast<float>(evenCount - 1) * i / (kPoints - 1);
        const int from = std::min(static_cast<int>(at), std::max(0, evenCount - 2));
        const int to = std::min(from + 1, evenCount - 1);
        outX[i] = evenX[from] + (evenX[to] - evenX[from]) * (at - from);
        outY[i] = evenY[from] + (evenY[to] - evenY[from]) * (at - from);
    }
}

void Encoder::run(const float *x, const float *y, const float *keyX, const float *keyY, const int keyCount,
        float *out) const {
    // What the network sees: place, speed and bend in both directions, total speed, and how sharply the path turns.
    float seen[kFeatures][N];
    memcpy(seen[0], x, sizeof(seen[0]));
    memcpy(seen[1], y, sizeof(seen[1]));
    slide(x, mSlope, seen[2]);
    slide(y, mSlope, seen[3]);
    slide(x, mBend, seen[4]);
    slide(y, mBend, seen[5]);
    float angle[N];
    float turned = 0;
    float previous = 0;
    for (int t = 0; t < N; ++t) {
        seen[6][t] = std::sqrt(seen[2][t] * seen[2][t] + seen[3][t] * seen[3][t] + 1e-8f);
        const float direction = std::atan2(seen[3][t], seen[2][t]);
        if (t == 0) {
            turned = direction;
        } else {
            float change = direction - previous;
            if (change > kPi) change -= 2 * kPi;
            if (change < -kPi) change += 2 * kPi;
            turned += change;
        }
        previous = direction;
        angle[t] = turned;
    }
    slide(angle, mTurn, seen[7]);
    for (float &value : seen[7]) value = std::clamp(value, -2.0f, 2.0f);

    std::vector<float> state(N * kChannels);
    for (int t = 0; t < N; ++t) {
        float *row = &state[t * kChannels];
        memcpy(row, mInputBias, kChannels * sizeof(float));
        for (int k = 0; k < kKernel; ++k) {
            const int from = t + k - kKernel / 2;
            if (from < 0 || from >= N) continue;
            float values[kFeatures];
            for (int f = 0; f < kFeatures; ++f) values[f] = seen[f][from];
            addProduct(values, kFeatures, mInput + k * kFeatures * kChannels, kChannels, row);
        }
        for (int c = 0; c < kChannels; ++c) row[c] *= std::clamp(row[c] + 3, 0.0f, 6.0f) / 6;
    }

    std::vector<float> gated(N * kHalf);
    std::vector<float> change(N * kChannels);
    for (int b = 0; b < kBlocks; ++b) {
        const Block &block = mBlocks[b];
        float energy[kHalf] = {};
        for (int t = 0; t < N; ++t) {
            float mixed[kChannels];
            memcpy(mixed, block.depthBias, sizeof(mixed));
            for (int k = 0; k < kKernel; ++k) {
                const int from = t + (k - kKernel / 2) * kDilations[b];
                if (from < 0 || from >= N) continue;
                const float *row = &state[from * kChannels];
                const float *weights = block.depth + k * kChannels;
                for (int c = 0; c < kChannels; ++c) mixed[c] += row[c] * weights[c];
            }
            float wide[kWide];
            memcpy(wide, block.widenBias, sizeof(wide));
            addProduct(mixed, kChannels, block.widen, kWide, wide);
            float *row = &gated[t * kHalf];
            for (int c = 0; c < kHalf; ++c) {
                row[c] = sigmoid(wide[c]) * wide[c + kHalf];
                energy[c] += row[c] * row[c];
            }
        }
        float average = 0;
        for (float &value : energy) {
            value = std::sqrt(value / N + 1e-6f);
            average += value / kHalf;
        }
        float gain[kHalf];
        for (int c = 0; c < kHalf; ++c) gain[c] = 1 + block.scale[c] * energy[c] / (average + 1e-6f);
        float summary[kChannels] = {};
        for (int t = 0; t < N; ++t) {
            float *row = &gated[t * kHalf];
            for (int c = 0; c < kHalf; ++c) row[c] = row[c] * gain[c] + block.shift[c];
            float *result = &change[t * kChannels];
            memcpy(result, block.narrowBias, kChannels * sizeof(float));
            addProduct(row, kHalf, block.narrow, kChannels, result);
            for (int c = 0; c < kChannels; ++c) summary[c] += result[c] / N;
        }
        float squeezed[kSqueezed];
        memcpy(squeezed, block.squeezeBias, sizeof(squeezed));
        addProduct(summary, kChannels, block.squeeze, kSqueezed, squeezed);
        for (float &value : squeezed) value = std::max(value, 0.0f);
        float weight[kChannels];
        memcpy(weight, block.exciteBias, sizeof(weight));
        addProduct(squeezed, kSqueezed, block.excite, kChannels, weight);
        for (float &value : weight) value = sigmoid(value);
        for (int t = 0; t < N; ++t) {
            for (int c = 0; c < kChannels; ++c) state[t * kChannels + c] += change[t * kChannels + c] * weight[c];
        }
    }

    // The answer is a pattern of waves over the keyboard; a key's score is its height at the middle of that key.
    float waves[kMaxKeys][kWaves * kWaves];
    for (int key = 0; key < keyCount; ++key) {
        for (int i = 0; i < kWaves; ++i) {
            for (int j = 0; j < kWaves; ++j) {
                waves[key][i * kWaves + j] = std::cos(kPi * keyX[key] * i) * std::cos(kPi * keyY[key] * j);
            }
        }
    }
    for (int step = 0; step < kSteps; ++step) {
        float adapted[kAdapted];
        memcpy(adapted, mAdapterBias, sizeof(adapted));
        addProduct(&state[2 * step * kChannels], 2 * kChannels, mAdapter, kAdapted, adapted);
        float intent = *mIntentBias;
        addProduct(adapted, kAdapted, mIntent, 1, &intent);
        intent = sigmoid(intent);
        float pattern[kWaves * kWaves];
        memcpy(pattern, mPatternBias, sizeof(pattern));
        addProduct(adapted, kAdapted, mPattern, kWaves * kWaves, pattern);
        float *row = out + step * (keyCount + 1);
        float highest = -1e30f;
        for (int key = 0; key < keyCount; ++key) {
            row[key] = 0;
            for (int i = 0; i < kWaves * kWaves; ++i) row[key] += pattern[i] * waves[key][i];
            highest = std::max(highest, row[key]);
        }
        float total = 0;
        for (int key = 0; key < keyCount; ++key) total += std::exp(row[key] - highest);
        const float base = highest + std::log(total) - std::log(std::max(intent, 1e-7f));
        for (int key = 0; key < keyCount; ++key) row[key] = std::max(row[key] - base, -100.0f);
        row[keyCount] = std::max(std::log(std::max(1 - intent, 1e-7f)), -100.0f);
    }
}

}  // namespace avatartype
