/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.util.Arrays;

/**
 * Where the finger hit the keys while the current word was typed. A tap on the edge of a key says that the key next to
 * it may have been meant. Kept only for the word at the cursor, in memory, and never saved or learned.
 */
public final class Taps {
    private static final int MAX = 48;

    private final char[] mLetters = new char[MAX];
    private final float[] mX = new float[MAX];
    private final float[] mY = new float[MAX];
    private int mSize = 0;

    /** Distances from the middle of the key to the finger, for each letter of a word: 0.5 is the edge of the key. */
    public static final class Offsets {
        public final float[] x;
        public final float[] y;

        public Offsets(final float[] x, final float[] y) {
            this.x = x;
            this.y = y;
        }
    }

    /** A letter was typed; [x] and [y] in key widths and heights from the middle of its key. */
    public synchronized void onLetter(final char letter, final float x, final float y) {
        if (mSize == MAX) {
            mSize = 0; // Nobody types words this long.
        }
        mLetters[mSize] = Character.toLowerCase(letter);
        mX[mSize] = limit(x);
        mY[mSize++] = limit(y);
    }

    private static float limit(final float offset) {
        return Float.isNaN(offset) ? 0 : Math.max(-1f, Math.min(1f, offset));
    }

    public synchronized void onBackspace() {
        mSize = Math.max(0, mSize - 1);
    }

    /** A new word begins, or the cursor was moved. */
    public synchronized void clear() {
        mSize = 0;
    }

    /** The taps of [word], or null if it wasn't typed key by key (picked, swiped, pasted, was there before). */
    public synchronized Offsets of(final String word) {
        // The app may still be one or two letters behind, so the word can be shorter than what was tapped.
        if (word.isEmpty() || word.length() > mSize) {
            return null;
        }
        for (int i = 0; i < word.length(); i++) {
            if (Character.toLowerCase(word.charAt(i)) != mLetters[i]) {
                return null;
            }
        }
        return new Offsets(Arrays.copyOf(mX, word.length()), Arrays.copyOf(mY, word.length()));
    }
}
