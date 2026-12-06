/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Modified by Avatartype (2026): reduced to the native methods the engine registers plus
 * thin wrappers; no Android framework dependencies.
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

public final class BinaryDictionaryUtils {
    static {
        JniUtils.loadNativeLibrary();
    }

    private BinaryDictionaryUtils() {
        // This utility class is not publicly instantiable.
    }

    // The signatures below must match the native method table registered in
    // libnative/latinime/com_android_inputmethod_latin_BinaryDictionaryUtils.cpp.
    private static native boolean createEmptyDictFileNative(String filePath, long dictVersion,
            String locale, String[] attributeKeyStringArray, String[] attributeValueStringArray);
    private static native float calcNormalizedScoreNative(int[] before, int[] after, int score);
    private static native int setCurrentTimeForTestNative(int currentTime);

    /**
     * Normalized score of a suggestion, as used by AOSP to decide whether a correction is
     * confident enough to auto-correct.
     */
    public static float calcNormalizedScore(final String before, final String after,
            final int score) {
        return calcNormalizedScoreNative(toCodePoints(before), toCodePoints(after), score);
    }

    public static boolean createEmptyDictFile(final String filePath, final long dictVersion,
            final String locale, final String[] keys, final String[] values) {
        return createEmptyDictFileNative(filePath, dictVersion, locale, keys, values);
    }

    static int[] toCodePoints(final String s) {
        return s.codePoints().toArray();
    }
}
