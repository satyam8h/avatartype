/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#include "word_search.h"

#include <algorithm>
#include <cmath>
#include <functional>

namespace avatartype {

float WordSearch::sStrengthWeight = 0.08f;
float WordSearch::sLetterWeight = 2.4f;
float WordSearch::sMissedDouble = 1.2f;
int WordSearch::sWidth = 200;

namespace {
constexpr uint32_t kNowhere = 0xffffffff;
}

void WordTree::add(const std::string &letters, const std::string &word, const int strength, const int source) {
    if (letters.empty() || word.size() > 255) return;
    mWords.push_back({letters, static_cast<uint32_t>(mText.size()), static_cast<uint8_t>(word.size()),
            static_cast<uint8_t>(std::clamp(strength, 0, 255)), static_cast<uint8_t>(source)});
    mText += word;
}

void WordTree::finish() {
    std::stable_sort(mWords.begin(), mWords.end(),
            [](const Word &a, const Word &b) { return a.letters < b.letters; });
    struct Range { uint32_t from, to; };
    std::vector<Range> ranges;
    mNodes.clear();
    mNodes.push_back({0, 0, 0, 0, 0, 0, 0});
    ranges.push_back({0, static_cast<uint32_t>(mWords.size())});
    size_t depthEnd = 1;
    size_t depth = 0;
    // The nodes of one depth are followed by those of the next, so all children of a node are neighbours.
    for (size_t i = 0; i < mNodes.size(); ++i) {
        if (i == depthEnd) {
            ++depth;
            depthEnd = mNodes.size();
        }
        uint32_t at = ranges[i].from;
        const uint32_t to = ranges[i].to;
        mNodes[i].firstWord = at;
        while (at < to && mWords[at].letters.size() == depth) ++at;
        mNodes[i].wordCount = static_cast<uint16_t>(at - ranges[i].from);
        mNodes[i].firstChild = static_cast<uint32_t>(mNodes.size());
        while (at < to) {
            const char letter = mWords[at].letters[depth];
            const uint32_t from = at;
            while (at < to && mWords[at].letters[depth] == letter) ++at;
            mNodes.push_back({0, 0, 0, 0, static_cast<uint8_t>(letter - 'a'),
                    static_cast<uint8_t>(depth + 1), 0});
            ranges.push_back({from, at});
            ++mNodes[i].childCount;
        }
    }
    for (size_t i = mNodes.size(); i-- > 0;) {
        Node &node = mNodes[i];
        for (uint32_t w = 0; w < node.wordCount; ++w) {
            node.strongest = std::max(node.strongest, mWords[node.firstWord + w].strength);
        }
        for (uint32_t c = 0; c < node.childCount; ++c) {
            node.strongest = std::max(node.strongest, mNodes[node.firstChild + c].strongest);
        }
    }
    // The tree knows the letters now.
    for (Word &word : mWords) std::string().swap(word.letters);
    mNodes.shrink_to_fit();
    mWords.shrink_to_fit();
    mText.shrink_to_fit();
}

WordSearch::State &WordSearch::stateOf(const uint32_t node) {
    uint32_t &place = mPlace[node];
    if (place == kNowhere) {
        place = static_cast<uint32_t>(mNext.size());
        mNext.push_back({node, 0, 0});
    }
    return mNext[place];
}

void WordSearch::find(const WordTree &tree, const float *chances, const int steps, const int keyCount,
        const int *keyOfLetter, const size_t maxCount, std::vector<Match> *out) {
    if (tree.mWords.empty()) return;
    if (mPlace.size() < tree.mNodes.size()) mPlace.assign(tree.mNodes.size(), kNowhere);
    const float missedDouble = std::exp(-sMissedDouble);
    // Probabilities get tiny, so they are kept relative to the best one; its logarithm is added up here.
    double scale = 0;
    mNow.clear();
    mNow.push_back({0, 1, 0});
    std::vector<std::pair<float, uint32_t>> order;
    for (int step = 0; step < steps; ++step) {
        const float *row = chances + step * (keyCount + 1);
        const float noKey = std::exp(row[keyCount]);
        float key[kLetters];
        for (int i = 0; i < kLetters; ++i) key[i] = keyOfLetter[i] < 0 ? 0 : std::exp(row[keyOfLetter[i]]);
        mNext.clear();
        for (const State &state : mNow) {
            const WordTree::Node &node = tree.mNodes[state.node];
            const float both = state.pause + state.letter;
            State &same = stateOf(state.node);
            same.pause += both * noKey;
            if (state.node != 0) same.letter += state.letter * key[node.letter];
            for (uint32_t c = node.firstChild; c < node.firstChild + node.childCount; ++c) {
                const uint8_t letter = tree.mNodes[c].letter;
                // Twice the same letter needs a pause between them, or costs something.
                const bool isDouble = state.node != 0 && letter == node.letter;
                const float gain = (isDouble ? state.pause + state.letter * missedDouble : both) * key[letter];
                if (gain > 0) stateOf(c).letter += gain;
            }
        }
        for (const State &state : mNext) mPlace[state.node] = kNowhere;
        float best = 0;
        for (const State &state : mNext) best = std::max(best, state.pause + state.letter);
        if (best <= 0) return;
        order.clear();
        for (uint32_t i = 0; i < mNext.size(); ++i) {
            const float total = (mNext[i].pause + mNext[i].letter) / best;
            if (total < 1e-12f) continue;
            const WordTree::Node &node = tree.mNodes[mNext[i].node];
            order.emplace_back(std::log(total) + sStrengthWeight * node.strongest, i);
        }
        if (order.size() > static_cast<size_t>(sWidth)) {
            std::nth_element(order.begin(), order.begin() + sWidth, order.end(), std::greater<>());
            order.resize(sWidth);
        }
        mNow.clear();
        for (const auto &entry : order) {
            State state = mNext[entry.second];
            state.pause /= best;
            state.letter /= best;
            mNow.push_back(state);
        }
        scale += std::log(best);
    }
    struct Found { float score, fit; uint32_t word; };
    std::vector<Found> found;
    for (const State &state : mNow) {
        const WordTree::Node &node = tree.mNodes[state.node];
        const float fit = static_cast<float>(scale + std::log(state.pause + state.letter));
        for (uint32_t w = node.firstWord; w < node.firstWord + node.wordCount; ++w) {
            found.push_back({fit + sStrengthWeight * tree.mWords[w].strength + sLetterWeight * node.depth, fit, w});
        }
    }
    const size_t count = std::min(maxCount, found.size());
    std::partial_sort(found.begin(), found.begin() + count, found.end(),
            [](const Found &a, const Found &b) { return a.score > b.score; });
    for (size_t i = 0; i < count; ++i) {
        const WordTree::Word &word = tree.mWords[found[i].word];
        out->push_back({tree.mText.substr(word.textStart, word.textLength), found[i].fit, word.strength, word.source});
    }
}

}  // namespace avatartype
