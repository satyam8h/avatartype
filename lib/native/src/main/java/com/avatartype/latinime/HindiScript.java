/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns Hindi written in Latin letters into Hindi script: "namaste" to "नमस्ते". The model (tools/hindi/build.py) knows how
 * each Hindi letter tends to be spelled, how common the words are and which word follows which. This class looks for the
 * words that explain the typed letters best. Pure logic without Android, so it can be tested on a desktop.
 *
 * Thread-safe: nothing changes after loading.
 */
public final class HindiScript {
    /** Longer input isn't one word. */
    public static final int MAX_LENGTH = 32;

    private static final int MAGIC = 0x41564831; // "AVH1"
    private static final float STEP = 0.1f;
    private static final int NO_WORD = 255;
    private static final float NEVER = Float.NEGATIVE_INFINITY;

    /** How much the frequency of a word counts compared with how well the letters fit. */
    static float sWordWeight = 0.8f;
    /** Paths this much worse than the best one are given up. */
    static float sBeam = 11f;
    static int sBeamWidth = 500;
    /** What an invented word costs, on top of its unusual letters. */
    static float sNewWord = -9f;
    /** What each letter that would still have to be typed costs a completion. */
    private static final float COMPLETION = -3f;

    // Units: letters and signs, each with the spellings it can have.
    private final String[] mUnitText;
    private final boolean[] mUnitEnds;
    private final String[][] mSpellings;
    private final float[][] mSpellingScores;
    // The words as a tree in breadth-first order: the children of a node are next to each other.
    private final short[] mNodeUnit;
    private final int[] mNodeChild;
    private final byte[] mNodeScore;
    private final byte[] mNodeBest;
    // Which word follows which. Words are named by their last node; node 0 stands for the start of a sentence.
    private final int[] mPrevious;
    private final int[] mPairStart;
    private final byte[] mUnknownNext;
    private final int[] mPairNode;
    private final byte[] mPairScore;
    // Spellings that don't follow the rules, mostly English words: "phone", "msg".
    private final Map<String, int[]> mFixed;
    // How well units follow each other in words that aren't in the list.
    private final int mUnitCount;
    private final byte[] mAfter;

    private HindiScript(final ByteBuffer in) {
        if (in.getInt() != MAGIC) {
            throw new IllegalArgumentException("Not a Hindi model");
        }
        mUnitCount = in.getInt();
        mUnitText = new String[mUnitCount];
        mUnitEnds = new boolean[mUnitCount];
        mSpellings = new String[mUnitCount][];
        mSpellingScores = new float[mUnitCount][];
        for (int u = 0; u < mUnitCount; u++) {
            mUnitText[u] = string(in);
            mUnitEnds[u] = in.get() != 0;
            final int n = in.getShort();
            mSpellings[u] = new String[n];
            mSpellingScores[u] = new float[n];
            for (int i = 0; i < n; i++) {
                mSpellings[u][i] = string(in);
                mSpellingScores[u][i] = score(in.get());
            }
        }
        final int nodes = in.getInt();
        mNodeUnit = new short[nodes];
        in.asShortBuffer().get(mNodeUnit);
        in.position(in.position() + 2 * nodes);
        mNodeScore = new byte[nodes];
        in.get(mNodeScore);
        mNodeChild = new int[nodes + 1];
        int next = 1;
        for (int i = 0; i < nodes; i++) {
            mNodeChild[i] = next;
            next += in.get() & 0xff;
        }
        mNodeChild[nodes] = next;
        mNodeBest = mNodeScore.clone();
        for (int i = nodes - 1; i >= 0; i--) {
            for (int c = mNodeChild[i]; c < mNodeChild[i + 1]; c++) {
                if ((mNodeBest[c] & 0xff) < (mNodeBest[i] & 0xff)) {
                    mNodeBest[i] = mNodeBest[c];
                }
            }
        }
        final int previous = in.getInt();
        mPrevious = new int[previous];
        in.asIntBuffer().get(mPrevious);
        in.position(in.position() + 4 * previous);
        mUnknownNext = new byte[previous];
        in.get(mUnknownNext);
        mPairStart = new int[previous + 1];
        for (int i = 0; i < previous; i++) {
            mPairStart[i + 1] = mPairStart[i] + (in.getShort() & 0xffff);
        }
        final int pairs = mPairStart[previous];
        mPairNode = new int[pairs];
        for (int i = 0; i < pairs; i++) {
            mPairNode[i] = (in.get() & 0xff) << 16 | (in.get() & 0xff) << 8 | in.get() & 0xff;
        }
        mPairScore = new byte[pairs];
        in.get(mPairScore);
        final int fixed = in.getInt();
        mFixed = new HashMap<>(fixed * 2);
        for (int i = 0; i < fixed; i++) {
            final String latin = string(in);
            final int[] entries = new int[in.get() * 2];
            for (int k = 0; k < entries.length; k += 2) {
                entries[k] = in.getInt();
                entries[k + 1] = in.get() & 0xff;
            }
            mFixed.put(latin, entries);
        }
        mAfter = new byte[(mUnitCount + 1) * mUnitCount];
        in.get(mAfter);
    }

