/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import com.android.inputmethod.latin.BinaryDictionary;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the path of a finger over the letters into words that fit it. Knows nothing about the text around it:
 * {@link SuggestionEngine#swipe} adds that. Not thread-safe; the engine's lock protects it.
 */
final class SwipeDecoder {
    /** A word that fits the path. */
    static final class Match {
        final String word;
        /** Natural logarithm of the probability that this path means this word. */
        final float fit;
        /** How common the word is, 0 to 255. */
        final int strength;
        /** Which dictionary it is from, as given to {@link #addDictionary}. */
        final int source;

        Match(final String word, final float fit, final int strength, final int source) {
            this.word = word;
            this.fit = fit;
            this.strength = strength;
            this.source = source;
        }
    }

    private long mHandle;

    private SwipeDecoder(final long handle) {
        mHandle = handle;
    }

    /** Returns null if this isn't a model file. The native library has to be loaded already. */
    static SwipeDecoder create(final byte[] model) {
        final long handle = createNative(model);
        return handle == 0 ? null : new SwipeDecoder(handle);
    }

    void addDictionary(final BinaryDictionary dictionary, final int source) {
        if (dictionary != null && dictionary.isValid()) {
            addDictionaryNative(mHandle, dictionary.getNativeDictionary(), source);
        }
    }

    /** Call after the last dictionary. Returns the number of words that can be swiped. */
    int finish() {
        return finishNative(mHandle);
    }

    /** Replaces the words learned from the user. */
    void setLearned(final List<String> words, final List<Integer> strengths, final int source) {
        final int[] values = new int[strengths.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = strengths.get(i);
        }
        setLearnedNative(mHandle, words.toArray(new String[0]), values, source);
    }

    /** At most [maxCount] words from the dictionaries and as many from the learned ones, in no particular order. */
    List<Match> decode(final SwipePath path, final int maxCount) {
        final float[] fits = new float[2 * maxCount];
        final int[] strengths = new int[2 * maxCount];
        final int[] sources = new int[2 * maxCount];
        final String[] words = decodeNative(mHandle, path.x, path.y, path.times, path.x.length, path.keysX, path.keysY,
                maxCount, fits, strengths, sources);
        final List<Match> matches = new ArrayList<>();
        for (int i = 0; words != null && i < words.length; i++) {
            matches.add(new Match(words[i], fits[i], strengths[i], sources[i]));
        }
        return matches;
    }

    void close() {
        if (mHandle != 0) {
            closeNative(mHandle);
            mHandle = 0;
        }
    }

    private static native long createNative(byte[] model);
    private static native void closeNative(long handle);
    private static native void addDictionaryNative(long handle, long dictionary, int source);
    private static native int finishNative(long handle);
    private static native void setLearnedNative(long handle, String[] words, int[] strengths, int source);
    private static native String[] decodeNative(long handle, float[] x, float[] y, float[] times, int count, float[] keysX,
            float[] keysY, int maxCount, float[] outFits, int[] outStrengths, int[] outSources);
}
