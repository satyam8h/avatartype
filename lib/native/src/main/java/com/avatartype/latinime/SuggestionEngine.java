/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import com.android.inputmethod.keyboard.ProximityInfo;
import com.android.inputmethod.latin.BinaryDictionary;
import com.android.inputmethod.latin.utils.JniUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Word suggestions, next-word predictions and spell checks from the AOSP LatinIME engine and
 * one read-only main dictionary. Thread-safe; all native calls are serialized.
 *
 * Pure Java on purpose (no Android APIs), so it can be tested on a desktop JVM.
 */
public final class SuggestionEngine {
    /** One suggestion, already capitalized to match what the user typed. */
    public static final class Candidate {
        public final String word;
        public final int score;
        /** Kind and flags, see BinaryDictionary.KIND_*. */
        public final int kindAndFlags;

        Candidate(final String word, final int score, final int kindAndFlags) {
            this.word = word;
            this.score = score;
            this.kindAndFlags = kindAndFlags;
        }

        public int getKind() {
            return kindAndFlags & BinaryDictionary.KIND_MASK_KIND;
        }

        @Override
        public String toString() {
            return word + "(" + score + ")";
        }
    }

    /** Result of one suggest() call. */
    public static final class Suggestions {
        /** The word as typed, cleaned up (trailing apostrophes removed). Empty for predictions. */
        public final String typedWord;
        /** Whether the typed word is in the dictionary (also checks its lower-case form). */
        public final boolean isTypedWordValid;
        public final List<Candidate> candidates;
        /** Engine confidence for auto-committing the first raw result (used for autocorrect). */
        public final int autoCommitFirstWordConfidence;

        Suggestions(final String typedWord, final boolean isTypedWordValid,
                final List<Candidate> candidates, final int autoCommitFirstWordConfidence) {
            this.typedWord = typedWord;
            this.isTypedWordValid = isTypedWordValid;
            this.candidates = candidates;
            this.autoCommitFirstWordConfidence = autoCommitFirstWordConfidence;
        }

        static Suggestions empty(final String typedWord) {
            return new Suggestions(typedWord, false, Collections.<Candidate>emptyList(), 0);
        }
    }

    private enum CapsMode { NONE, FIRST_LETTER, ALL }

    /** How many characters before the cursor are looked at to find the previous words. */
    public static final int CONTEXT_LOOKBEHIND = 160;
    /** Results scoring below this are not shown. */
    public static final int MIN_SCORE_TO_SHOW = 0;

    private final BinaryDictionary mDictionary;
    private final ProximityInfo mProximityInfo;
    private final Locale mLocale;
    private boolean mClosed = false;

    private SuggestionEngine(final BinaryDictionary dictionary, final ProximityInfo proximityInfo,
            final Locale locale) {
        mDictionary = dictionary;
        mProximityInfo = proximityInfo;
        mLocale = locale;
    }

    /** Whether the native engine library could be loaded. */
    public static boolean isNativeAvailable() {
        return JniUtils.loadNativeLibrary();
    }

    public static Throwable getNativeLoadError() {
        return JniUtils.getLoadError();
    }

    /**
     * Opens a main dictionary file (AOSP binary format). Returns null if the engine isn't
     * available or the file can't be read.
     */
    public static SuggestionEngine open(final File dictFile, final Locale locale) {
        if (!isNativeAvailable() || dictFile == null || !dictFile.isFile()) {
            return null;
        }
        final BinaryDictionary dictionary = BinaryDictionary.open(dictFile.getAbsolutePath(), 0,
                dictFile.length(), locale.toString());
        if (dictionary == null) {
            return null;
        }
        final ProximityInfo proximityInfo = ProximityInfo.createQwerty();
        if (proximityInfo.getNativeProximityInfo() == 0) {
            dictionary.close();
            return null;
        }
        return new SuggestionEngine(dictionary, proximityInfo, locale);
    }

    public synchronized void close() {
        if (mClosed) {
            return;
        }
        mClosed = true;
        mDictionary.close();
        mProximityInfo.close();
    }

