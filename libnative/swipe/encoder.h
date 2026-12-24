/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#ifndef AVATARTYPE_SWIPE_ENCODER_H
#define AVATARTYPE_SWIPE_ENCODER_H

#include <cstddef>
#include <vector>

namespace avatartype {

/**
 * Runs the FUTO Swipe encoder: reads the path of a finger and says for 32 moments how likely it was aiming at each key.
 *
 * The network is small (635,000 numbers), so it is written out here instead of adding a machine learning library.
 * tools/swipe checks it against the original.
 */
class Encoder {
 public:
    /** Points of the path the network looks at. */
    static constexpr int kPoints = 64;
    /** Moments it answers for. */
    static constexpr int kSteps = 32;
    static constexpr int kMaxKeys = 64;

    /** Reads what tools/swipe/convert.py wrote. Returns false if this isn't such a file. */
    bool load(const unsigned char *data, size_t size);

    /**
     * @param x, y the path, kPoints values each. 0 to 1 is the area of the letter keys.
     * @param keyX, keyY middle of every key in the same measure.
     * @param out for each step the natural logarithm of the probability of every key, then of "no key":
     *     kSteps * (keyCount + 1) values.
     */
    void run(const float *x, const float *y, const float *keyX, const float *keyY, int keyCount, float *out) const;

    /** Brings a path with times in milliseconds to kPoints values, the way the network was trained. */
    static void resample(const float *x, const float *y, const float *t, int count, float *outX, float *outY);

 private:
    static constexpr int kBlocks = 5;

    struct Block {
        const float *depth, *depthBias, *widen, *widenBias, *scale, *shift, *narrow, *narrowBias, *squeeze,
            *squeezeBias, *excite, *exciteBias;
    };

    std::vector<float> mWeights;
    const float *mSlope = nullptr, *mBend = nullptr, *mTurn = nullptr;
    const float *mInput = nullptr, *mInputBias = nullptr;
    Block mBlocks[kBlocks] = {};
    const float *mAdapter = nullptr, *mAdapterBias = nullptr;
    const float *mIntent = nullptr, *mIntentBias = nullptr;
    const float *mPattern = nullptr, *mPatternBias = nullptr;
};

}  // namespace avatartype

#endif  // AVATARTYPE_SWIPE_ENCODER_H
