/*
 * Copyright (C) 2011 The Android Open Source Project
 *
 * Modified by Avatartype (2026): loads Avatartype's own build of the LatinIME engine and
 * never throws, so a missing or broken native library can't crash the keyboard.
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

public final class JniUtils {
    /** Name of the native library built from libnative/latinime (libavatartype_latinime.so). */
    public static final String JNI_LIB_NAME = "avatartype_latinime";

    private static volatile boolean sJniLibraryLoaded = false;
    private static volatile boolean sLoadAttempted = false;
    private static volatile Throwable sLoadError = null;

    private JniUtils() {
        // This utility class is not publicly instantiable.
    }

    /**
     * Loads the native engine once. Returns false (and remembers the error) instead of throwing
     * when the library can't be loaded, e.g. because JNI_OnLoad failed to register natives.
     */
    public static synchronized boolean loadNativeLibrary() {
        if (sLoadAttempted) {
            return sJniLibraryLoaded;
        }
        sLoadAttempted = true;
        try {
            System.loadLibrary(JNI_LIB_NAME);
            sJniLibraryLoaded = true;
        } catch (Throwable t) {
            sLoadError = t;
            sJniLibraryLoaded = false;
        }
        return sJniLibraryLoaded;
    }

    public static boolean isLoaded() {
        return sJniLibraryLoaded;
    }

    public static Throwable getLoadError() {
        return sLoadError;
    }
}