    /** @throws RuntimeException if this isn't a complete model */
    public static HindiScript load(final byte[] model) {
        return new HindiScript(ByteBuffer.wrap(model));
    }

    private static String string(final ByteBuffer in) {
        final byte[] bytes = new byte[in.get() & 0xff];
        in.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static float score(final byte b) {
        return -(b & 0xff) * STEP;
    }

    /** Whether this can be converted at all. */
    public static boolean isConvertible(final String word) {
        if (word.isEmpty() || word.length() > MAX_LENGTH) {
            return false;
        }
        for (int i = 0; i < word.length(); i++) {
            final char c = word.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) {
                return false;
            }
        }
        return true;
    }

    private static final class Found {
        final String text;
        float score;

        Found(final String text, final float score) {
            this.text = text;
            this.score = score;
        }
    }

    /** The paths that have used the same number of typed letters. */
    private static final class Column {
        int[] key = new int[256];
        float[] score = new float[256];
        int[] from = new int[256];
        int size = 0;
        final HashMap<Integer, Integer> places = new HashMap<>();

        /** @return whether this is a new or a better path */
        boolean add(final int newKey, final float newScore, final int newFrom) {
            final Integer place = places.get(newKey);
            if (place != null) {
                if (score[place] >= newScore) {
                    return false;
                }
                score[place] = newScore;
                from[place] = newFrom;
                return true;
            }
            if (size == key.length) {
                key = Arrays.copyOf(key, size * 2);
                score = Arrays.copyOf(score, size * 2);
                from = Arrays.copyOf(from, size * 2);
            }
            places.put(newKey, size);
            key[size] = newKey;
            score[size] = newScore;
            from[size] = newFrom;
            size++;
            return true;
        }
    }

    /** Which units can stand for the letters at one place: {unit, length, index of the spelling}. */
    private int[][] spellingsAt(final String latin, final int at) {
        final int[][] fits = new int[mUnitCount][];
        final int[] buffer = new int[64];
        for (int u = 0; u < mUnitCount; u++) {
            int n = 0;
            final String[] spellings = mSpellings[u];
            for (int i = 0; i < spellings.length && n < buffer.length; i++) {
                if (latin.startsWith(spellings[i], at)) {
                    buffer[n++] = spellings[i].length();
                    buffer[n++] = i;
                }
            }
            if (n > 0) {
                fits[u] = Arrays.copyOf(buffer, n);
            }
        }
        return fits;
    }

    /**
     * What the typed letters can mean in Hindi script, the likeliest first.
     *
     * @param textBefore the text before the word; only its last word counts
     * @param bonus words the user prefers for this spelling, see {@link HindiChoices#bonus}
     * @param withCompletions whether longer words may follow at the end, for words that aren't finished yet
     */
    public List<String> convert(final String typed, final String textBefore, final Map<String, Float> bonus, final int maxCount,
            final boolean withCompletions) {
        if (!isConvertible(typed)) {
            return Collections.emptyList();
        }
        final String latin = typed.toLowerCase(Locale.ROOT);
        final int length = latin.length();
        final int previous = previousIndex(textBefore);
        final int[][][] fits = new int[length + 1][][];
        for (int at = 0; at <= length; at++) {
            fits[at] = spellingsAt(latin, at);
        }
        final ArrayList<Found> found = new ArrayList<>();
        final Column end = searchWords(fits, length);
        for (int i = 0; i < end.size; i++) {
            final int node = end.key[i];
            if ((mNodeScore[node] & 0xff) != NO_WORD) {
                add(found, new Found(textOf(node), end.score[i] + sWordWeight * wordScore(previous, node)));
            }
        }
        final int[] fixed = mFixed.get(latin);
        if (fixed != null) {
            for (int k = 0; k < fixed.length; k += 2) {
                add(found, new Found(textOf(fixed[k]), -fixed[k + 1] * STEP + sWordWeight * wordScore(previous, fixed[k])));
            }
        }
        final Found invented = inventWord(fits, length);
        if (invented != null) {
            add(found, invented);
        }
        for (final Map.Entry<String, Float> preferred : bonus.entrySet()) {
            for (final Found f : found) {
                if (f.text.equals(preferred.getKey())) f.score += preferred.getValue();
            }
        }
        Collections.sort(found, (a, b) -> Float.compare(b.score, a.score));
        final ArrayList<String> out = new ArrayList<>();
        for (final Found f : found) {
            if (out.size() >= maxCount) break;
            out.add(f.text);
        }
        // A third meaning that fits nearly as well is worth more than a longer word.
        if (withCompletions && length >= 3 && out.size() > 0
                && (found.size() < 3 || found.get(2).score < found.get(0).score - 4f)) {
            final Found completion = complete(end, previous, out);
            if (completion != null && completion.score > found.get(0).score - 4f) {
                // The last place that is seen without scrolling.
                out.add(Math.min(2, out.size()), completion.text);
                if (out.size() > maxCount) out.remove(out.size() - 1);
            }
        }
        return out;
    }

