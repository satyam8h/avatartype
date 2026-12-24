/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.util.Arrays;

/**
 * The path of a finger over the letter keys. Measured on the area of the three rows of letters: 0, 0 is its top left
 * corner and 1, 1 its bottom right one. The finger may leave it a little.
 */
public final class SwipePath {
    final float[] x;
    final float[] y;
    /** Milliseconds since the finger went down. */
    final float[] times;
    /** Middle of the keys a to z. Below 0 if the layout doesn't have the letter. */
    final float[] keysX;
    final float[] keysY;

    public SwipePath(final float[] x, final float[] y, final float[] times, final float[] keysX, final float[] keysY) {
        if (x.length != y.length || x.length != times.length || keysX.length != 26 || keysY.length != 26) {
            throw new IllegalArgumentException("The path or the keys are incomplete");
        }
        this.x = x;
        this.y = y;
        this.times = times;
        this.keysX = keysX;
        this.keysY = keysY;
    }

    /**
     * The path as "x,y,time ..." in thousandths of the letter area and milliseconds, for tools/swipe. Leaves out points
     * that follow within 14 ms: the network looks at 60 a second anyway.
     */
    public String asText() {
        final StringBuilder text = new StringBuilder();
        float last = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < x.length; i++) {
            if (times[i] - last < 14 && i != x.length - 1) {
                continue;
            }
            last = times[i];
            text.append(text.length() == 0 ? "" : " ").append(Math.round(x[i] * 1000)).append(',')
                    .append(Math.round(y[i] * 1000)).append(',').append(Math.round(times[i]));
        }
        return text.toString();
    }

    /** The middle of the keys a to z as "x,y ...", in thousandths. */
    public String keysAsText() {
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < keysX.length; i++) {
            text.append(i == 0 ? "" : " ").append(Math.round(keysX[i] * 1000)).append(',').append(Math.round(keysY[i] * 1000));
        }
        return text.toString();
    }

    /** The usual QWERTY layout, for tests. */
    static SwipePath onQwerty(final float[] x, final float[] y, final float[] times) {
        final float[] keysX = new float[26];
        final float[] keysY = new float[26];
        Arrays.fill(keysX, -1);
        final String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        final float[] starts = {0.05f, 0.1f, 0.2f};
        for (int row = 0; row < rows.length; row++) {
            for (int i = 0; i < rows[row].length(); i++) {
                keysX[rows[row].charAt(i) - 'a'] = starts[row] + 0.1f * i;
                keysY[rows[row].charAt(i) - 'a'] = (2 * row + 1) / 6f;
            }
        }
        return new SwipePath(x, y, times, keysX, keysY);
    }
}
