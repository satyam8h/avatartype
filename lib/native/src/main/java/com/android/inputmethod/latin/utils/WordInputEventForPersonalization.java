/*
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Modified by Avatartype (2026): reduced to the fields the native engine reads
 * (com_android_inputmethod_latin_BinaryDictionary.cpp). Field names and types must not change.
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

package com.android.inputmethod.latin.utils;

/**
 * One word the user typed, with the words before it, used to personalize a dictionary.
 */
public final class WordInputEventForPersonalization {
    public final int[] mTargetWord;
    public final int mPrevWordsCount;
    public final int[][] mPrevWordArray;
    public final boolean[] mIsPrevWordBeginningOfSentenceArray;
    // Whether the word is valid or not.
    public final boolean mIsValid;
    // Timestamp in seconds.
    public final int mTimestamp;

    public WordInputEventForPersonalization(final int[] targetWord, final int[][] prevWordArray,
            final boolean[] isPrevWordBeginningOfSentenceArray, final boolean isValid,
            final int timestamp) {
        mTargetWord = targetWord;
        mPrevWordsCount = prevWordArray.length;
        mPrevWordArray = prevWordArray;
        mIsPrevWordBeginningOfSentenceArray = isPrevWordBeginningOfSentenceArray;
        mIsValid = isValid;
        mTimestamp = timestamp;
    }
}