    private static void add(final List<Found> found, final Found word) {
        for (final Found f : found) {
            if (f.text.equals(word.text)) {
                f.score = Math.max(f.score, word.score);
                return;
            }
        }
        found.add(word);
    }

    /** Follows the typed letters through the tree of known words. */
    private Column searchWords(final int[][][] fits, final int length) {
        final Column[] columns = new Column[length + 1];
        for (int i = 0; i <= length; i++) columns[i] = new Column();
        columns[0].add(0, 0f, -1);
        for (int at = 0; at <= length; at++) {
            final Column column = columns[at];
            final float limit = limitOf(column, true);
            final int[][] here = fits[at];
            for (int i = 0; i < column.size; i++) {
                final int node = column.key[i];
                final float score = column.score[i];
                if (score + sWordWeight * score(mNodeBest[node]) < limit) continue;
                for (int child = mNodeChild[node]; child < mNodeChild[node + 1]; child++) {
                    final int unit = mNodeUnit[child];
                    final int[] fit = here[unit];
                    if (fit == null) continue;
                    for (int k = 0; k < fit.length; k += 2) {
                        columns[at + fit[k]].add(child, score + mSpellingScores[unit][fit[k + 1]], i);
                    }
                }
            }
        }
        return columns[length];
    }

    private float limitOf(final Column column, final boolean isTree) {
        if (column.size == 0) return NEVER;
        final float[] scores = new float[column.size];
        for (int i = 0; i < column.size; i++) {
            scores[i] = column.score[i] + (isTree ? sWordWeight * score(mNodeBest[column.key[i]]) : 0f);
        }
        Arrays.sort(scores);
        final float best = scores[scores.length - 1] - sBeam;
        return scores.length > sBeamWidth ? Math.max(best, scores[scores.length - sBeamWidth]) : best;
    }

    /** Spells a word that isn't in the list, such as a rare name. */
    private Found inventWord(final int[][][] fits, final int length) {
        final Column[] columns = new Column[length + 1];
        for (int i = 0; i <= length; i++) columns[i] = new Column();
        final int start = mUnitCount;
        columns[0].add(start, 0f, -1);
        for (int at = 0; at < length; at++) {
            final Column column = columns[at];
            final float limit = limitOf(column, false);
            for (int i = 0; i < column.size; i++) {
                if (column.score[i] < limit) continue;
                final int before = column.key[i];
                if (before != start && mUnitEnds[before]) continue;
                for (int unit = 0; unit < mUnitCount; unit++) {
                    final int[] fit = fits[at][unit];
                    if (fit == null) continue;
                    final int after = mAfter[before * mUnitCount + unit] & 0xff;
                    if (after == NO_WORD) continue;
                    for (int k = 0; k < fit.length; k += 2) {
                        // Every unit has to use a letter here, or there would be no end to it.
                        if (fit[k] == 0) continue;
                        columns[at + fit[k]].add(unit,
                                column.score[i] + mSpellingScores[unit][fit[k + 1]] - after * STEP * sWordWeight, at << 16 | i);
                    }
                }
            }
        }
        int best = -1;
        final Column end = columns[length];
        for (int i = 0; i < end.size; i++) {
            if (end.key[i] != start && mUnitEnds[end.key[i]] && (best < 0 || end.score[i] > end.score[best])) best = i;
        }
        if (best < 0) return null;
        final float score = end.score[best] + sNewWord;
        final StringBuilder text = new StringBuilder();
        Column column = end;
        int i = best;
        while (column.key[i] != start) {
            text.insert(0, mUnitText[column.key[i]]);
            final int from = column.from[i];
            column = columns[from >>> 16];
            i = from & 0xffff;
        }
        return new Found(text.toString(), score);
    }

