/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Which Hindi word the user wants for a spelling when it isn't the first suggestion: "satyam" is "सत्यम" and not "सत्यं".
 * Keeps single words with a count, never sentences. Pure logic without Android, so it can be tested on a desktop.
 */
public final class HindiChoices {
    private static final String HEADER = "avatartype-hindi 1";
    private static final int MAX_SPELLINGS = 2000;
    private static final int MAX_COUNT = 4;
    /** A choice makes a word this much likelier each time, as a logarithm. The word before still counts. */
    private static final float STEP = 1.5f;

    private final LinkedHashMap<String, HashMap<String, Integer>> mChoices = new LinkedHashMap<>(64, 0.75f, true);
    private boolean mIsChanged = false;

    /** The user has picked [word] from the bar. */
    public synchronized void onPicked(final String latin, final String word, final boolean wasFirst) {
        final String key = latin.toLowerCase(Locale.ROOT);
        HashMap<String, Integer> words = mChoices.get(key);
        if (words == null) {
            if (wasFirst) return;
            words = new HashMap<>();
            mChoices.put(key, words);
        }
        final Integer count = words.get(word);
        fadeOthers(words, word);
        words.put(word, Math.min(MAX_COUNT, count == null ? 1 : count + 1));
        if (mChoices.size() > MAX_SPELLINGS) {
            final Iterator<String> oldest = mChoices.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        mIsChanged = true;
    }

    private static void fadeOthers(final HashMap<String, Integer> words, final String word) {
        final Iterator<Map.Entry<String, Integer>> all = words.entrySet().iterator();
        while (all.hasNext()) {
            final Map.Entry<String, Integer> entry = all.next();
            if (entry.getKey().equals(word)) continue;
            if (entry.getValue() <= 1) all.remove(); else entry.setValue(entry.getValue() - 1);
        }
    }

    /** {word: how much likelier it is than usual} */
    public synchronized Map<String, Float> bonus(final String latin) {
        final HashMap<String, Integer> words = mChoices.get(latin.toLowerCase(Locale.ROOT));
        if (words == null) return Collections.emptyMap();
        final HashMap<String, Float> out = new HashMap<>();
        for (final Map.Entry<String, Integer> entry : words.entrySet()) out.put(entry.getKey(), entry.getValue() * STEP);
        return out;
    }

    public synchronized void clear() {
        mChoices.clear();
        mIsChanged = false;
    }

    /** What has to be saved, or null if nothing has changed since the last call. */
    public synchronized String takeChanges() {
        if (!mIsChanged) return null;
        mIsChanged = false;
        final StringBuilder out = new StringBuilder(HEADER).append('\n');
        for (final Map.Entry<String, HashMap<String, Integer>> spelling : mChoices.entrySet()) {
            for (final Map.Entry<String, Integer> word : spelling.getValue().entrySet()) {
                out.append(spelling.getKey()).append('\t').append(word.getKey()).append('\t').append(word.getValue()).append('\n');
            }
        }
        return out.toString();
    }

    /** Reads what was saved. Lines that make no sense are skipped. */
    public synchronized void load(final String content) {
        mChoices.clear();
        final String[] lines = content.split("\n");
        if (!HEADER.equals(lines[0])) return;
        for (int i = 1; i < lines.length; i++) {
            final String[] parts = lines[i].split("\t");
            if (parts.length != 3 || !HindiScript.isConvertible(parts[0]) || !parts[2].matches("[1-9]")) continue;
            HashMap<String, Integer> words = mChoices.get(parts[0]);
            if (words == null) {
                words = new HashMap<>();
                mChoices.put(parts[0], words);
            }
            words.put(parts[1], Math.min(MAX_COUNT, Integer.parseInt(parts[2])));
        }
    }
}
