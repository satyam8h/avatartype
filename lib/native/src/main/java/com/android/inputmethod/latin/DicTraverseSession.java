/*
 * Copyright (C) 2012 The Android Open Source Project
 *
 * Modified by Avatartype (2026): no Android framework dependencies; buffers sized from
 * BinaryDictionary constants; explicit close() instead of finalize().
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

/**
 * Native traversal state and the input/output buffers for one dictionary. Not thread-safe:
 * the owning {@link BinaryDictionary} serializes access.
 */
public final class DicTraverseSession {
    static {
        JniUtils.loadNativeLibrary();
    }

    public final int[] mInputCodePoints = new int[BinaryDictionary.MAX_WORD_LENGTH];
    public final int[] mXCoordinates = new int[BinaryDictionary.MAX_WORD_LENGTH];
    public final int[] mYCoordinates = new int[BinaryDictionary.MAX_WORD_LENGTH];
    public final int[] mTimes = new int[BinaryDictionary.MAX_WORD_LENGTH];
    public final int[] mPointerIds = new int[BinaryDictionary.MAX_WORD_LENGTH];
    public final int[][] mPrevWordCodePointArrays =
            new int[BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM][];
    public final boolean[] mIsBeginningOfSentenceArray =
            new boolean[BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM];
    public final int[] mOutputSuggestionCount = new int[1];
    public final int[] mOutputCodePoints =
            new int[BinaryDictionary.MAX_WORD_LENGTH * BinaryDictionary.MAX_RESULTS];
    public final int[] mSpaceIndices = new int[BinaryDictionary.MAX_RESULTS];
    public final int[] mOutputScores = new int[BinaryDictionary.MAX_RESULTS];
    public final int[] mOutputTypes = new int[BinaryDictionary.MAX_RESULTS];
    // Only one result is ever used
    public final int[] mOutputAutoCommitFirstWordConfidence = new int[1];
    public final float[] mInputOutputWeightOfLangModelVsSpatialModel = new float[1];
    public final int[] mSuggestOptions = new int[BinaryDictionary.SUGGEST_OPTIONS_SIZE];

    // The signatures below must match the native method table registered in
    // libnative/latinime/com_android_inputmethod_latin_DicTraverseSession.cpp.
    private static native long setDicTraverseSessionNative(String locale, long dictSize);
    private static native void initDicTraverseSessionNative(long nativeDicTraverseSession,
            long dictionary, int[] previousWord, int previousWordLength);
    private static native void releaseDicTraverseSessionNative(long nativeDicTraverseSession);

    private long mNativeDicTraverseSession;

    public DicTraverseSession(final String locale, final long dictionary, final long dictSize) {
        mNativeDicTraverseSession = setDicTraverseSessionNative(locale != null ? locale : "",
                dictSize);
        initDicTraverseSessionNative(mNativeDicTraverseSession, dictionary, null, 0);
    }

    public long getSession() {
        return mNativeDicTraverseSession;
    }

    public void close() {
        if (mNativeDicTraverseSession != 0) {
            releaseDicTraverseSessionNative(mNativeDicTraverseSession);
            mNativeDicTraverseSession = 0;
        }
    }
}
