/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import com.android.inputmethod.keyboard.ProximityInfo;
import com.android.inputmethod.latin.BinaryDictionary;
import com.android.inputmethod.latin.utils.JniUtils;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Word suggestions, next-word predictions and spell checks from the AOSP LatinIME engine and
 * read-only dictionaries: English, and optionally Hinglish and names. All of them are asked for every
 * word, so English and Hinglish can be mixed without switching the language. The words in front of the
 * typed word decide which language gets the benefit of the doubt. On top of that come the user's own words and
 * habits, see {@link PersonalWords}.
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
        /**
         * Whether the typed word is worth offering as it is: it looks like a name or word that isn't known yet, and
         * not like a slip or the beginning of a known word.
         */
        public final boolean isNewWordLikely;
        /** What the typed word should be replaced with when the user goes on to the next word, or null. */
        public final String autocorrection;
        /** Engine confidence for auto-committing the first raw result (used for autocorrect). */
        public final int autoCommitFirstWordConfidence;

        Suggestions(final String typedWord, final boolean isTypedWordValid, final boolean isNewWordLikely,
                final String autocorrection, final List<Candidate> candidates, final int autoCommitFirstWordConfidence) {
            this.typedWord = typedWord;
            this.isTypedWordValid = isTypedWordValid;
            this.isNewWordLikely = isNewWordLikely;
            this.autocorrection = autocorrection;
            this.candidates = candidates;
            this.autoCommitFirstWordConfidence = autoCommitFirstWordConfidence;
        }

        static Suggestions empty(final String typedWord) {
            return new Suggestions(typedWord, false, false, null, Collections.<Candidate>emptyList(), 0);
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
    /** A correction that scores more than this means that an unknown word is probably a slip. */
    static int sLikelyTypoScore = 250_000;
    /** If the best suggestion scores less than this, the typed word itself is offered too. */
    static int sNewWordScore = 330_000;

    // When a word is corrected without asking; chosen with tools/scoreboard/run-autocorrect.sh.
    /** The best suggestion needs at least this score, ... */
    static int sAutocorrectScore = 350_000;
    /** ... more for a word of three letters, ... */
    static int sAutocorrectShort = 50_000;
    /** ... less for each letter after the fourth (at most four count), because long words are easy to recognise, ... */
    static int sAutocorrectLong = 45_000;
    /** ... more if two letters are wrong, ... */
    static int sAutocorrectTwoSlips = 60_000;
    /** ... more if a lower-case word would become a name, ... */
    static int sAutocorrectName = 100_000;
    /** ... and it must be this much better than the second best. */
    static int sAutocorrectMargin = 40_000;
    /** English names at least this common get their capital even outside of an English sentence. */
    static int sCommonNameStrength = 120;

    // How much context and habit move a suggestion, in the same points; chosen with tools/scoreboard.
    /** Points for a word that is e times (2.7 times) likelier at this place. */
    static int sContextPoints = 60_000;
    /** Words less likely than this at this place get no points. */
    static double sUnlikely = 0.0002;
    /** How much of a word's general frequency is taken off its context points, 0 to 1. */
    static double sCommonDiscount = 0.5;
    /** Points for each e-fold of times the user has typed the word. */
    static int sHabitPoints = 40_000;
    /** Points for a word that starts with the typed letters and is likely here, before the points for the context. */
    static int sLikelyCompletion = 300_000;
    /** Points for a word that continues the typed letters instead of changing them. */
    static int sContinuesTyped = 130_000;
    /** How many typed words the starter data is worth against the user's own habit after one, two and three words. */
    static double sPairWeight = 60;
    static double sTripleWeight = 20;
    static double sQuadWeight = 10;
    /** Next words less likely than this aren't worth showing. */
    static double sLeastLikelyShown = 0.004;

    // How a swiped word is chosen; tuned with tools/swipe on swipes that aren't in its test. The path counts as it is.
    /** Worth of one point of a word's strength in a dictionary (0 to 255). */
    static double sSwipeStrength = 0.08;
    /** For each letter. Without it short words win, because fewer letters have to fit. */
    static double sSwipeLetter = 2.4;
    /** Worth of the points for context and habit, for each {@link #sContextPoints}. */
    static double sSwipeContext = 0.9;
    /** Taken from words of the language that isn't being written, and from names. */
    static double sSwipeHinglishInEnglish = 5;
    static double sSwipeHinglishWhenUnknown = 1;
    static double sSwipeEnglishInHinglish = 1;
    static double sSwipeName = 2;
    /** Taken from "FHD" and the like, unless the user has typed it before: the dictionary is full of them. */
    static double sSwipeAbbreviation = 5;
    /** Words that fit the path are looked at down to this place. */
    private static final int SWIPE_MATCHES = 40;

    private enum Language { ENGLISH, HINGLISH, UNKNOWN }

    private final BinaryDictionary mDictionary;
    /** Null if not wanted or not available. */
    private final BinaryDictionary mHinglish;
    /** Spellings that are recognised when typed, but never suggested. Null if not available. */
    private final BinaryDictionary mHinglishSpellings;
    /** Names, places, apps and modern words. Null if not available. */
    private final BinaryDictionary mNames;
    /** "krna", "tmrw": not known as words, but autocorrect must not touch them. Null if not available. */
    private final BinaryDictionary mShortForms;
    /** Words the user got back after a correction. Not corrected again until the app is restarted. */
    private final Set<String> mRejected = new HashSet<>();
    /** Null if not available. */
    private final StarterPairs mStarterPairs;
    private PersonalWords mPersonal = new PersonalWords();
    /** The learned words that are in no other dictionary, so they are completed and corrected like all others. */
    private BinaryDictionary mLearned;
    /** Usual spelling of a Hinglish word -> the one this user prefers. */
    private final Map<String, String> mPreferredSpellings = new HashMap<>();
    /** The text the values below belong to; null if they have to be worked out again. */
    private String mContextText = null;
    private Language mContextLanguage = Language.UNKNOWN;
    /** How likely the word at the current place is a Hinglish one, 0 to 1. */
    private double mContextHinglish = 0;
    private boolean mIsStartOfSentence = false;
    private boolean mIsCapitalizing = true;
    /** Likely words at the current place, in lower case, with their probability. */
    private Map<String, Double> mLikelyWords = Collections.emptyMap();

    /** How much of what the user types is Hinglish, 0 to 1. 0.5 as long as nothing is known. */
    private double mHinglishHabit = 0.5;
    private double mHinglishTyped = 0;
    private double mEnglishTyped = 0;

    /** Null as long as swipe typing isn't set up. */
    private SwipeDecoder mSwipeDecoder;
    private boolean mIsSwipeLearnedOutdated = true;
    /** Held while the dictionaries are read for swiping, so that they aren't closed in the meantime. */
    private final Object mSwipePreparation = new Object();

    private final ProximityInfo mProximityInfo;
    private final Locale mLocale;
    private boolean mClosed = false;
    private volatile boolean mIsHinglishEnabled = true;

    private SuggestionEngine(final BinaryDictionary dictionary, final BinaryDictionary hinglish,
            final BinaryDictionary hinglishSpellings, final BinaryDictionary names, final BinaryDictionary shortForms, final StarterPairs starterPairs,
            final ProximityInfo proximityInfo, final Locale locale) {
        mDictionary = dictionary;
        mHinglish = hinglish;
        mHinglishSpellings = hinglishSpellings;
        mNames = names;
        mShortForms = shortForms;
        mStarterPairs = starterPairs;
        mProximityInfo = proximityInfo;
        mLocale = locale;
        rebuildLearned();
    }

    /** Turns Hinglish words on or off. Costs nothing, so it can be set before every request. */
    public void setHinglishEnabled(final boolean isEnabled) {
        if (mIsHinglishEnabled != isEnabled) {
            synchronized (this) {
                mIsHinglishEnabled = isEnabled;
                mContextText = null;
            }
        }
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
        return open(dictFile, null, null, null, null, null, locale);
    }

    /**
     * Like {@link #open(File, Locale)}, with extra dictionaries. An extra dictionary that is null or
     * can't be read is left out, the rest keeps working.
     */
    public static SuggestionEngine open(final File dictFile, final File hinglishFile,
            final File hinglishSpellingsFile, final File namesFile,
            final File shortFormsFile, final File nextWordsFile, final Locale locale) {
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
                openDictionary(hinglishSpellingsFile, locale), openDictionary(namesFile, locale),
                openDictionary(shortFormsFile, locale),
                StarterPairs.open(nextWordsFile), proximityInfo, locale);
    }

    private static BinaryDictionary openDictionary(final File file, final Locale locale) {
        if (!isNativeAvailable() || file == null || !file.isFile()) {
            return null;
        }
        return BinaryDictionary.open(file.getAbsolutePath(), 0, file.length(), locale.toString());
    }

    public void close() {
        synchronized (mSwipePreparation) {
            closeNow();
        }
    }

    private synchronized void closeNow() {
        if (mClosed) {
            return;
        }
        mClosed = true;
        mDictionary.close();
        for (final BinaryDictionary dictionary : new BinaryDictionary[] {mHinglish, mHinglishSpellings, mNames, mShortForms, mLearned}) {
            if (dictionary != null) {
                dictionary.close();
            }
        }
        mProximityInfo.close();
        if (mSwipeDecoder != null) {
            mSwipeDecoder.close();
            mSwipeDecoder = null;
        }
    }

    /** Whether the word is in the dictionary, as typed or in lower case. */
    public synchronized boolean isValidWord(final String word) {
        if (mClosed || word == null || word.isEmpty()) {
            return false;
        }
        return isInDictionaries(word) || isLearned(TextWords.key(word));
    }

    private boolean isInDictionaries(final String word) {
        return isIn(mDictionary, word) || isIn(mNames, word) || mIsHinglishEnabled
                && (isIn(mHinglish, word) || isIn(mHinglishSpellings, word)) || isNameWithoutCapital(word);
    }

    private boolean isLearned(final String key) {
        final PersonalWords.Entry entry = mPersonal.get(key);
        return entry != null && mPersonal.isLearned(entry);
    }

    // ---------------------------------------------------------------------------------------
    // Learning
    // ---------------------------------------------------------------------------------------

    /**
     * Reads what was learned earlier. Returns false if the file is damaged; the caller should then move it away,
     * learning starts again from nothing.
     */
    public synchronized boolean loadLearned(final File file) {
        PersonalWords loaded = new PersonalWords();
        boolean isGood = true;
        if (file.isFile()) {
            try {
                loaded = PersonalWords.read(file);
            } catch (IOException e) {
                isGood = false;
            }
        }
        mPersonal = loaded;
        resetHinglishHabit();
        mPreferredSpellings.clear();
        for (final Map.Entry<String, PersonalWords.Entry> e : mPersonal.words().entrySet()) {
            e.getValue().isNew = !isInDictionaries(e.getKey());
            updateHinglishHabit(languageOf(e.getKey()), Math.min(20, mPersonal.timesTyped(e.getKey())));
            updatePreferredSpelling(e.getKey());
        }
        rebuildLearned();
        return isGood;
    }

    /** The content for {@link #saveLearned}, or null if nothing changed since the last call. */
    public synchronized String takeLearnedChanges() {
        return mPersonal.takeChanges();
    }

    public static void saveLearned(final File file, final String content) throws IOException {
        PersonalWords.write(file, content);
    }

    /** Learns the words of [text] that begin at [from] or later. See {@link TypedText.Learner}. */
    public synchronized void learn(final String text, final int from, final boolean isFromStart) {
        if (mClosed) {
            return;
        }
        for (final TextWords.Word word : new TextWords(text, isFromStart).words) {
            if (word.start < from) {
                continue;
            }
            final String key = TextWords.key(word.text);
            final boolean isNew = !isInDictionaries(word.text);
            if (isNew && !isWorthLearning(key)) {
                continue;
            }
            final boolean isFirst = mPersonal.learn(word, usualForm(key));
            final PersonalWords.Entry entry = mPersonal.get(key);
            entry.isNew = isNew;
            updateHinglishHabit(isNew ? null : languageOf(key), 1);
            if (isNew) {
                if (isFirst) {
                    entry.isLikelyTypo = isLikelyTypo(word.text);
                }
                if (mRejected.contains(key)) {
                    // Taken back after a correction and still there: it is a word.
                    keepWord(word.text);
                } else {
                    addToLearned(entry);
                }
            }
            updatePreferredSpelling(key);
        }
        if (mPersonal.trim()) {
            rebuildLearned();
        }
        mContextText = null;
    }

    /** No single letters, and no "haaaaan" or "hahahaha", which are never written the same way twice. */
    private static boolean isWorthLearning(final String key) {
        if (key.length() < 2) {
            return false;
        }
        for (int i = 2; i < key.length(); i++) {
            if (key.charAt(i) == key.charAt(i - 1) && key.charAt(i) == key.charAt(i - 2)
                    || i >= 5 && key.regionMatches(i - 1, key, i - 3, 2) && key.regionMatches(i - 3, key, i - 5, 2)) {
                return false;
            }
        }
        return true;
    }

    /** Whether the engine is so sure of another word that this is more likely a slip than a new word. */
    private boolean isLikelyTypo(final String word) {
        for (final Candidate candidate : query(word, "", 1, false, false, null).candidates) {
            return candidate.score > sLikelyTypoScore && candidate.word.length() >= word.length() - 1
                    && candidate.word.length() <= word.length() + 1 && candidate.word.indexOf(' ') < 0;
        }
        return false;
    }

    /** How dictionaries write the word, or null if they don't know better than lower case. */
    private String usualForm(final String key) {
        final String form = mStarterPairs == null ? null : mStarterPairs.form(key);
        if (form != null) {
            return form;
        }
        if (mDictionary.getProbability(key) == BinaryDictionary.NOT_A_PROBABILITY && key.length() > 1) {
            final String capital = capitalize(key);
            if (mDictionary.getProbability(capital) != BinaryDictionary.NOT_A_PROBABILITY
                    || mNames != null && mNames.getProbability(capital) != BinaryDictionary.NOT_A_PROBABILITY) {
                return capital;
            }
        }
        return null;
    }

    private void updatePreferredSpelling(final String key) {
        final String usual = mStarterPairs == null ? key : mStarterPairs.usualSpelling(key);
        if (usual.equals(key)) {
            final String preferred = mPreferredSpellings.get(key);
            if (preferred != null && mPersonal.timesTyped(preferred) <= mPersonal.timesTyped(key)) {
                mPreferredSpellings.remove(key);
            }
            return;
        }
        final String rival = mPreferredSpellings.getOrDefault(usual, usual);
        final double times = mPersonal.timesTyped(key);
        if (times >= 2.5 && times > mPersonal.timesTyped(rival) && !mPersonal.isBlocked(key)) {
            mPreferredSpellings.put(usual, key);
        }
    }

    /** Counts which language the user's own words are from. Words of both languages say nothing. */
    private void updateHinglishHabit(final Boolean isHinglish, final double times) {
        if (isHinglish == null) {
            return;
        }
        final double fading = Math.pow(0.998, times); // Looks back over about 500 such words.
        mHinglishTyped = mHinglishTyped * fading + (isHinglish ? times : 0);
        mEnglishTyped = mEnglishTyped * fading + (isHinglish ? 0 : times);
        // As if 20 words of each had been typed, so that the first message doesn't decide.
        mHinglishHabit = (mHinglishTyped + 20) / (mHinglishTyped + mEnglishTyped + 40);
    }

    private void resetHinglishHabit() {
        mHinglishTyped = 0;
        mEnglishTyped = 0;
        mHinglishHabit = 0.5;
    }

    /** True for a Hinglish word, false for an English one, null for one that could be either. */
    private Boolean languageOf(final String key) {
        if (mHinglish == null) {
            return null;
        }
        final int english = mDictionary.getProbability(key);
        final boolean isHinglish = isIn(mHinglish, key) || isIn(mHinglishSpellings, key);
        if (isHinglish && english < 100) {
            return true;
        }
        return !isHinglish && english >= 100 ? false : null;
    }

    private void addToLearned(final PersonalWords.Entry entry) {
        if (mLearned == null || !mPersonal.isLearned(entry)) {
            return;
        }
        mIsSwipeLearnedOutdated = true;
        mLearned.addWord(entry.form, learnedStrength(entry), false);
    }

    private int learnedStrength(final PersonalWords.Entry entry) {
        return (int) Math.min(200, 130 + 15 * Math.log(1 + mPersonal.timesTyped(TextWords.key(entry.form))));
    }

    private void rebuildLearned() {
        mIsSwipeLearnedOutdated = true;
        if (mLearned != null) {
            mLearned.close();
        }
        mLearned = isNativeAvailable() ? BinaryDictionary.createInMemory(mLocale.toString()) : null;
        for (final PersonalWords.Entry entry : mPersonal.words().values()) {
            if (entry.isNew) {
                addToLearned(entry);
            }
        }
        mContextText = null;
    }

    /** The user said that this is a word: it is known from now on, however often it was typed. */
    public synchronized void keepWord(final String word) {
        if (mClosed || word.length() < 2 || !isPlainWord(word)) {
            return;
        }
        final PersonalWords.Entry entry = mPersonal.keep(word);
        entry.isNew = !isInDictionaries(word);
        if (entry.isNew) {
            addToLearned(entry);
        }
        mContextText = null;
    }

    private static boolean isPlainWord(final String word) {
        final List<TextWords.Word> words = new TextWords(word, true).words;
        return words.size() == 1 && words.get(0).text.length() == word.length();
    }

    /** Whether the first word of a sentence is suggested with a capital letter. */
    public synchronized void setCapitalizing(final boolean isCapitalizing) {
        mIsCapitalizing = isCapitalizing;
    }

    /** The user took a correction back: leave this word alone, and learn it if it stays in the text. */
    public synchronized void rejectCorrection(final String typedWord) {
        mRejected.add(TextWords.key(typedWord));
    }

    /**
     * What to replace the typed word with, or null. A wrong correction is worse than none, so there has to be exactly one
     * good candidate, and everything people write on purpose is left alone: names, short forms, "yaaar", "OTP".
     */
    private String findAutocorrection(final String typed, final boolean isValid, final boolean isStartOfSentence,
            final List<BinaryDictionary.Result> results) {
        final String key = TextWords.key(typed);
        if (key.equals("i")) {
            return typed.equals("i") && mContextLanguage != Language.HINGLISH && !mRejected.contains(key) ? "I" : null;
        }
        if (isValid || typed.length() < 2 || !isPlainWord(typed) || mRejected.contains(key) || mPersonal.isBlocked(key)) {
            return null;
        }
        final PersonalWords.Entry entry = mPersonal.get(key);
        if (entry != null && !entry.isLikelyTypo) {
            return null; // Typed before and left like that.
        }
        final boolean isCapital = Character.isUpperCase(typed.charAt(0));
        if (isCapital && !isStartOfSentence || !typed.substring(1).equals(key.substring(1))) {
            return null; // Probably a name, or something like "iPhone" and "OTP".
        }
        BinaryDictionary.Result best = null;
        BinaryDictionary.Result second = null;
        for (final BinaryDictionary.Result result : results) {
            final int kind = result.getKind();
            if (kind == BinaryDictionary.KIND_BLACKLIST || result.word.isEmpty()) {
                continue;
            }
            if (best == null) {
                best = result;
            } else if (!result.word.equalsIgnoreCase(best.word)) {
                second = result;
                break;
            }
        }
        if (best == null || best.word.indexOf(' ') >= 0 || isIn(mShortForms, key)) {
            return null;
        }
        final String bestKey = TextWords.key(best.word);
        final String correction = isCapital ? capitalize(best.word) : best.word;
        if (bestKey.equals(key)) {
            // Only the capital is missing. "friday" -> "Friday", but never "wo" -> "WO".
            final boolean isAcronym = best.word.equals(best.word.toUpperCase(mLocale));
            final boolean isSure = mContextLanguage == Language.ENGLISH
                    || mDictionary.getProbability(best.word) >= sCommonNameStrength;
            return !isAcronym && isSure && key.length() > 2 && !correction.equals(typed) ? correction : null;
        }
        if (best.getKind() == BinaryDictionary.KIND_WHITELIST) {
            // "dont" -> "don't". The dictionary has others ("un" -> "in") that are wrong for Hinglish.
            return bestKey.replace("'", "").equals(key) ? correction : null;
        }
        final int length = key.length();
        if (length < 3 || !hasVowel(key) || isLengthened(key)
                || bestKey.length() > length + 1 && bestKey.startsWith(key)) {
            return null;
        }
        final int slips = editDistance(key, bestKey);
        final int needed = sAutocorrectScore + (length == 3 ? sAutocorrectShort : 0)
                - sAutocorrectLong * Math.min(4, Math.max(0, length - 4)) + (slips > 1 ? sAutocorrectTwoSlips : 0)
                + (Character.isUpperCase(best.word.charAt(0)) ? sAutocorrectName : 0);
        final int margin = second == null ? Integer.MAX_VALUE : best.score - second.score;
        if (best.score < needed || margin < sAutocorrectMargin
                || slips > (length < 5 ? 1 : 2)) {
            return null;
        }
        return correction;
    }

    private static boolean hasVowel(final String key) {
        for (int i = 0; i < key.length(); i++) {
            if ("bcdfghjklmnpqrstvwxz".indexOf(key.charAt(i)) < 0) {
                return true;
            }
        }
        return false;
    }

    /** "yaa", "bhaiyaa", "plzz", "sooo": the last letter is repeated for effect. */
    private boolean isLengthened(final String key) {
        int end = key.length();
        while (end > 1 && key.charAt(end - 1) == key.charAt(end - 2)) {
            end--;
        }
        return end < key.length() && (key.length() - end > 1 || isInDictionaries(key.substring(0, end)));
    }

    /** Number of missing, added, wrong and swapped letters between two words. */
    static int editDistance(final String a, final String b) {
        final int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            for (int j = 0; j <= b.length(); j++) {
                if (i == 0 || j == 0) {
                    d[i][j] = i + j;
                    continue;
                }
                d[i][j] = Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1,
                        d[i - 1][j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }

    /** Takes a word out of the suggestions for good (until it is typed in full a few times) and forgets it. */
    public synchronized void removeWord(final String word) {
        final String key = TextWords.key(word);
        mPersonal.block(key);
        mPreferredSpellings.values().remove(key);
        rebuildLearned();
    }

    /** Forgets everything that was learned, removed words included. */
    public synchronized void clearLearned() {
        mPersonal.clear();
        mPreferredSpellings.clear();
        resetHinglishHabit();
        rebuildLearned();
    }

    /** How many different words are remembered. */
    public synchronized int learnedWordCount() {
        return mPersonal.words().size();
    }

    private boolean isPossiblyOffensive(final String key) {
        return mDictionary.isPossiblyOffensive(key) || mHinglish != null && mHinglish.isPossiblyOffensive(key)
                || mHinglishSpellings != null && mHinglishSpellings.isPossiblyOffensive(key);
    }

    /** Works out the language and the likely words for the place after [textBefore]. */
    private void updateContext(final String textBefore) {
        final String text = textBefore == null ? "" : textBefore;
        if (text.equals(mContextText)) {
            return;
        }
        mContextLanguage = guessLanguage(text);
        final int from = Math.max(0, text.length() - CONTEXT_LOOKBEHIND);
        final TextWords.Context context = new TextWords(text.substring(from), from == 0).end;
        mIsStartOfSentence = TextWords.START.equals(context.previous);
        final Map<String, Double> likely = new HashMap<>();
        if (mStarterPairs != null) {
            final double hinglish = mIsHinglishEnabled ? hinglishShare(context) : 0;
            mContextHinglish = hinglish;
            mStarterPairs.addTo(likely, StarterPairs.ENGLISH, context, 1 - hinglish);
            mStarterPairs.addTo(likely, StarterPairs.HINGLISH, context, hinglish);
            if (!mIsHinglishEnabled) {
                likely.keySet().removeIf(mStarterPairs::isOnlyHinglish);
            }
        }
        mPersonal.mixInto(likely, context, sPairWeight, sTripleWeight, sQuadWeight);
        for (final Map.Entry<String, String> spelling : mPreferredSpellings.entrySet()) {
            final Double p = likely.remove(spelling.getKey());
            if (p != null) {
                likely.merge(spelling.getValue(), p, Double::sum);
            }
        }
        likely.keySet().removeIf(mPersonal::isBlocked);
        mLikelyWords = likely;
        mContextText = text;
    }

    /** How likely the next word is a Hinglish one, 0 to 1. */
    private double hinglishShare(final TextWords.Context context) {
        // Before the first clear word, "main" or "to" can still be told apart by how common they are in each language.
        double odds = mContextLanguage == Language.HINGLISH ? 9 : mContextLanguage == Language.ENGLISH ? 0.03
                : Math.max(0.1, Math.min(10, mHinglishHabit / (1 - mHinglishHabit)));
        final double most = mContextLanguage == Language.UNKNOWN ? 30 : 3;
        for (final String word : new String[] {context.previous, context.beforePrevious}) {
            if (word != null && !word.isEmpty()) {
                final double english = mStarterPairs.howCommon(word, StarterPairs.ENGLISH);
                final double hinglish = mStarterPairs.howCommon(word, StarterPairs.HINGLISH);
                if (english > 0 && hinglish > 0) {
                    odds *= Math.max(1 / most, Math.min(most, hinglish / english));
                }
            }
        }
        return odds / (1 + odds);
    }

    /** Points for a word that fits the words before it, and for one the user types often. */
    private int contextAndHabitPoints(final String key) {
        final Double p = mLikelyWords.get(key);
        double points = 0;
        if (p != null && p > sUnlikely) {
            // The engine's score already counts how common a word is, so that part is taken off again.
            final double common = mStarterPairs == null ? 0 : mContextHinglish * mStarterPairs.howCommon(key, StarterPairs.HINGLISH)
                    + (1 - mContextHinglish) * mStarterPairs.howCommon(key, StarterPairs.ENGLISH);
            points = Math.max(0, sContextPoints * (Math.log(p / sUnlikely) - sCommonDiscount * Math.log(Math.max(1, common / sUnlikely))));
        }
        points += sHabitPoints * Math.log(1 + Math.min(1000, mPersonal.timesTyped(key)));
        return (int) points;
    }

    /** How a word is written in the suggestions: the user's way, else the usual way. */
    private String formOf(final String key) {
        final PersonalWords.Entry entry = mPersonal.get(key);
        if (entry != null && entry.formVotes > 1) {
            return entry.form;
        }
        final String usual = usualForm(key);
        return usual != null ? usual : entry != null ? entry.form : key;
    }

    private Suggestions predict(final int maxResults, final boolean blockOffensive, final boolean isStartOfSentence) {
        final List<Map.Entry<String, Double>> likely = new ArrayList<>(mLikelyWords.entrySet());
        likely.sort((a, b) -> {
            final int order = Double.compare(b.getValue(), a.getValue());
            return order != 0 ? order : a.getKey().compareTo(b.getKey());
        });
        final List<Candidate> candidates = new ArrayList<>();
        for (final Map.Entry<String, Double> e : likely) {
            if (candidates.size() >= maxResults || e.getValue() < sLeastLikelyShown) {
                break;
            }
            if (blockOffensive && isPossiblyOffensive(e.getKey())) {
                continue;
            }
            final String form = formOf(e.getKey());
            candidates.add(new Candidate(isStartOfSentence ? capitalize(form) : form,
                    (int) (1_000_000 * e.getValue()), BinaryDictionary.KIND_PREDICTION));
        }
        return new Suggestions("", false, false, null, candidates, 0);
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
        return suggest(typedWord, textBeforeWord, maxResults, blockOffensive, null);
    }

    /** Like above. [taps] says where the finger hit the keys, null if that isn't known. */
    public synchronized Suggestions suggest(final String typedWord, final String textBeforeWord,
            final int maxResults, final boolean blockOffensive, final Taps.Offsets taps) {
        return query(typedWord, textBeforeWord, maxResults, blockOffensive,
                false /* useFullEditDistance */, taps);
    }

    /**
     * Spell-check style lookup: like suggest(), but searches more distant corrections.
     */
    public synchronized Suggestions spell(final String word, final String textBeforeWord,
            final int maxResults, final boolean blockOffensive) {
        return query(word, textBeforeWord, maxResults, blockOffensive,
                true /* useFullEditDistance */, null);
    }

    // ---------------------------------------------------------------------------------------
    // Swiping
    // ---------------------------------------------------------------------------------------

    /**
     * Gets ready for {@link #swipe}. Takes a moment, and only holds the engine up at the very end.
     *
     * @param model the network, as written by tools/swipe/convert.py
     * @return whether swiping works now
     */
    public boolean prepareSwipe(final byte[] model) {
        synchronized (mSwipePreparation) {
            synchronized (this) {
                if (mClosed || mSwipeDecoder != null) {
                    return !mClosed;
                }
            }
            final SwipeDecoder decoder = SwipeDecoder.create(model);
            if (decoder == null) {
                return false;
            }
            decoder.addDictionary(mDictionary, SWIPE_ENGLISH);
            decoder.addDictionary(mHinglish, SWIPE_HINGLISH);
            decoder.addDictionary(mNames, SWIPE_NAMES);
            decoder.finish();
            synchronized (this) {
                mSwipeDecoder = decoder;
            }
            return true;
        }
    }

    public synchronized boolean isSwipeReady() {
        return mSwipeDecoder != null;
    }

    /**
     * The words a swipe can mean, the likeliest first.
     *
     * @param textBefore the text in front of the swiped word
     */
    public synchronized List<String> swipe(final SwipePath path, final String textBefore, final int maxResults,
            final boolean blockOffensive) {
        final List<String> words = new ArrayList<>();
        if (mClosed || mSwipeDecoder == null || path.x.length == 0) {
            return words;
        }
        if (mIsSwipeLearnedOutdated) {
            setSwipeLearned();
        }
        updateContext(textBefore);
        final List<SwipeDecoder.Match> matches = mSwipeDecoder.decode(path, SWIPE_MATCHES);
        final Map<SwipeDecoder.Match, Double> scores = new HashMap<>();
        for (final SwipeDecoder.Match match : matches) {
            final String key = TextWords.key(match.word);
            final boolean isRare = isAbbreviation(match.word) && mPersonal.timesTyped(key) < 1;
            scores.put(match, match.fit + sSwipeStrength * match.strength + sSwipeLetter * lettersIn(match.word)
                    - swipePenalty(match.source) - (isRare ? sSwipeAbbreviation : 0)
                    + sSwipeContext * contextAndHabitPoints(key) / sContextPoints);
        }
        matches.sort((a, b) -> {
            final int order = Double.compare(scores.get(b), scores.get(a));
            return order != 0 ? order : a.word.compareTo(b.word);
        });
        final Set<String> seen = new HashSet<>();
        for (final SwipeDecoder.Match match : matches) {
            if (words.size() >= maxResults) {
                break;
            }
            final String key = TextWords.key(match.word);
            if (match.source == SWIPE_HINGLISH && !mIsHinglishEnabled || mPersonal.isBlocked(key)
                    || blockOffensive && isPossiblyOffensive(key) || !seen.add(key)) {
                continue;
            }
            final PersonalWords.Entry entry = mPersonal.get(key);
            words.add(entry != null && entry.formVotes > 1 ? entry.form : match.word);
        }
        return words;
    }

    // Numbers for the dictionaries, so that a found word says where it is from.
    private static final int SWIPE_ENGLISH = 0;
    private static final int SWIPE_HINGLISH = 1;
    private static final int SWIPE_NAMES = 2;
    private static final int SWIPE_LEARNED = 3;

    private static int lettersIn(final String word) {
        int count = 0;
        for (int i = 0; i < word.length(); i++) {
            if (Character.isLetter(word.charAt(i))) {
                count++;
            }
        }
        return count;
    }

    /** "TV", "TVs" and "TV's", but not "I'm"; also what has no vowel, like "km" and "hn". */
    private static boolean isAbbreviation(final String word) {
        if (word.length() > 1 && Character.isUpperCase(word.charAt(0)) && Character.isUpperCase(word.charAt(1))) {
            return true;
        }
        for (int i = 0; i < word.length(); i++) {
            // Letters with accents are vowels too, nearly always.
            if ("aeiouyAEIOUY".indexOf(word.charAt(i)) >= 0 || word.charAt(i) >= 0x80) {
                return false;
            }
        }
        return true;
    }

    private double swipePenalty(final int source) {
        switch (source) {
            case SWIPE_ENGLISH:
                return mContextLanguage == Language.HINGLISH ? sSwipeEnglishInHinglish : 0;
            case SWIPE_HINGLISH:
                return mContextLanguage == Language.ENGLISH ? sSwipeHinglishInEnglish
                        : mContextLanguage == Language.UNKNOWN ? sSwipeHinglishWhenUnknown * 2 * (1 - mHinglishHabit) : 0;
            case SWIPE_NAMES:
                return sSwipeName;
            default:
                return 0;
        }
    }

    private void setSwipeLearned() {
        final List<String> words = new ArrayList<>();
        final List<Integer> strengths = new ArrayList<>();
        for (final PersonalWords.Entry entry : mPersonal.words().values()) {
            if (entry.isNew && mPersonal.isLearned(entry)) {
                words.add(entry.form);
                strengths.add(learnedStrength(entry));
            }
        }
        mSwipeDecoder.setLearned(words, strengths, SWIPE_LEARNED);
        mIsSwipeLearnedOutdated = false;
    }

    /** For tests: the language the engine assumes after this text. */
    String guess(final String textBefore) {
        updateContext(textBefore);
        return mContextLanguage.name();
    }

    private int hinglishPenalty(final Language language, final boolean isExact) {
        switch (language) {
            case ENGLISH:
                return isExact ? sHinglishExactInEnglish : sHinglishGuessInEnglish;
            case UNKNOWN:
                // Somebody who mostly writes English gets English first, and the other way round.
                return isExact ? 0 : (int) (sHinglishGuessWhenUnknown + (0.5 - mHinglishHabit) * 2
                        * (mHinglishHabit < 0.5 ? sHinglishGuessInEnglish - sHinglishGuessWhenUnknown : sHinglishGuessWhenUnknown));
            default:
                return 0;
        }
    }

    private Suggestions query(final String rawTypedWord, final String textBeforeWord,
            final int maxResults, final boolean blockOffensive,
            final boolean useFullEditDistance, final Taps.Offsets taps) {
        final String typedWord = stripTrailingSingleQuotes(rawTypedWord == null ? "" : rawTypedWord);
        if (mClosed || maxResults <= 0 || typedWord.isEmpty() && rawTypedWord != null && !rawTypedWord.isEmpty()) {
            return Suggestions.empty(typedWord);
        }
        final int[] codePoints = typedWord.codePoints().toArray();
        if (codePoints.length > BinaryDictionary.MAX_WORD_LENGTH) {
            return Suggestions.empty(typedWord);
        }
        final String[] prevWords = parsePrevWords(textBeforeWord);
        final boolean isBeginningOfSentence = prevWords.length > 0 && prevWords[0].isEmpty();
        updateContext(textBeforeWord);
        if (codePoints.length == 0) {
            return predict(maxResults, blockOffensive,
                    mIsCapitalizing && (isBeginningOfSentence || mIsStartOfSentence));
        }

        // Without real touch points use the centre of the letter's QWERTY key, so the engine still knows which keys
        // are neighbours. Real taps are given relative to their key, so this works for every size of keyboard.
        final int[] xs = new int[codePoints.length];
        final int[] ys = new int[codePoints.length];
        for (int i = 0; i < codePoints.length; i++) {
            final ProximityInfo.KeyRect key =
                    mProximityInfo.findKey(Character.toLowerCase(codePoints[i]));
            xs[i] = key != null ? key.centerX() : BinaryDictionary.NOT_A_COORDINATE;
            ys[i] = key != null ? key.centerY() : BinaryDictionary.NOT_A_COORDINATE;
            if (key != null && taps != null && taps.x.length == codePoints.length) {
                xs[i] = Math.max(0, Math.min(999, xs[i] + Math.round(taps.x[i] * key.width)));
                ys[i] = Math.max(0, Math.min(449, ys[i] + Math.round(taps.y[i] * key.height)));
            }
        }

        final Language language = mContextLanguage;
        final String lowerTypedWord = typedWord.toLowerCase(mLocale);
        final List<BinaryDictionary.Result> results = new ArrayList<>();
        BinaryDictionary.Results best = null;
        for (final BinaryDictionary dictionary : new BinaryDictionary[] {mDictionary, mHinglish, mNames, mLearned}) {
            if (dictionary == null || dictionary == mHinglish && !mIsHinglishEnabled) {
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
                        : dictionary == mLearned ? 0
                        : hinglishPenalty(language, isExact);
                final String key = TextWords.key(result.word);
                if (mPersonal.isBlocked(key) && !key.equals(lowerTypedWord)) {
                    continue;
                }
                results.add(new BinaryDictionary.Result(result.word,
                        result.score - penalty + contextAndHabitPoints(key)
                                + (key.length() > lowerTypedWord.length() && key.startsWith(lowerTypedWord) ? sContinuesTyped : 0),
                        result.kindAndFlags));
            }
            if (best == null || !found.results.isEmpty() && (best.results.isEmpty()
                    || found.results.get(0).score > best.results.get(0).score)) {
                best = found;
            }
        }
        for (final Map.Entry<String, Double> e : mLikelyWords.entrySet()) {
            final String key = e.getKey();
            if (key.length() > lowerTypedWord.length() && key.startsWith(lowerTypedWord)
                    && e.getValue() > sLeastLikelyShown && !(blockOffensive && isPossiblyOffensive(key))) {
                results.add(new BinaryDictionary.Result(formOf(key),
                        sLikelyCompletion + sContinuesTyped + contextAndHabitPoints(key), BinaryDictionary.KIND_COMPLETION));
            }
        }
        if (mHinglishSpellings != null && mIsHinglishEnabled && mHinglishSpellings.getProbability(lowerTypedWord)
                != BinaryDictionary.NOT_A_PROBABILITY) {
            results.add(new BinaryDictionary.Result(lowerTypedWord,
                    EXACT_SCORE - hinglishPenalty(language, true),
                    BinaryDictionary.KIND_CORRECTION | BinaryDictionary.KIND_FLAG_EXACT_MATCH));
        }
        results.sort((a, b) -> Integer.compare(b.score, a.score));

        final CapsMode capsMode = getCapsMode(typedWord);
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
        final boolean typedValid = isValidWord(typedWord);
        final boolean isNewWordLikely = !typedValid && codePoints.length >= 3 && isPlainWord(typedWord)
                && (candidates.isEmpty() || candidates.get(0).score < sNewWordScore);
        return new Suggestions(typedWord, typedValid, isNewWordLikely,
                findAutocorrection(typedWord, typedValid, isBeginningOfSentence || mIsStartOfSentence, results), candidates,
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
            case FIRST_LETTER:
                return capitalize(word);
            default:
                return word;
        }
    }

    private static String capitalize(final String word) {
        if (word.isEmpty()) {
            return word;
        }
        final int first = word.codePointAt(0);
        return new String(Character.toChars(Character.toTitleCase(first))) + word.substring(Character.charCount(first));
    }
}
