/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.util.Locale;

/**
 * Where this user's fingers usually land: most people hit keys a little too low, or too far to one side. Knows only
 * averages per key, never what was typed. Taps are moved back by the average before the engine looks at them.
 */
public final class TapHabit {
    private static final int KEYS = 26;
    private static final String[] ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    private static final double[] ROW_STARTS = {0, 0.5, 1.5};
    /** As if this many taps in the middle had been seen: for the whole keyboard, and per key around its average. */
    private static final double KEYBOARD_START = 60;
    private static final double KEY_START = 40;
    /** Older taps count less, so a new way of holding the phone is picked up. */
    private static final double MOST_PER_KEY = 400;
    /** Bigger shifts are a sign of something else. */
    private static final double MOST_SHIFT = 0.3;
    private static final String HEADER = "avatartype-tap-habit\t1";

    private final double[] mCount = new double[KEYS];
    private final double[] mX = new double[KEYS];
    private final double[] mY = new double[KEYS];
    private boolean mIsChanged = false;

    /**
     * Learns from a finished word. [meant] is the word the user wanted; if it differs from [typed], a letter in it was
     * hit on a neighbouring key. Words of different length are ignored.
     */
    public synchronized void learn(final String typed, final String meant, final Taps.Offsets taps) {
        if (taps == null || typed.length() != meant.length() || typed.length() != taps.x.length) {
            return;
        }
        final String from = typed.toLowerCase(Locale.ROOT);
        final String to = meant.toLowerCase(Locale.ROOT);
        for (int i = 0; i < to.length(); i++) {
            final double[] hit = middle(from.charAt(i));
            final double[] key = middle(to.charAt(i));
            if (hit == null || key == null) {
                continue;
            }
            final double x = hit[0] - key[0] + taps.x[i];
            final double y = hit[1] - key[1] + taps.y[i];
            if (Math.abs(x) > 1 || Math.abs(y) > 1) {
                continue; // Another key altogether, or swapped letters: not a matter of aiming.
            }
            final int k = to.charAt(i) - 'a';
            if (mCount[k] >= MOST_PER_KEY) {
                final double keep = 1 - 1 / MOST_PER_KEY;
                mCount[k] *= keep;
                mX[k] *= keep;
                mY[k] *= keep;
            }
            mCount[k]++;
            mX[k] += x;
            mY[k] += y;
            mIsChanged = true;
        }
    }

    private static double[] middle(final char c) {
        for (int r = 0; r < ROWS.length; r++) {
            final int col = ROWS[r].indexOf(c);
            if (col >= 0) {
                return new double[] {ROW_STARTS[r] + col, r};
            }
        }
        return null;
    }

    /** The taps as they would be if the user aimed at the middle of the keys. */
    public synchronized Taps.Offsets corrected(final String word, final Taps.Offsets taps) {
        if (taps == null || word.length() != taps.x.length) {
            return taps;
        }
        double count = KEYBOARD_START;
        double allX = 0;
        double allY = 0;
        for (int k = 0; k < KEYS; k++) {
            count += mCount[k];
            allX += mX[k];
            allY += mY[k];
        }
        final float[] x = taps.x.clone();
        final float[] y = taps.y.clone();
        for (int i = 0; i < x.length; i++) {
            final int k = Character.toLowerCase(word.charAt(i)) - 'a';
            if (k >= 0 && k < KEYS) {
                x[i] -= shift(mX[k], mCount[k], allX / count);
                y[i] -= shift(mY[k], mCount[k], allY / count);
            }
        }
        return new Taps.Offsets(x, y);
    }

    private static float shift(final double sum, final double count, final double average) {
        final double shift = (sum + KEY_START * average) / (count + KEY_START);
        return (float) Math.max(-MOST_SHIFT, Math.min(MOST_SHIFT, shift));
    }

    public synchronized void clear() {
        java.util.Arrays.fill(mCount, 0);
        java.util.Arrays.fill(mX, 0);
        java.util.Arrays.fill(mY, 0);
        mIsChanged = true;
    }

    /** The content to save, or null if nothing changed since the last call. */
    public synchronized String takeChanges() {
        if (!mIsChanged) {
            return null;
        }
        mIsChanged = false;
        final StringBuilder out = new StringBuilder(HEADER);
        for (int k = 0; k < KEYS; k++) {
            out.append(String.format(Locale.ROOT, "\n%.1f\t%.2f\t%.2f", mCount[k], mX[k], mY[k]));
        }
        return out.append('\n').toString();
    }

    /** Reads what {@link #takeChanges} returned. Starts from nothing if it is damaged. */
    public synchronized void load(final String content) {
        clear();
        mIsChanged = false;
        final String[] lines = content.split("\n");
        if (lines.length != KEYS + 1 || !lines[0].equals(HEADER)) {
            return;
        }
        try {
            for (int k = 0; k < KEYS; k++) {
                final String[] f = lines[k + 1].split("\t");
                mCount[k] = Double.parseDouble(f[0]);
                mX[k] = Double.parseDouble(f[1]);
                mY[k] = Double.parseDouble(f[2]);
            }
        } catch (RuntimeException e) {
            clear();
        }
    }
}
