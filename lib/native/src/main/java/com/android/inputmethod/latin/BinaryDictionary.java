/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Modified by Avatartype (2026): reduced to the native-method declarations (unchanged, they
 * must match the native method table) plus a small synchronized API for opening a read-only
 * dictionary, getting suggestions/predictions and looking up words. No Android framework
 * dependencies.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.inputmethod.latin;

import com.android.inputmethod.latin.utils.JniUtils;
import com.android.inputmethod.latin.utils.WordInputEventForPersonalization;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A dictionary file opened by the native LatinIME engine.
 */
public final class BinaryDictionary {
    // Must be equal to MAX_WORD_LENGTH in native/jni/src/defines.h
    public static final int MAX_WORD_LENGTH = 48;
    // Must be equal to MAX_RESULTS in native/jni/src/defines.h
    public static final int MAX_RESULTS = 18;
    // Must be equal to MAX_PREV_WORD_COUNT_FOR_N_GRAM in native/jni/src/defines.h
    public static final int MAX_PREV_WORD_COUNT_FOR_N_GRAM = 3;
    public static final int NOT_A_PROBABILITY = -1;
    public static final int NOT_A_CODE = -1;
    public static final int NOT_A_COORDINATE = -1;
    public static final float NOT_A_WEIGHT_OF_LANG_MODEL_VS_SPATIAL_MODEL = -1.0f;
    // The cutoff returned by native for auto-commit confidence.
    public static final int CONFIDENCE_TO_AUTO_COMMIT = 1000000;

    // Layout of the suggest options array (native suggest_options.h).
    static final int SUGGEST_OPTION_IS_GESTURE = 0;
    static final int SUGGEST_OPTION_USE_FULL_EDIT_DISTANCE = 1;
    static final int SUGGEST_OPTION_BLOCK_OFFENSIVE_WORDS = 2;
    static final int SUGGEST_OPTION_SPACE_AWARE_GESTURE_ENABLED = 3;
    static final int SUGGEST_OPTION_WEIGHT_FOR_LOCALE_IN_THOUSANDS = 4;
    static final int SUGGEST_OPTIONS_SIZE = 5;

    // Suggestion kinds (AOSP SuggestedWords.SuggestedWordInfo).
    public static final int KIND_MASK_KIND = 0xFF;
    public static final int KIND_TYPED = 0;
    public static final int KIND_CORRECTION = 1;
    public static final int KIND_COMPLETION = 2;
    public static final int KIND_WHITELIST = 3;
    public static final int KIND_BLACKLIST = 4;
    public static final int KIND_HARDCODED = 5;
    public static final int KIND_APP_DEFINED = 6;
    public static final int KIND_SHORTCUT = 7;
    public static final int KIND_PREDICTION = 8;
    public static final int KIND_RESUMED = 9;
    public static final int KIND_OOV_CORRECTION = 10;
    public static final int KIND_FLAG_POSSIBLY_OFFENSIVE = 0x80000000;
    public static final int KIND_FLAG_EXACT_MATCH = 0x40000000;
    public static final int KIND_FLAG_EXACT_MATCH_WITH_INTENTIONAL_OMISSION = 0x20000000;
    public static final int KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION = 0x10000000;

    static {
        JniUtils.loadNativeLibrary();
    }