    /** The likeliest longer word that begins with what was typed. */
    private Found complete(final Column end, final int previous, final List<String> known) {
        Found best = null;
        for (int i = 0; i < end.size; i++) {
            int node = end.key[i];
            float score = end.score[i] + COMPLETION;
            if (best != null && score + sWordWeight * score(mNodeBest[node]) <= best.score) continue;
            final int goal = mNodeBest[node];
            int steps = 0;
            while (mNodeScore[node] != goal || steps == 0) {
                int next = -1;
                for (int c = mNodeChild[node]; c < mNodeChild[node + 1]; c++) {
                    if (next < 0 || (mNodeBest[c] & 0xff) < (mNodeBest[next] & 0xff)) next = c;
                }
                if (next < 0) break;
                node = next;
                steps++;
                if (mNodeScore[node] == mNodeBest[node]) break;
            }
            if (steps == 0 || (mNodeScore[node] & 0xff) == NO_WORD) continue;
            score += sWordWeight * wordScore(previous, node);
            if (best == null || score > best.score) {
                final String text = textOf(node);
                if (!known.contains(text)) best = new Found(text, score);
            }
        }
        return best;
    }

    private float wordScore(final int previous, final int node) {
        if (previous >= 0) {
            int low = mPairStart[previous], high = mPairStart[previous + 1] - 1;
            while (low <= high) {
                final int middle = (low + high) >>> 1;
                if (mPairNode[middle] == node) return score(mPairScore[middle]);
                if (mPairNode[middle] < node) low = middle + 1; else high = middle - 1;
            }
            return score(mUnknownNext[previous]) + score(mNodeScore[node]);
        }
        return score(mNodeScore[node]);
    }

    private String textOf(final int lastNode) {
        final StringBuilder text = new StringBuilder();
        int node = lastNode;
        while (node > 0) {
            text.insert(0, mUnitText[mNodeUnit[node]]);
            node = parentOf(node);
        }
        return text.toString();
    }

    private int parentOf(final int node) {
        int low = 0, high = mNodeUnit.length - 1;
        while (low < high) {
            final int middle = (low + high + 1) >>> 1;
            if (mNodeChild[middle] <= node) low = middle; else high = middle - 1;
        }
        return low;
    }

    /** The last node of a Hindi word, or -1 if it isn't in the list. */
    private int find(final int node, final String word, final int at) {
        if (at == word.length()) {
            return (mNodeScore[node] & 0xff) != NO_WORD ? node : -1;
        }
        for (int c = mNodeChild[node]; c < mNodeChild[node + 1]; c++) {
            final String text = mUnitText[mNodeUnit[c]];
            if (word.startsWith(text, at)) {
                final int found = find(c, word, at + text.length());
                if (found >= 0) return found;
            }
        }
        return -1;
    }

    public boolean isWord(final String word) {
        return !word.isEmpty() && find(0, word, 0) >= 0;
    }

    public static boolean isHindiLetter(final char c) {
        return c >= 0x900 && c <= 0x963 || c >= 0x970 && c <= 0x97f;
    }

    /** Where the pairs of the word before the cursor are, or -1 if nothing is known about it. */
    private int previousIndex(final String textBefore) {
        int end = textBefore.length();
        while (end > 0 && (textBefore.charAt(end - 1) == ' ' || textBefore.charAt(end - 1) == ',')) end--;
        int node = 0;
        if (end > 0 && "।.?!\n".indexOf(textBefore.charAt(end - 1)) < 0) {
            int start = end;
            while (start > 0 && isHindiLetter(textBefore.charAt(start - 1))) start--;
            if (start == end) return -1;
            node = find(0, textBefore.substring(start, end), 0);
            if (node < 0) return -1;
        }
        final int index = Arrays.binarySearch(mPrevious, node);
        return index >= 0 ? index : -1;
    }

    /** The likeliest next words after a Hindi word. */
    public List<String> nextWords(final String textBefore, final int maxCount) {
        final int previous = previousIndex(textBefore);
        if (previous < 0) return Collections.emptyList();
        final ArrayList<Integer> order = new ArrayList<>();
        for (int i = mPairStart[previous]; i < mPairStart[previous + 1]; i++) order.add(i);
        Collections.sort(order, (a, b) -> Integer.compare(mPairScore[a] & 0xff, mPairScore[b] & 0xff));
        final ArrayList<String> out = new ArrayList<>();
        for (int i = 0; i < order.size() && out.size() < maxCount; i++) out.add(textOf(mPairNode[order.get(i)]));
        return out;
    }
}
