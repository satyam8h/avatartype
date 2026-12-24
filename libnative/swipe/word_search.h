/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#ifndef AVATARTYPE_SWIPE_WORD_SEARCH_H
#define AVATARTYPE_SWIPE_WORD_SEARCH_H

#include <cstdint>
#include <string>
#include <vector>

namespace avatartype {

constexpr int kLetters = 26;

/** A word that fits a swipe. */
struct Match {
    std::string word;
    /** How well the path fits the word: natural logarithm of its probability. */
    float fit;
    /** How common the word is, 0 to 255, as the dictionaries say it. */
    int strength;
    /** The dictionary it comes from. */
    int source;
};

/** Words as a tree of the letters a to z, so that words with the same beginning are looked at together. */
class WordTree {
 public:
    /**
     * @param letters what has to be swiped, a to z only: "dont" for "don't".
     */
    void add(const std::string &letters, const std::string &word, int strength, int source);
    /** Call once after the last word. */
    void finish();
    size_t size() const { return mWords.size(); }

 private:
    friend class WordSearch;

    struct Word {
        std::string letters;
        uint32_t textStart;
        uint8_t textLength, strength, source;
    };
    struct Node {
        uint32_t firstChild, firstWord;
        uint16_t wordCount;
        uint8_t childCount, letter, depth;
        /** The strongest word from here on. */
        uint8_t strongest;
    };

    std::vector<Word> mWords;
    std::string mText;
    std::vector<Node> mNodes;
};

/** Finds the words that fit what the encoder saw. Not for use from two threads at once. */
class WordSearch {
 public:
    /** How much one point of strength is worth against the fit of the path. */
    static float sStrengthWeight;
    /** The same for every letter: without it short words win, because fewer letters have to fit. */
    static float sLetterWeight;
    /** Taken off when a double letter is swiped without a sign of it ("helo" for "hello"). */
    static float sMissedDouble;
    /** Number of word beginnings that are followed up at the same time. */
    static int sWidth;

    /**
     * @param chances for each step the logarithm of the probability of every key, then of "no key".
     * @param keyOfLetter the key for each letter from a to z, or -1.
     */
    void find(const WordTree &tree, const float *chances, int steps, int keyCount, const int *keyOfLetter,
            size_t maxCount, std::vector<Match> *out);

 private:
    /** Probabilities of all ways to get to a node, by whether the last step was a pause or its letter. */
    struct State {
        uint32_t node;
        float pause, letter;
    };

    State &stateOf(uint32_t node);

    std::vector<State> mNow, mNext;
    std::vector<uint32_t> mPlace;
};

}  // namespace avatartype

#endif  // AVATARTYPE_SWIPE_WORD_SEARCH_H