    // The signatures below must match the native method table registered in
    // libnative/latinime/com_android_inputmethod_latin_BinaryDictionary.cpp. JNI_OnLoad fails
    // (and the library doesn't load) if any of them is missing or different.
    private static native long openNative(String sourceDir, long dictOffset, long dictSize,
            boolean isUpdatable);
    private static native long createOnMemoryNative(long formatVersion,
            String locale, String[] attributeKeyStringArray, String[] attributeValueStringArray);
    private static native void getHeaderInfoNative(long dict, int[] outHeaderSize,
            int[] outFormatVersion, ArrayList<int[]> outAttributeKeys,
            ArrayList<int[]> outAttributeValues);
    private static native boolean flushNative(long dict, String filePath);
    private static native boolean needsToRunGCNative(long dict, boolean mindsBlockByGC);
    private static native boolean flushWithGCNative(long dict, String filePath);
    private static native void closeNative(long dict);
    private static native int getFormatVersionNative(long dict);
    private static native int getProbabilityNative(long dict, int[] word);
    private static native int getMaxProbabilityOfExactMatchesNative(long dict, int[] word);
    private static native int getNgramProbabilityNative(long dict, int[][] prevWordCodePointArrays,
            boolean[] isBeginningOfSentenceArray, int[] word);
    private static native void getWordPropertyNative(long dict, int[] word,
            boolean isBeginningOfSentence, int[] outCodePoints, boolean[] outFlags,
            int[] outProbabilityInfo, ArrayList<int[][]> outNgramPrevWordsArray,
            ArrayList<boolean[]> outNgramPrevWordIsBeginningOfSentenceArray,
            ArrayList<int[]> outNgramTargets, ArrayList<int[]> outNgramProbabilityInfo,
            ArrayList<int[]> outShortcutTargets, ArrayList<Integer> outShortcutProbabilities);
    private static native int getNextWordNative(long dict, int token, int[] outCodePoints,
            boolean[] outIsBeginningOfSentence);
    private static native void getSuggestionsNative(long dict, long proximityInfo,
            long traverseSession, int[] xCoordinates, int[] yCoordinates, int[] times,
            int[] pointerIds, int[] inputCodePoints, int inputSize, int[] suggestOptions,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray,
            int prevWordCount, int[] outputSuggestionCount, int[] outputCodePoints,
            int[] outputScores, int[] outputIndices, int[] outputTypes,
            int[] outputAutoCommitFirstWordConfidence,
            float[] inOutWeightOfLangModelVsSpatialModel);
    private static native boolean addUnigramEntryNative(long dict, int[] word, int probability,
            int[] shortcutTarget, int shortcutProbability, boolean isBeginningOfSentence,
            boolean isNotAWord, boolean isPossiblyOffensive, int timestamp);
    private static native boolean removeUnigramEntryNative(long dict, int[] word);
    private static native boolean addNgramEntryNative(long dict,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray,
            int[] word, int probability, int timestamp);
    private static native boolean removeNgramEntryNative(long dict,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray, int[] word);
    private static native boolean updateEntriesForWordWithNgramContextNative(long dict,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray,
            int[] word, boolean isValidWord, int count, int timestamp);
    private static native int updateEntriesForInputEventsNative(long dict,
            WordInputEventForPersonalization[] inputEvents, int startIndex);
    private static native String getPropertyNative(long dict, String query);
    private static native boolean isCorruptedNative(long dict);
    private static native boolean migrateNative(long dict, String dictFilePath,
            long newFormatVersion);

    /** One result from the engine. */
    public static final class Result {
        public final String word;
        public final int score;
        /** Kind and flags, see the KIND_* constants. */
        public final int kindAndFlags;

        public Result(final String word, final int score, final int kindAndFlags) {
            this.word = word;
            this.score = score;
            this.kindAndFlags = kindAndFlags;
        }

        public int getKind() {
            return kindAndFlags & KIND_MASK_KIND;
        }

        public boolean hasFlag(final int flag) {
            return (kindAndFlags & flag) != 0;
        }

        @Override
        public String toString() {
            return word + "(" + score + ", kind=" + getKind() + ")";
        }
    }

    /** Results of one getSuggestions() call. */
    public static final class Results {
        public final List<Result> results;
        /** Engine confidence that the first result should be auto-committed. */
        public final int autoCommitFirstWordConfidence;

        Results(final List<Result> results, final int autoCommitFirstWordConfidence) {
            this.results = results;
            this.autoCommitFirstWordConfidence = autoCommitFirstWordConfidence;
        }
    }

    private long mNativeDict;
    private final String mLocale;
    private final DicTraverseSession mSession;

    private BinaryDictionary(final long nativeDict, final String locale, final long dictSize) {
        mNativeDict = nativeDict;
        mLocale = locale;
        mSession = new DicTraverseSession(locale, nativeDict, dictSize);
    }

