/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#include <jni.h>

#include <algorithm>
#include <vector>

#include "recognizer.h"

using avatartype::Heard;
using avatartype::Recognizer;

namespace {

jstring utf(JNIEnv *env, const std::string &text) {
    // NewStringUTF wants a special kind of UTF-8; Hindi letters are the same in both.
    return env->NewStringUTF(text.c_str());
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_avatartype_voice_VoiceEngine_nativeOpen(JNIEnv *env, jclass, jstring path, jint threads,
                                                                        jobjectArray error) {
    const char *chars = env->GetStringUTFChars(path, nullptr);
    std::string why;
    std::unique_ptr<Recognizer> recognizer = Recognizer::open(chars, threads, &why);
    env->ReleaseStringUTFChars(path, chars);
    if (!recognizer) env->SetObjectArrayElement(error, 0, utf(env, why));
    return reinterpret_cast<jlong>(recognizer.release());
}

JNIEXPORT jstring JNICALL Java_com_avatartype_voice_VoiceEngine_nativeListen(JNIEnv *env, jclass, jlong handle, jshortArray samples,
                                                                            jint count, jfloatArray silence) {
    std::vector<jshort> sound(std::max(0, std::min(count, env->GetArrayLength(samples))));
    env->GetShortArrayRegion(samples, 0, static_cast<jsize>(sound.size()), sound.data());
    std::vector<float> values(sound.size());
    for (size_t i = 0; i < sound.size(); i++) values[i] = static_cast<float>(sound[i]) / 32768.0f;
    const Heard heard = reinterpret_cast<Recognizer *>(handle)->listen(values.data(), values.size());
    env->SetFloatArrayRegion(silence, 0, 1, &heard.silenceAtEnd);
    return heard.isCancelled ? nullptr : utf(env, heard.text);
}

JNIEXPORT void JNICALL Java_com_avatartype_voice_VoiceEngine_nativeClose(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Recognizer *>(handle);
}

}
