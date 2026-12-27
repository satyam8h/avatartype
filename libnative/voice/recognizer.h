/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#ifndef AVATARTYPE_VOICE_RECOGNIZER_H
#define AVATARTYPE_VOICE_RECOGNIZER_H

#include <atomic>
#include <memory>
#include <string>
#include <vector>

namespace avatartype {

/** What was heard, and how many seconds at the end had no letters in them. */
struct Heard {
    std::string text;
    float silenceAtEnd = 0;
    bool isCancelled = false;
};

/**
 * Speech to text with a conformer network and CTC, on the CPU, without any network access. Not thread-safe except for
 * [cancel].
 */
class Recognizer {
public:
    static constexpr int kSampleRate = 16000;
    /** Longer pieces take much more memory; the network was trained on shorter ones. */
    static constexpr int kMaxSeconds = 25;

    /** @return null if the file isn't a voice pack this version can read; [error] says why */
    static std::unique_ptr<Recognizer> open(const std::string &path, int threads, std::string *error);
    ~Recognizer();

    /** @param samples mono, 16 kHz, -1 to 1 */
    Heard listen(const float *samples, size_t count);

    /** Makes a running [listen] return early. May be called from any thread. */
    void cancel() { mIsCancelled = true; }

    struct Model;

private:
    explicit Recognizer(std::unique_ptr<Model> model);
    std::unique_ptr<Model> mModel;
    std::atomic<bool> mIsCancelled{false};
};

/** Loudness of 80 bands every 10 ms, the way the network was trained: {frame 0: 80 values, frame 1: ...}. */
std::vector<float> melFrames(const float *samples, size_t count);

}  // namespace avatartype

#endif