    /**
     * Opens a read-only dictionary file. Returns null if the native library isn't available
     * or the file can't be opened.
     */
    public static BinaryDictionary open(final String path, final long offset, final long length,
            final String locale) {
        if (!JniUtils.loadNativeLibrary()) {
            return null;
        }
        final long nativeDict = openNative(path, offset, length, false /* isUpdatable */);
        if (nativeDict == 0) {
            return null;
        }
        return new BinaryDictionary(nativeDict, locale, length);
    }

    /**
     * A dictionary that lives only in memory and can be extended with {@link #addWord}. Returns null if the engine
     * can't make one.
     */
    public static BinaryDictionary createInMemory(final String locale) {
        if (!JniUtils.loadNativeLibrary()) {
            return null;
        }
        final long nativeDict = createOnMemoryNative(403 /* FormatUtils::VERSION_403 */, locale,
                new String[] {"dictionary", "locale", "version"},
                new String[] {"user", locale, "1"});
        return nativeDict == 0 ? null : new BinaryDictionary(nativeDict, locale, 0);
    }

    /** Adds a word or changes its strength (0 to 255). Only for dictionaries from {@link #createInMemory}. */
    public synchronized boolean addWord(final String word, final int probability, final boolean isPossiblyOffensive) {
        final int[] codePoints = word.codePoints().toArray();
        return isValid() && codePoints.length > 0 && codePoints.length < MAX_WORD_LENGTH
                && addUnigramEntryNative(mNativeDict, codePoints, probability, null, 0, false, false,
                        isPossiblyOffensive, 0);
    }

    /** Whether the dictionary marks this word as possibly offensive. */
    public synchronized boolean isPossiblyOffensive(final String word) {
        if (getProbability(word) == NOT_A_PROBABILITY) {
            return false;
        }
        final boolean[] flags = new boolean[5];
        getWordPropertyNative(mNativeDict, word.codePoints().toArray(), false, new int[MAX_WORD_LENGTH], flags,
                new int[4], new ArrayList<int[][]>(), new ArrayList<boolean[]>(), new ArrayList<int[]>(),
                new ArrayList<int[]>(), new ArrayList<int[]>(), new ArrayList<Integer>());
        return flags[1];
    }

    public synchronized boolean isValid() {
        return mNativeDict != 0;
    }

    /** The native dictionary, for other native code. 0 when closed. */
    public synchronized long getNativeDictionary() {
        return mNativeDict;
    }

    public String getLocale() {
        return mLocale;
    }

    public synchronized void close() {
        mSession.close();
        if (mNativeDict != 0) {
            closeNative(mNativeDict);
            mNativeDict = 0;
        }
    }

    public synchronized int getFormatVersion() {
        return isValid() ? getFormatVersionNative(mNativeDict) : -1;
    }

    /** Unigram probability of the word, or NOT_A_PROBABILITY if it isn't a known word. */
    public synchronized int getProbability(final String word) {
        if (!isValid() || word == null || word.isEmpty()) {
            return NOT_A_PROBABILITY;
        }
        final int[] codePoints = word.codePoints().toArray();
        if (codePoints.length > MAX_WORD_LENGTH) {
            return NOT_A_PROBABILITY;
        }
        return getProbabilityNative(mNativeDict, codePoints);
    }

    /** Highest probability among dictionary words that match this word ignoring case/accents. */
    public synchronized int getMaxProbabilityOfExactMatches(final String word) {
        if (!isValid() || word == null || word.isEmpty()) {
            return NOT_A_PROBABILITY;
        }
        final int[] codePoints = word.codePoints().toArray();
        if (codePoints.length > MAX_WORD_LENGTH) {
            return NOT_A_PROBABILITY;
        }
        return getMaxProbabilityOfExactMatchesNative(mNativeDict, codePoints);
    }