    /** Whether the word is in the dictionary, as typed or in lower case. */
    public synchronized boolean isValidWord(final String word) {
        if (mClosed || word == null || word.isEmpty()) {
            return false;
        }
        if (mDictionary.getProbability(word) != BinaryDictionary.NOT_A_PROBABILITY) {
            return true;
        }
        final String lower = word.toLowerCase(mLocale);
        return !lower.equals(word)
                && mDictionary.getProbability(lower) != BinaryDictionary.NOT_A_PROBABILITY;
    }

    /**
     * Suggestions for the word being typed, or next-word predictions when it is empty.
     *
     * @param typedWord      the word being typed (composing text); may be empty
     * @param textBeforeWord text in front of the typed word, used for the previous words
     * @param maxResults     maximum number of candidates to return
     * @param blockOffensive leave out words the dictionary marks as possibly offensive
     */
    public synchronized Suggestions suggest(final String typedWord, final String textBeforeWord,
            final int maxResults, final boolean blockOffensive) {
        return query(typedWord, textBeforeWord, maxResults, blockOffensive,
                false /* useFullEditDistance */);
    }

    /**
     * Spell-check style lookup: like suggest(), but searches more distant corrections.
     */
    public synchronized Suggestions spell(final String word, final String textBeforeWord,
            final int maxResults, final boolean blockOffensive) {
        return query(word, textBeforeWord, maxResults, blockOffensive,
                true /* useFullEditDistance */);
    }

    private Suggestions query(final String rawTypedWord, final String textBeforeWord,
            final int maxResults, final boolean blockOffensive,
            final boolean useFullEditDistance) {
        final String typedWord = stripTrailingSingleQuotes(rawTypedWord == null ? "" : rawTypedWord);
        if (mClosed || maxResults <= 0) {
            return Suggestions.empty(typedWord);
        }
        final int[] codePoints = typedWord.codePoints().toArray();
        if (codePoints.length > BinaryDictionary.MAX_WORD_LENGTH) {
            return Suggestions.empty(typedWord);
        }
        final String[] prevWords = parsePrevWords(textBeforeWord);
        final boolean isBeginningOfSentence = prevWords.length > 0 && prevWords[0].isEmpty();

        // Typing without real touch points: use the centre of the letter's QWERTY key, so the
        // engine still knows which keys are neighbours.
        final int[] xs = new int[codePoints.length];
        final int[] ys = new int[codePoints.length];
        for (int i = 0; i < codePoints.length; i++) {
            final ProximityInfo.KeyRect key =
                    mProximityInfo.findKey(Character.toLowerCase(codePoints[i]));
            xs[i] = key != null ? key.centerX() : BinaryDictionary.NOT_A_COORDINATE;
            ys[i] = key != null ? key.centerY() : BinaryDictionary.NOT_A_COORDINATE;
        }

        final BinaryDictionary.Results raw = mDictionary.getSuggestions(codePoints, xs, ys,
                codePoints.length, mProximityInfo.getNativeProximityInfo(), prevWords,
                blockOffensive, useFullEditDistance);

        final CapsMode capsMode = typedWord.isEmpty()
                ? (isBeginningOfSentence ? CapsMode.FIRST_LETTER : CapsMode.NONE)
                : getCapsMode(typedWord);
        final Set<String> seen = new LinkedHashSet<>();
        final List<Candidate> candidates = new ArrayList<>();
        for (final BinaryDictionary.Result result : raw.results) {
            if (candidates.size() >= maxResults) {
                break;
            }
            if (result.getKind() == BinaryDictionary.KIND_BLACKLIST) {
                continue;
            }
            // Negative scores are far-fetched guesses (e.g. for names that aren't in the
            // dictionary); showing them just adds noise.
            if (result.score < MIN_SCORE_TO_SHOW) {
                continue;
            }
            final String word = applyCaps(result.word, capsMode);
            // Results are best-first, so the first of "bell"/"Bell" wins.
            if (word.isEmpty() || !seen.add(word.toLowerCase(mLocale))) {
                continue;
            }
            candidates.add(new Candidate(word, result.score, result.kindAndFlags));
        }
        final boolean typedValid = !typedWord.isEmpty() && isValidWord(typedWord);
        return new Suggestions(typedWord, typedValid, candidates,
                raw.autoCommitFirstWordConfidence);
    }

