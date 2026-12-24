/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the keyboard has learned from its user: how often each word was typed and which word followed which. Sentences
 * are never kept, only counts. Everything stays in one small text file on the phone; old habits fade.
 * Not thread-safe, SuggestionEngine takes care of that.
 */
final class PersonalWords {
    static final int MAX_WORDS = 6_000;
    static final int MAX_PAIRS = 40_000;
    /** The smallest share of the starter data in the next-word probabilities after a context. */
    static double sKeptShare = 0.5;
    /** After this many typed words, an old count is worth half. */
    private static final double HALF_LIFE = 20_000;
    /** A new word is suggested once it was typed this often; one that looks like a slip needs more. */
    static final double TIMES_TO_LEARN = 2;
    static final double TIMES_TO_LEARN_LIKELY_TYPO = 5;
    /** A removed word comes back after being typed this often. */
    private static final int TIMES_TO_UNBLOCK = 3;
    private static final String HEADER = "avatartype-learned-words\t1";
    private static final String FOOTER = "end";

    static final class Count {
        private double mCount;
        private long mLast;

        Count(final double count, final long last) {
            mCount = count;
            mLast = last;
        }
    }

    static final class Entry {
        /** How the user writes it, with capitals. */
        String form;
        /** How sure that form is: goes up when it is seen again, down when another one is seen. */
        int formVotes;
        final Count count;
        /** Not in any dictionary. */
        boolean isNew;
        boolean isLikelyTypo;

        Entry(final String form, final int formVotes, final Count count) {
            this.form = form;
            this.formVotes = formVotes;
            this.count = count;
        }
    }

    private final Map<String, Entry> mWords = new HashMap<>();
    /** "previous" or "before previous" -> next word -> count. */
    private final Map<String, Map<String, Count>> mFollowers = new HashMap<>();
    private int mPairs = 0;
    /** Words the user removed from the suggestions -> how often they were typed since. */
    private final Map<String, Integer> mBlocked = new HashMap<>();
    /** Number of words learned so far; the clock for fading. */
    private long mClock = 0;
    private boolean mIsChanged = false;

    private double now(final Count count) {
        return count == null ? 0 : count.mCount * Math.pow(0.5, (mClock - count.mLast) / HALF_LIFE);
    }

    private void addOne(final Count count) {
        count.mCount = now(count) + 1;
        count.mLast = mClock;
    }

    private static String pairKey(final String beforePrevious, final String previous) {
        return beforePrevious + " " + previous;
    }

    Entry get(final String key) {
        return mWords.get(key);
    }

    Map<String, Entry> words() {
        return Collections.unmodifiableMap(mWords);
    }

    double timesTyped(final String key) {
        final Entry entry = mWords.get(key);
        return entry == null ? 0 : now(entry.count);
    }

    /** Whether a word that is in no dictionary was typed often enough to be taken seriously. */
    boolean isLearned(final Entry entry) {
        return !entry.isNew || now(entry.count) > (entry.isLikelyTypo ? TIMES_TO_LEARN_LIKELY_TYPO : TIMES_TO_LEARN) - 0.5;
    }

    boolean isBlocked(final String key) {
        return mBlocked.containsKey(key);
    }

    /** Returns true if the word wasn't there before. */
    boolean learn(final TextWords.Word word, final String usualForm) {
        mClock++;
        mIsChanged = true;
        final String key = TextWords.key(word.text);
        final Integer typed = mBlocked.get(key);
        if (typed != null) {
            if (typed + 1 >= TIMES_TO_UNBLOCK) {
                mBlocked.remove(key);
            } else {
                mBlocked.put(key, typed + 1);
            }
        }
        // The capital at the start of a sentence says nothing about the word.
        final boolean isFormKnown = !TextWords.START.equals(word.previous) || !isOnlyFirstCapital(word.text);
        final String form = isFormKnown ? word.text : usualForm != null ? usualForm : key;
        Entry entry = mWords.get(key);
        final boolean isFirst = entry == null;
        if (isFirst) {
            entry = new Entry(form, isFormKnown ? 1 : 0, new Count(1, mClock));
            mWords.put(key, entry);
        } else {
            addOne(entry.count);
            if (isFormKnown) {
                if (form.equals(entry.form)) {
                    entry.formVotes = Math.min(entry.formVotes + 1, 20);
                } else if (--entry.formVotes < 0) {
                    entry.form = form;
                    entry.formVotes = 1;
                }
            }
        }
        if (word.previous != null) {
            learnPair(word.previous, key);
            if (word.beforePrevious != null) {
                learnPair(pairKey(word.beforePrevious, word.previous), key);
                if (word.third != null) {
                    learnPair(pairKey(word.third, pairKey(word.beforePrevious, word.previous)), key);
                }
            }
        }
        return isFirst;
    }