    /**
     * Suggestions for the typed code points, or next-word predictions when inputSize is 0.
     *
     * @param inputCodePoints typed code points (inputSize of them are used)
     * @param xCoordinates    key-press x positions in the proximity info's pixels, or
     *                        NOT_A_COORDINATE
     * @param yCoordinates    key-press y positions, or NOT_A_COORDINATE
     * @param prevWords       previous words, most recent first (at most
     *                        MAX_PREV_WORD_COUNT_FOR_N_GRAM); an empty word marks the
     *                        beginning of a sentence
     */
    public synchronized Results getSuggestions(final int[] inputCodePoints,
            final int[] xCoordinates, final int[] yCoordinates, final int inputSize,
            final long proximityInfo, final String[] prevWords, final boolean blockOffensive,
            final boolean useFullEditDistance) {
        if (!isValid() || inputSize > MAX_WORD_LENGTH || inputSize < 0) {
            return new Results(new ArrayList<Result>(), 0);
        }
        final DicTraverseSession session = mSession;
        Arrays.fill(session.mInputCodePoints, NOT_A_CODE);
        Arrays.fill(session.mXCoordinates, NOT_A_COORDINATE);
        Arrays.fill(session.mYCoordinates, NOT_A_COORDINATE);
        Arrays.fill(session.mTimes, 0);
        Arrays.fill(session.mPointerIds, 0);
        for (int i = 0; i < inputSize; i++) {
            session.mInputCodePoints[i] = inputCodePoints[i];
            session.mXCoordinates[i] = xCoordinates != null ? xCoordinates[i] : NOT_A_COORDINATE;
            session.mYCoordinates[i] = yCoordinates != null ? yCoordinates[i] : NOT_A_COORDINATE;
        }

        // Previous words for n-gram context (AOSP NgramContext#outputToArray).
        final int prevWordCount = prevWords == null ? 0
                : Math.min(prevWords.length, MAX_PREV_WORD_COUNT_FOR_N_GRAM);
        for (int i = 0; i < MAX_PREV_WORD_COUNT_FOR_N_GRAM; i++) {
            if (i < prevWordCount && prevWords[i] != null) {
                session.mPrevWordCodePointArrays[i] = prevWords[i].codePoints().toArray();
                session.mIsBeginningOfSentenceArray[i] = prevWords[i].isEmpty();
            } else {
                session.mPrevWordCodePointArrays[i] = new int[0];
                session.mIsBeginningOfSentenceArray[i] = false;
            }
        }

        final int[] options = session.mSuggestOptions;
        Arrays.fill(options, 0);
        options[SUGGEST_OPTION_USE_FULL_EDIT_DISTANCE] = useFullEditDistance ? 1 : 0;
        options[SUGGEST_OPTION_BLOCK_OFFENSIVE_WORDS] = blockOffensive ? 1 : 0;
        options[SUGGEST_OPTION_WEIGHT_FOR_LOCALE_IN_THOUSANDS] = 1000;
        session.mInputOutputWeightOfLangModelVsSpatialModel[0] =
                NOT_A_WEIGHT_OF_LANG_MODEL_VS_SPATIAL_MODEL;

        getSuggestionsNative(mNativeDict, proximityInfo, session.getSession(),
                session.mXCoordinates, session.mYCoordinates, session.mTimes,
                session.mPointerIds, session.mInputCodePoints, inputSize, options,
                session.mPrevWordCodePointArrays, session.mIsBeginningOfSentenceArray,
                prevWordCount, session.mOutputSuggestionCount, session.mOutputCodePoints,
                session.mOutputScores, session.mSpaceIndices, session.mOutputTypes,
                session.mOutputAutoCommitFirstWordConfidence,
                session.mInputOutputWeightOfLangModelVsSpatialModel);

        final int count = Math.min(session.mOutputSuggestionCount[0], MAX_RESULTS);
        final ArrayList<Result> results = new ArrayList<>(count);
        for (int j = 0; j < count; ++j) {
            final int start = j * MAX_WORD_LENGTH;
            int len = 0;
            while (len < MAX_WORD_LENGTH && session.mOutputCodePoints[start + len] != 0) {
                ++len;
            }
            if (len > 0) {
                results.add(new Result(new String(session.mOutputCodePoints, start, len),
                        session.mOutputScores[j], session.mOutputTypes[j]));
            }
        }
        // The native side writes results from the lowest to the highest score (it pops a
        // min-heap), and its auto-commit confidence belongs to the highest one. Best first:
        results.sort((a, b) -> Integer.compare(b.score, a.score));
        return new Results(results, session.mOutputAutoCommitFirstWordConfidence[0]);
    }
}
