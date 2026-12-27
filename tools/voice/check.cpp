/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 *
 * Desktop test of the voice engine: check PACK THREADS < list of files with raw 16 kHz float samples.
 * Prints file, seconds needed, seconds of sound, text.
 */
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <iostream>

#include "recognizer.h"

#ifdef __ANDROID__
// A program without shared libraries, for the ARM emulator, has nothing to look this up in.
#include <dlfcn.h>
extern "C" int dladdr(const void *, Dl_info *) { return 0; }
#endif

using avatartype::Heard;
using avatartype::Recognizer;

int main(int argc, char **argv) {
    std::string error, path;
    const auto recognizer = argc > 2 ? Recognizer::open(argv[1], atoi(argv[2]), &error) : nullptr;
    if (!recognizer) {
        fprintf(stderr, "%s\n", error.c_str());
        return 1;
    }
    while (std::getline(std::cin, path)) {
        FILE *f = fopen(path.c_str(), "rb");
        if (!f) continue;
        std::vector<float> samples(Recognizer::kSampleRate * 30);
        samples.resize(fread(samples.data(), sizeof(float), samples.size(), f));
        fclose(f);
        const auto start = std::chrono::steady_clock::now();
        const Heard heard = recognizer->listen(samples.data(), samples.size());
        const double needed = std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count();
        printf("%s\t%.3f\t%.2f\t%s\n", path.c_str(), needed, samples.size() / 16000.0, heard.text.c_str());
        fflush(stdout);
    }
}
