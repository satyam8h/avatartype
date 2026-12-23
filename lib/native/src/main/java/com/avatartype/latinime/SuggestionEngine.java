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
 * read-only dictionaries: English, and optionally Hinglish and names. All of them are asked for every
 * word, so English and Hinglish can be mixed without switching the language. The words in front of the
 * typed word decide which language gets the benefit of the doubt.
 * Thread-safe; all native calls are serialized.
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

    /** How many of the words before the typed one are looked at to guess the language. */
    private static final int LANGUAGE_LOOKBEHIND_WORDS = 8;
    /** From this strength on, an English word is so common that it says "this is an English sentence". */
    static int sCommonEnglishStrength = 160;
    /** Points for a word that is known exactly as typed, about what the engine gives for that. */
    private static final int EXACT_SCORE = 1_900_000;
    static double sEnglishThreshold = 0.5;
    // Points taken from suggestions of the language that isn't being written, chosen with tools/scoreboard.
    // For comparison: a word that is known exactly as typed gets about 1,900,000, a good guess 400,000.
    static int sHinglishGuessInEnglish = 400_000;
    static int sHinglishGuessWhenUnknown = 130_000;
    static int sEnglishGuessInHinglish = 100_000;
    /** For a Hinglish word that was typed exactly like that in an English sentence. */
    static int sHinglishExactInEnglish = 1_600_000;
    /** Names are shown when they fit well, but a normal word is more likely. */
    static int sNameGuess = 150_000;

    private enum Language { ENGLISH, HINGLISH, UNKNOWN }

    private final BinaryDictionary mDictionary;
    /** Null if not wanted or not available. */
    private final BinaryDictionary mHinglish;
    /** Spellings that are recognised when typed, but never suggested. Null if not available. */
    private final BinaryDictionary mHinglishSpellings;
    /** Names, places, apps and modern words. Null if not available. */
    private final BinaryDictionary mNames;
    private final ProximityInfo mProximityInfo;
    private final Locale mLocale;
    private boolean mClosed = false;
    private volatile boolean mIsHinglishEnabled = true;

    private SuggestionEngine(final BinaryDictionary dictionary, final BinaryDictionary hinglish,
            final BinaryDictionary hinglishSpellings, final BinaryDictionary names, final ProximityInfo proximityInfo, final Locale locale) {
        mDictionary = dictionary;
        mHinglish = hinglish;
        mHinglishSpellings = hinglishSpellings;
        mNames = names;
        mProximityInfo = proximityInfo;
        mLocale = locale;
    }

    /** Turns Hinglish words on or off. Costs nothing, so it can be set before every request. */
    public void setHinglishEnabled(final boolean isEnabled) {
        mIsHinglishEnabled = isEnabled;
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
        return open(dictFile, null, null, null, locale);
    }

    /**
     * Like {@link #open(File, Locale)}, with extra dictionaries. An extra dictionary that is null or
     * can't be read is left out, the rest keeps working.
     */
    public static SuggestionEngine open(final File dictFile, final File hinglishFile,
            final File hinglishSpellingsFile, final File namesFile, final Locale locale) {
        final BinaryDictionary dictionary = openDictionary(dictFile, locale);
        if (dictionary == null) {
            return null;
        }
        final ProximityInfo proximityInfo = ProximityInfo.createQwerty();
        if (proximityInfo.getNativeProximityInfo() == 0) {
            dictionary.close();
            return null;
        }
        return new SuggestionEngine(dictionary, openDictionary(hinglishFile, locale),
                openDictionary(hinglishSpellingsFile, locale), openDictionary(namesFile, locale), proximityInfo, locale);
    }

    private static BinaryDictionary openDictionary(final File file, final Locale locale) {
        if (!isNativeAvailable() || file == null || !file.isFile()) {
            return null;
        }
        return BinaryDictionary.open(file.getAbsolutePath(), 0, file.length(), locale.toString());
    }

    public synchronized void close() {
        if (mClosed) {
            return;
        }
        mClosed = true;
        mDictionary.close();
        for (final BinaryDictionary dictionary : new BinaryDictionary[] {mHinglish, mHinglishSpellings, mNames}) {
            if (dictionary != null) {
                dictionary.close();
            }
        }
        mProximityInfo.close();
    }

    /** Whether the word is in the dictionary, as typed or in lower case. */
    public synchronized boolean isValidWord(final String word) {
        if (mClosed || word == null || word.isEmpty()) {
            return false;
        }
        return isIn(mDictionary, word) || isIn(mNames, word) || mIsHinglishEnabled
                && (isIn(mHinglish, word) || isIn(mHinglishSpellings, word)) || isNameWithoutCapital(word);
    }

    /** Whether the dictionary has the word, as typed or in lower case. */
    private boolean isIn(final BinaryDictionary dictionary, final String word) {
        if (dictionary == null) {
            return false;
        }
        if (dictionary.getProbability(word) != BinaryDictionary.NOT_A_PROBABILITY) {
            return true;
        }
        final String lower = word.toLowerCase(mLocale);
        return !lower.equals(word)
                && dictionary.getProbability(lower) != BinaryDictionary.NOT_A_PROBABILITY;
    }

    /** People type names in lower case all the time: "satyam" is no spelling mistake. */
    private boolean isNameWithoutCapital(final String word) {
        return mNames != null && mNames.getMaxProbabilityOfExactMatches(word)
                != BinaryDictionary.NOT_A_PROBABILITY;
    }

    /**
     * Which language the text before the typed word is in. Hinglish is full of English words ("phone
     * charge kar"), so a single Hindi word outweighs them, and only very common English words like
     * "the" or "you" count as a sign of an English sentence.
     */
    private Language guessLanguage(final String textBefore) {
        if (mHinglish == null || !mIsHinglishEnabled || textBefore == null || textBefore.isEmpty()) {
            return Language.UNKNOWN;
        }
        final String window = textBefore.substring(Math.max(0, textBefore.length() - CONTEXT_LOOKBEHIND));
        final String[] tokens = window.trim().split("\\s+");
        double english = 0;
        double hinglish = 0;
        double weight = 1;
        for (int i = tokens.length - 1; i >= Math.max(0, tokens.length - LANGUAGE_LOOKBEHIND_WORDS); i--) {
            final String word = trimPunctuation(tokens[i]).toLowerCase(mLocale);
            if (word.isEmpty()) {
                continue;
            }
            final int englishStrength = Math.max(mDictionary.getProbability(word),
                    mDictionary.getMaxProbabilityOfExactMatches(word));
            final int hinglishStrength = Math.max(mHinglish.getProbability(word),
                    mHinglishSpellings == null ? -1 : mHinglishSpellings.getProbability(word));
            // Words of both languages ("main", "do", "so") say nothing.
            if (hinglishStrength > 0 && englishStrength < 120) {
                hinglish += weight;
            } else if (englishStrength >= sCommonEnglishStrength && englishStrength - hinglishStrength >= 20) {
                english += weight;
            } else if (englishStrength > 0 && hinglishStrength < 0) {
                english += weight * 0.3;
            }
            weight *= 0.85;
        }
        if (hinglish > 0 && hinglish * 2 >= english) {
            return Language.HINGLISH;
        }
        return english >= sEnglishThreshold ? Language.ENGLISH : Language.UNKNOWN;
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

    private static int hinglishPenalty(final Language language, final boolean isExact) {
        switch (language) {
            case ENGLISH:
                return isExact ? sHinglishExactInEnglish : sHinglishGuessInEnglish;
            case UNKNOWN:
                return isExact ? 0 : sHinglishGuessWhenUnknown;
            default:
                return 0;
        }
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

        final Language language = guessLanguage(textBeforeWord);
        final List<BinaryDictionary.Result> results = new ArrayList<>();
        BinaryDictionary.Results best = null;
        for (final BinaryDictionary dictionary : new BinaryDictionary[] {mDictionary, mHinglish, mNames}) {
            if (dictionary == null || dictionary == mHinglish && !mIsHinglishEnabled
                    || dictionary != mDictionary && codePoints.length == 0) {
                continue;
            }
            final BinaryDictionary.Results found = dictionary.getSuggestions(codePoints, xs, ys,
                    codePoints.length, mProximityInfo.getNativeProximityInfo(), prevWords,
                    blockOffensive, useFullEditDistance);
            for (final BinaryDictionary.Result result : found.results) {
                final boolean isExact = result.hasFlag(BinaryDictionary.KIND_FLAG_EXACT_MATCH);
                final int penalty = dictionary == mDictionary
                        ? (language == Language.HINGLISH && !isExact ? sEnglishGuessInHinglish : 0)
                        : dictionary == mNames ? (isExact ? 0 : sNameGuess)
                        : hinglishPenalty(language, isExact);
                results.add(new BinaryDictionary.Result(result.word, result.score - penalty,
                        result.kindAndFlags));
            }
            if (best == null || !found.results.isEmpty() && (best.results.isEmpty()
                    || found.results.get(0).score > best.results.get(0).score)) {
                best = found;
            }
        }
        final String lowerTypedWord = typedWord.toLowerCase(mLocale);
        if (mHinglishSpellings != null && mIsHinglishEnabled && !typedWord.isEmpty() && mHinglishSpellings.getProbability(lowerTypedWord)
                != BinaryDictionary.NOT_A_PROBABILITY) {
            results.add(new BinaryDictionary.Result(lowerTypedWord,
                    EXACT_SCORE - hinglishPenalty(language, true),
                    BinaryDictionary.KIND_CORRECTION | BinaryDictionary.KIND_FLAG_EXACT_MATCH));
        }
        results.sort((a, b) -> Integer.compare(b.score, a.score));

        final CapsMode capsMode = typedWord.isEmpty()
                ? (isBeginningOfSentence ? CapsMode.FIRST_LETTER : CapsMode.NONE)
                : getCapsMode(typedWord);
        final Set<String> seen = new LinkedHashSet<>();
        final List<Candidate> candidates = new ArrayList<>();
        for (final BinaryDictionary.Result result : results) {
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
                best.autoCommitFirstWordConfidence);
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