    /** The user confirmed that this is a word, so it doesn't have to be typed several times first. */
    Entry keep(final String text) {
        final String key = TextWords.key(text);
        mBlocked.remove(key);
        mIsChanged = true;
        Entry entry = mWords.get(key);
        if (entry == null) {
            entry = new Entry(text, 1, new Count(0, mClock));
            mWords.put(key, entry);
        }
        entry.isLikelyTypo = false;
        entry.count.mCount = Math.max(now(entry.count), TIMES_TO_LEARN);
        entry.count.mLast = mClock;
        return entry;
    }

    private static boolean isOnlyFirstCapital(final String word) {
        return Character.isUpperCase(word.charAt(0)) && word.substring(1).equals(TextWords.key(word.substring(1)));
    }

    private void learnPair(final String context, final String key) {
        final Map<String, Count> followers = mFollowers.computeIfAbsent(context, k -> new HashMap<>(4));
        final Count count = followers.get(key);
        if (count == null) {
            followers.put(key, new Count(1, mClock));
            mPairs++;
        } else {
            addOne(count);
        }
    }

    /**
     * Mixes what was learned into the probabilities in [out]. The more often a context was seen, the more the user's own
     * habit counts. [weight] is how many typed words the probabilities in [out] are worth.
     */
    void mixInto(final Map<String, Double> out, final TextWords.Context context, final double pairWeight,
            final double tripleWeight, final double quadWeight) {
        if (context.previous == null) {
            return;
        }
        mixInto(out, mFollowers.get(context.previous), pairWeight);
        if (context.beforePrevious != null) {
            final String two = pairKey(context.beforePrevious, context.previous);
            mixInto(out, mFollowers.get(two), tripleWeight);
            if (context.third != null) {
                mixInto(out, mFollowers.get(pairKey(context.third, two)), quadWeight);
            }
        }
    }

    private void mixInto(final Map<String, Double> out, final Map<String, Count> followers, final double weight) {
        if (followers == null) {
            return;
        }
        double total = weight;
        for (final Count count : followers.values()) {
            total += now(count);
        }
        // The starter data keeps a share even after a lot of typing: it was learned from far more text.
        final double share = out.isEmpty() ? weight / total : Math.max(weight / total, sKeptShare);
        final double learned = (1 - share) / (total - weight);
        out.replaceAll((word, p) -> p * share);
        for (final Map.Entry<String, Count> e : followers.entrySet()) {
            final Entry entry = mWords.get(e.getKey());
            if (entry != null && isLearned(entry)) {
                out.merge(e.getKey(), now(e.getValue()) * learned, Double::sum);
            }
        }
    }

    /** Takes the word out of the suggestions and forgets everything about it. */
    void block(final String key) {
        forget(key);
        mBlocked.put(key, 0);
        mIsChanged = true;
    }

    private void forget(final String key) {
        mWords.remove(key);
        final List<String> contexts = new ArrayList<>(mFollowers.keySet());
        for (final String context : contexts) {
            if (context.equals(key) || context.startsWith(key + " ") || context.endsWith(" " + key)
                    || context.contains(" " + key + " ")) {
                mPairs -= mFollowers.remove(context).size();
                continue;
            }
            final Map<String, Count> followers = mFollowers.get(context);
            if (followers.remove(key) != null) {
                mPairs--;
                if (followers.isEmpty()) {
                    mFollowers.remove(context);
                }
            }
        }
    }

    void clear() {
        mWords.clear();
        mFollowers.clear();
        mBlocked.clear();
        mPairs = 0;
        mClock = 0;
        mIsChanged = true;
    }

