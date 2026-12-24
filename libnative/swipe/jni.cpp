/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

// Connects com.avatartype.latinime.SwipeDecoder with the encoder and the word search.

#include <jni.h>

#include <memory>
#include <string>
#include <vector>

#include "dictionary/interface/dictionary_structure_with_buffer_policy.h"
#include "dictionary/property/word_attributes.h"
#include "encoder.h"
#include "suggest/core/dicnode/dic_node.h"
#include "suggest/core/dicnode/dic_node_utils.h"
#include "suggest/core/dicnode/dic_node_vector.h"
#include "suggest/core/dictionary/dictionary.h"
#include "utils/char_utils.h"
#include "utils/int_array_view.h"
#include "word_search.h"

using namespace avatartype;

namespace {

struct Decoder {
    Encoder encoder;
    WordSearch search;
    /** The dictionaries, and apart from them the few words the user taught the keyboard: those change often. */
    WordTree words, learned;
};

Decoder *decoderOf(const jlong handle) { return reinterpret_cast<Decoder *>(handle); }

/** Puts a word into the tree. Leaves it out if it has something that can't be swiped, like a digit. */
void addWord(WordTree *tree, const int *codePoints, const int count, const int strength, const int source) {
    std::string letters, word;
    for (int i = 0; i < count; ++i) {
        const int c = codePoints[i];
        const int base = latinime::CharUtils::toBaseLowerCase(c);
        if (base >= 'a' && base <= 'z') {
            letters += static_cast<char>(base);
        } else if (c != '\'' && c != '-') {
            return;
        }
        if (c < 0x80) {
            word += static_cast<char>(c);
        } else if (c < 0x800) {
            word += static_cast<char>(0xc0 | c >> 6);
            word += static_cast<char>(0x80 | (c & 0x3f));
        } else {
            return;
        }
    }
    // Single letters are typed, not swiped.
    if (letters.size() >= 2) tree->add(letters, word, strength, source);
}

/**
 * Adds all words of a dictionary by walking through it once. Asking for one word after the other
 * (getNextWordAndNextToken) starts at the first letter again for each of them, which takes many times longer.
 */
void addWordsBelow(WordTree *tree, const latinime::DictionaryStructureWithBufferPolicy *policy, latinime::DicNode *node,
        const int source) {
    if (node->isLeavingNode() && node->getWordId() != NOT_A_WORD_ID) {
        const int *codePoints = node->getOutputWordBuf();
        const auto word = policy->getWordAttributesInContext(latinime::WordIdArrayView(), node->getWordId(), nullptr);
        if (codePoints[0] != CODE_POINT_BEGINNING_OF_SENTENCE && !word.isNotAWord() && !word.isBlacklisted()) {
            addWord(tree, codePoints, node->getNodeCodePointCount(), word.getProbability(), source);
        }
    }
    latinime::DicNodeVector children(4);
    latinime::DicNodeUtils::getAllChildDicNodes(node, policy, &children);
    const int count = children.getSizeAndLock();
    for (int i = 0; i < count; ++i) {
        addWordsBelow(tree, policy, children[i], source);
    }
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_avatartype_latinime_SwipeDecoder_createNative(JNIEnv *env, jclass, jbyteArray model) {
    auto decoder = std::make_unique<Decoder>();
    std::vector<unsigned char> data(env->GetArrayLength(model));
    env->GetByteArrayRegion(model, 0, static_cast<jsize>(data.size()), reinterpret_cast<jbyte *>(data.data()));
    if (!decoder->encoder.load(data.data(), data.size())) return 0;
    return reinterpret_cast<jlong>(decoder.release());
}

JNIEXPORT void JNICALL Java_com_avatartype_latinime_SwipeDecoder_closeNative(JNIEnv *, jclass, jlong handle) {
    delete decoderOf(handle);
}

JNIEXPORT void JNICALL Java_com_avatartype_latinime_SwipeDecoder_addDictionaryNative(JNIEnv *, jclass, jlong handle,
        jlong dictionaryHandle, jint source) {
    const auto *policy = reinterpret_cast<latinime::Dictionary *>(dictionaryHandle)->getDictionaryStructurePolicy();
    latinime::DicNode root;
    root.initAsRoot(policy->getRootPosition(), latinime::WordIdArrayView());
    addWordsBelow(&decoderOf(handle)->words, policy, &root, source);
}

JNIEXPORT jint JNICALL Java_com_avatartype_latinime_SwipeDecoder_finishNative(JNIEnv *, jclass, jlong handle) {
    decoderOf(handle)->words.finish();
    return static_cast<jint>(decoderOf(handle)->words.size());
}

JNIEXPORT void JNICALL Java_com_avatartype_latinime_SwipeDecoder_setLearnedNative(JNIEnv *env, jclass, jlong handle,
        jobjectArray words, jintArray strengths, jint source) {
    WordTree tree;
    const jsize count = env->GetArrayLength(words);
    std::vector<jint> strengthOf(count);
    env->GetIntArrayRegion(strengths, 0, count, strengthOf.data());
    for (jsize i = 0; i < count; ++i) {
        auto word = static_cast<jstring>(env->GetObjectArrayElement(words, i));
        const jsize length = env->GetStringLength(word);
        std::vector<jchar> chars(length);
        env->GetStringRegion(word, 0, length, chars.data());
        env->DeleteLocalRef(word);
        const std::vector<int> codePoints(chars.begin(), chars.end());
        addWord(&tree, codePoints.data(), length, strengthOf[i], source);
    }
    tree.finish();
    decoderOf(handle)->learned = std::move(tree);
}

JNIEXPORT jobjectArray JNICALL Java_com_avatartype_latinime_SwipeDecoder_decodeNative(JNIEnv *env, jclass, jlong handle,
        jfloatArray pathX, jfloatArray pathY, jfloatArray pathTimes, jint pathCount, jfloatArray keysX, jfloatArray keysY,
        jint maxCount, jfloatArray outFits, jintArray outStrengths, jintArray outSources) {
    Decoder *decoder = decoderOf(handle);
    std::vector<float> x(pathCount), y(pathCount), t(pathCount);
    env->GetFloatArrayRegion(pathX, 0, pathCount, x.data());
    env->GetFloatArrayRegion(pathY, 0, pathCount, y.data());
    env->GetFloatArrayRegion(pathTimes, 0, pathCount, t.data());
    float allX[kLetters], allY[kLetters], keyX[kLetters], keyY[kLetters];
    env->GetFloatArrayRegion(keysX, 0, kLetters, allX);
    env->GetFloatArrayRegion(keysY, 0, kLetters, allY);
    int keyOfLetter[kLetters];
    int keyCount = 0;
    for (int i = 0; i < kLetters; ++i) {
        // Below 0: the layout has no such key.
        keyOfLetter[i] = allX[i] < 0 ? -1 : keyCount;
        if (allX[i] < 0) continue;
        keyX[keyCount] = allX[i];
        keyY[keyCount++] = allY[i];
    }
    std::vector<Match> matches;
    if (pathCount > 0 && keyCount > 0) {
        float evenX[Encoder::kPoints], evenY[Encoder::kPoints];
        float chances[Encoder::kSteps * (kLetters + 1)];
        Encoder::resample(x.data(), y.data(), t.data(), pathCount, evenX, evenY);
        decoder->encoder.run(evenX, evenY, keyX, keyY, keyCount, chances);
        decoder->search.find(decoder->words, chances, Encoder::kSteps, keyCount, keyOfLetter, maxCount, &matches);
        decoder->search.find(decoder->learned, chances, Encoder::kSteps, keyCount, keyOfLetter, maxCount, &matches);
    }
    const auto count = static_cast<jsize>(matches.size());
    jobjectArray result = env->NewObjectArray(count, env->FindClass("java/lang/String"), nullptr);
    if (!result) return nullptr;
    for (jsize i = 0; i < count; ++i) {
        const Match &match = matches[i];
        jstring word = env->NewStringUTF(match.word.c_str());
        env->SetObjectArrayElement(result, i, word);
        env->DeleteLocalRef(word);
        const jint strength = match.strength, source = match.source;
        env->SetFloatArrayRegion(outFits, i, 1, &match.fit);
        env->SetIntArrayRegion(outStrengths, i, 1, &strength);
        env->SetIntArrayRegion(outSources, i, 1, &source);
    }
    return result;
}

}  // extern "C"
