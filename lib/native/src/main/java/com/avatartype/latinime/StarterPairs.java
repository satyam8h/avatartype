/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Which word usually follows which, in English and in Hinglish. Read-only, made by tools/nextword/build.py. This is
 * what next-word suggestions know before they have learned anything from the user.
 */
final class StarterPairs {
    static final int ENGLISH = 0;
    static final int HINGLISH = 1;
    private static final int MAGIC = 0x41564E57; // "AVNW"

    /** The words that follow one context, best first. */
    private final class Table {
        /** 4 bytes: two word numbers; 8 bytes: three. */
        final int keySize;
        final int count;
        final int keys;
        final int[] first;
        final int followers;
        final int strengths;

        Table(final int keySize) {
            this.keySize = keySize;
            count = mData.getInt();
            final int total = mData.getInt();
            keys = mData.position();
            final int sizes = keys + keySize * count;
            first = new int[count + 1];
            for (int i = 0; i < count; i++) {
                first[i + 1] = first[i] + (mData.get(sizes + i) & 0xFF);
            }
            if (first[count] != total) {
                throw new IllegalStateException("Damaged table");
            }
            followers = sizes + count;
            strengths = followers + 2 * total;
            mData.position(strengths + total);
        }

        void addTo(final Map<String, Double> out, final long key, final double share) {
            int low = 0;
            int high = count - 1;
            while (low <= high) {
                final int middle = (low + high) >>> 1;
                final long found = keySize == 4 ? mData.getInt(keys + 4 * middle) & 0xFFFFFFFFL
                        : mData.getLong(keys + 8 * middle);
                if (found == key) {
                    for (int i = first[middle]; i < first[middle + 1]; i++) {
                        final double p = probabilityAt(strengths + i);
                        out.merge(mKeys[mData.getShort(followers + 2 * i) & 0xFFFF], share * p, Double::sum);
                    }
                    return;
                }
                if (found < key) {
                    low = middle + 1;
                } else {
                    high = middle - 1;
                }
            }
        }

        boolean has(final long key) {
            final Map<String, Double> found = new HashMap<>();
            addTo(found, key, 1);
            return !found.isEmpty();
        }
    }

    private final ByteBuffer mData;
    /** Words in lower case, by number. Number 0 is the start of a sentence. */
    private final String[] mKeys;
    private final String[] mForms;
    private final boolean[] mIsOnlyHinglish;
    /** Position of the two bytes per word that say how common it is in each language. */
    private final int mCommon;
    private final Map<String, Integer> mNumbers = new HashMap<>();
    /** Other spellings of a Hinglish word: "nhi" -> number of "nahi". */
    private final Map<String, Integer> mOtherSpellings = new HashMap<>();
    /** [language][0 = after one word, 1 = after two words, 2 = after three words (null in files of version 2)] */
    private final Table[][] mTables = new Table[2][3];
    /** How much the longest context that was found counts, and how much the shorter ones. */
    static double sQuadShare = 0.6;
    static double sTripleShare = 0.75;

    private StarterPairs(final byte[] data) {
        mData = ByteBuffer.wrap(data);
        final int version = mData.getInt() == MAGIC ? mData.get() : -1;
        if (version != 2 && version != 3) {
            throw new IllegalStateException("Not a next-word file");
        }
        final int count = mData.getShort() & 0xFFFF;
        mKeys = new String[count];
        mForms = new String[count];
        mIsOnlyHinglish = new boolean[count];
        for (int i = 0; i < count; i++) {
            final int length = mData.get() & 0xFF;
            mIsOnlyHinglish[i] = (length & 128) != 0;
            mForms[i] = readText(length & 127);
            mKeys[i] = i == 0 ? TextWords.START : TextWords.key(mForms[i]);
            mNumbers.put(mKeys[i], i);
        }
        mCommon = mData.position();
        mData.position(mCommon + 2 * count);
        final int aliases = mData.getShort() & 0xFFFF;
        for (int i = 0; i < aliases; i++) {
            final String text = readText(mData.get() & 0xFF);
            mOtherSpellings.put(text, mData.getShort() & 0xFFFF);
        }
        for (final Table[] tables : mTables) {
            tables[0] = new Table(4);
            tables[1] = new Table(4);
            tables[2] = version >= 3 ? new Table(8) : null;
        }
    }

    private double probabilityAt(final int position) {
        return Math.exp(-(mData.get(position) & 0xFF) / 20.0);
    }

    /** How common the word is in this language, as a probability. 0 if it isn't known here. */
    double howCommon(final String key, final int language) {
        final Integer number = mNumbers.get(usualSpelling(key));
        return number == null || number == 0 ? 0 : probabilityAt(mCommon + 2 * number + language);
    }

    private String readText(final int length) {
        final byte[] bytes = new byte[length];
        mData.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** Null if the file isn't there or can't be read; next-word suggestions then start empty. */
    static StarterPairs open(final File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            return new StarterPairs(Files.readAllBytes(file.toPath()));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The usual spelling of a word ("nhi" -> "nahi"), or the word itself. */
    String usualSpelling(final String key) {
        final Integer number = mOtherSpellings.get(key);
        return number == null ? key : mKeys[number];
    }

    /** How the word is normally written ("i" -> "I", "delhi" -> "Delhi"), or null if it isn't known here. */
    String form(final String key) {
        final Integer number = mNumbers.get(key);
        return number == null ? null : mForms[number];
    }

    boolean isOnlyHinglish(final String key) {
        final Integer number = mNumbers.get(key);
        return number != null && mIsOnlyHinglish[number];
    }

    /** Adds the likely next words with their probability, times [share]. */
    void addTo(final Map<String, Double> out, final int language, final TextWords.Context context, final double share) {
        if (context.previous == null || share <= 0) {
            return;
        }
        final Integer previous = mNumbers.get(usualSpelling(context.previous));
        if (previous == null) {
            return;
        }
        final Table pairs = mTables[language][0];
        final Table triples = mTables[language][1];
        final Table quads = mTables[language][2];
        final Integer beforePrevious = context.beforePrevious == null ? null
                : mNumbers.get(usualSpelling(context.beforePrevious));
        final Integer third = context.third == null || beforePrevious == null ? null
                : mNumbers.get(usualSpelling(context.third));
        // After the first word of a sentence the word before is the start mark, number 0, which is also how pairs are
        // stored; the file keeps those apart as triples with key 0.
        double rest = share;
        if (quads != null && third != null) {
            final long key = (long) third << 32 | (long) beforePrevious << 16 | previous;
            if (quads.has(key)) {
                quads.addTo(out, key, rest * sQuadShare);
                rest *= 1 - sQuadShare;
            }
        }
        if (beforePrevious != null && triples.has((long) beforePrevious << 16 | previous)) {
            triples.addTo(out, (long) beforePrevious << 16 | previous, rest * sTripleShare);
            rest *= 1 - sTripleShare;
        }
        pairs.addTo(out, previous, rest);
    }
}