    /** Drops what was used least when there is too much. Returns true if words were dropped. */
    boolean trim() {
        if (mPairs > MAX_PAIRS) {
            final List<Double> strengths = new ArrayList<>(mPairs);
            for (final Map<String, Count> followers : mFollowers.values()) {
                for (final Count count : followers.values()) {
                    strengths.add(now(count));
                }
            }
            Collections.sort(strengths);
            final double limit = strengths.get(strengths.size() - (int) (MAX_PAIRS * 0.8));
            mPairs = 0;
            for (final Map<String, Count> followers : mFollowers.values()) {
                followers.values().removeIf(count -> now(count) <= limit);
                mPairs += followers.size();
            }
            mFollowers.values().removeIf(Map::isEmpty);
            mIsChanged = true;
        }
        if (mWords.size() <= MAX_WORDS) {
            return false;
        }
        final List<Double> strengths = new ArrayList<>(mWords.size());
        for (final Entry entry : mWords.values()) {
            strengths.add(now(entry.count));
        }
        Collections.sort(strengths);
        final double limit = strengths.get(strengths.size() - (int) (MAX_WORDS * 0.8));
        mWords.values().removeIf(entry -> now(entry.count) <= limit);
        mIsChanged = true;
        return true;
    }

    int pairCount() {
        return mPairs;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // File. One line per entry, tab-separated; the last line proves that the file is complete.
    // ---------------------------------------------------------------------------------------------------------------

    /** The content to save, or null if nothing changed since the last call. */
    String takeChanges() {
        if (!mIsChanged) {
            return null;
        }
        mIsChanged = false;
        final StringBuilder out = new StringBuilder(64 + 24 * (mWords.size() + mPairs));
        out.append(HEADER).append('\n').append("clock\t").append(mClock).append('\n');
        for (final Entry entry : mWords.values()) {
            out.append("w\t").append(entry.form).append('\t').append(entry.formVotes);
            append(out, entry.count).append(entry.isLikelyTypo ? "\t1\n" : "\t0\n");
        }
        for (final Map.Entry<String, Map<String, Count>> context : mFollowers.entrySet()) {
            for (final Map.Entry<String, Count> follower : context.getValue().entrySet()) {
                out.append("p\t").append(context.getKey()).append('\t').append(follower.getKey());
                append(out, follower.getValue()).append('\n');
            }
        }
        for (final Map.Entry<String, Integer> blocked : mBlocked.entrySet()) {
            out.append("b\t").append(blocked.getKey()).append('\t').append(blocked.getValue()).append('\n');
        }
        return out.append(FOOTER).append('\n').toString();
    }

    private static StringBuilder append(final StringBuilder out, final Count count) {
        return out.append('\t').append(Math.round(count.mCount * 100) / 100.0).append('\t').append(count.mLast);
    }

    /** Writes the file completely or not at all. */
    static void write(final File file, final String content) throws IOException {
        final File temporary = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temporary)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Reads a file written by {@link #write}. Throws if it is damaged, never returns half of it. */
    static PersonalWords read(final File file) throws IOException {
        final PersonalWords out = new PersonalWords();
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            if (!HEADER.equals(reader.readLine())) {
                throw new IOException("Unknown format");
            }
            String line;
            boolean isComplete = false;
            while ((line = reader.readLine()) != null) {
                final String[] f = line.split("\t", -1);
                switch (f[0]) {
                    case "clock":
                        out.mClock = Long.parseLong(f[1]);
                        break;
                    case "w": {
                        final Entry entry = new Entry(f[1], Integer.parseInt(f[2]), readCount(f, 3));
                        entry.isLikelyTypo = f[5].equals("1");
                        out.mWords.put(TextWords.key(f[1]), entry);
                        break;
                    }
                    case "p":
                        out.mFollowers.computeIfAbsent(f[1], k -> new HashMap<>(4)).put(f[2], readCount(f, 3));
                        out.mPairs++;
                        break;
                    case "b":
                        out.mBlocked.put(f[1], Integer.parseInt(f[2]));
                        break;
                    case FOOTER:
                        isComplete = true;
                        break;
                    default:
                        throw new IOException("Unknown line");
                }
            }
            if (!isComplete) {
                throw new IOException("Incomplete file");
            }
        } catch (RuntimeException e) {
            throw new IOException(e);
        }
        return out;
    }

    private static Count readCount(final String[] fields, final int index) {
        return new Count(Double.parseDouble(fields[index]), Long.parseLong(fields[index + 1]));
    }
}