    // ---------------------------------------------------------------------------------------
    // Text helpers (static and pure, so they can be unit-tested without the native library)
    // ---------------------------------------------------------------------------------------

    /**
     * Previous words for the n-gram context, most recent first, at most
     * BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM. An empty string stands for "beginning
     * of a sentence" and is always the last entry when present.
     */
    public static String[] parsePrevWords(final String textBefore) {
        final String text = textBefore == null ? "" : textBefore;
        final int from = Math.max(0, text.length() - CONTEXT_LOOKBEHIND);
        final String window = text.substring(from);
        final List<String> words = new ArrayList<>();
        int end = window.length();
        boolean reachedStartOfText = from == 0;
        while (words.size() < BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM) {
            // Skip whitespace backwards.
            while (end > 0 && Character.isWhitespace(window.charAt(end - 1))) {
                end--;
            }
            if (end == 0) {
                if (reachedStartOfText) {
                    words.add(""); // Start of the text field: beginning of a sentence.
                }
                break;
            }
            int start = end;
            while (start > 0 && !Character.isWhitespace(window.charAt(start - 1))) {
                start--;
            }
            final String token = window.substring(start, end);
            end = start;
            if (endsSentence(token)) {
                words.add(""); // The word after this token starts a sentence.
                break;
            }
            final String word = trimPunctuation(token);
            if (word.isEmpty() || !containsLetter(word)) {
                break; // Numbers, symbols, emoji: no useful context beyond this point.
            }
            words.add(word);
            if (endsClause(token)) {
                break; // A comma etc. right after this word weakens the link to earlier words.
            }
        }
        return words.toArray(new String[0]);
    }

    static boolean endsSentence(final String token) {
        final String t = trimClosingQuotes(token);
        if (t.isEmpty()) {
            return false;
        }
        final char last = t.charAt(t.length() - 1);
        return last == '.' || last == '!' || last == '?' || last == '…';
    }

    private static boolean endsClause(final String token) {
        final String t = trimClosingQuotes(token);
        if (t.isEmpty()) {
            return false;
        }
        final char last = t.charAt(t.length() - 1);
        return last == ',' || last == ';' || last == ':';
    }

    private static String trimClosingQuotes(final String token) {
        int end = token.length();
        while (end > 0 && "\"')]}”’".indexOf(token.charAt(end - 1)) >= 0) {
            end--;
        }
        return token.substring(0, end);
    }

    static String trimPunctuation(final String token) {
        int start = 0;
        int end = token.length();
        while (start < end && !isWordChar(token.charAt(start))) {
            start++;
        }
        while (end > start && !isWordChar(token.charAt(end - 1))) {
            end--;
        }
        return token.substring(start, end);
    }

    private static boolean isWordChar(final char c) {
        return Character.isLetterOrDigit(c) || c == '\'' || c == '’' || c == '-';
    }

    private static boolean containsLetter(final String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    static String stripTrailingSingleQuotes(final String word) {
        int end = word.length();
        while (end > 0 && word.charAt(end - 1) == '\'') {
            end--;
        }
        return word.substring(0, end);
    }

    private static CapsMode getCapsMode(final String typedWord) {
        int letters = 0;
        int upper = 0;
        for (int i = 0; i < typedWord.length(); ) {
            final int cp = typedWord.codePointAt(i);
            if (Character.isLetter(cp)) {
                letters++;
                if (Character.isUpperCase(cp)) {
                    upper++;
                }
            }
            i += Character.charCount(cp);
        }
        if (letters >= 2 && upper == letters) {
            return CapsMode.ALL;
        }
        if (letters > 0 && Character.isUpperCase(typedWord.codePointAt(0))) {
            return CapsMode.FIRST_LETTER;
        }
        return CapsMode.NONE;
    }

    private String applyCaps(final String word, final CapsMode mode) {
        switch (mode) {
            case ALL:
                return word.toUpperCase(mLocale);
            case FIRST_LETTER: {
                if (word.isEmpty()) {
                    return word;
                }
                final int first = word.codePointAt(0);
                final int firstLen = Character.charCount(first);
                return new String(Character.toChars(Character.toTitleCase(first)))
                        + word.substring(firstLen);
            }
            default:
                return word;
        }
    }
}
