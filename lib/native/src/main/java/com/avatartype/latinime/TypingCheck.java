/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Compares what was typed with the sentence that should have been typed. */
public final class TypingCheck {
    private TypingCheck() {
    }

    /** Words in lower case, without punctuation around them. */
    public static List<String> words(final String text) {
        final List<String> out = new ArrayList<>();
        for (final String token : text.toLowerCase(Locale.ROOT).replace('’', '\'').split("\\s+")) {
            final String word = token.replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$", "");
            if (!word.isEmpty()) {
                out.add(word);
            }
        }
        return out;
    }

    /** The words that are wrong, as {wanted, typed}. An empty string stands for a missing or an additional word. */
    public static List<String[]> mistakes(final String wanted, final String typed) {
        final List<String> a = words(wanted);
        final List<String> b = words(typed);
        final double[][] d = new double[a.size() + 1][b.size() + 1];
        for (int i = 0; i <= a.size(); i++) {
            for (int j = 0; j <= b.size(); j++) {
                if (i == 0 || j == 0) {
                    d[i][j] = i + j;
                } else {
                    d[i][j] = Math.min(d[i - 1][j - 1] + cost(a.get(i - 1), b.get(j - 1)),
                            Math.min(d[i - 1][j], d[i][j - 1]) + 1);
                }
            }
        }
        final List<String[]> out = new ArrayList<>();
        int i = a.size();
        int j = b.size();
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + cost(a.get(i - 1), b.get(j - 1))) {
                i--;
                j--;
                if (!a.get(i).equals(b.get(j))) {
                    out.add(0, new String[] {a.get(i), b.get(j)});
                }
            } else if (i > 0 && d[i][j] == d[i - 1][j] + 1) {
                out.add(0, new String[] {a.get(--i), ""});
            } else {
                out.add(0, new String[] {"", b.get(--j)});
            }
        }
        return out;
    }

    /** Similar words belong together rather than counting as one missing and one additional word. */
    private static double cost(final String a, final String b) {
        return a.equals(b) ? 0 : 0.5 + (double) SuggestionEngine.editDistance(a, b) / Math.max(a.length(), b.length());
    }
}
