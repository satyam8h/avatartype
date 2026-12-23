/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

import com.android.inputmethod.latin.utils.JniUtils;
import com.avatartype.latinime.SuggestionEngine;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Desktop regression test for the suggestion engine: loads the host-built native library and
 * the real English dictionary, checks known corrections and prints timings. Exit code 0 = pass.
 * Run it with tools/latinime-hosttest/run.sh.
 */
public final class HostTest {
    private static final List<String> failures = new ArrayList<>();

    private static List<String> words(final SuggestionEngine.Suggestions s) {
        final List<String> out = new ArrayList<>();
        for (final SuggestionEngine.Candidate c : s.candidates) {
            out.add(c.word);
        }
        return out;
    }

    /** Expects [expected] among the first [topN] suggestions for [typed]. */
    private static void expect(final SuggestionEngine engine, final String before,
            final String typed, final String expected, final int topN) {
        final long t0 = System.nanoTime();
        final SuggestionEngine.Suggestions s = engine.suggest(typed, before, 8, true);
        final long micros = (System.nanoTime() - t0) / 1000;
        final List<String> got = words(s);
        final int rank = got.indexOf(expected);
        final boolean ok = rank >= 0 && rank < topN;
        System.out.printf("%s %-14s %-12s -> %-10s rank %-2s %5d us  %s%n", ok ? "PASS" : "FAIL",
                "[" + before + "]", "'" + typed + "'", expected,
                rank >= 0 ? String.valueOf(rank + 1) : "-", micros, got);
        if (!ok) {
            failures.add(typed + " -> " + expected);
        }
    }

    /** Previous words as text, with the beginning-of-sentence marker shown as <S>. */
    private static String prev(final String textBefore) {
        final String[] words = SuggestionEngine.parsePrevWords(textBefore);
        for (int i = 0; i < words.length; i++) {
            if (words[i].isEmpty()) {
                words[i] = "<S>";
            }
        }
        return Arrays.toString(words);
    }

    private static void expectEquals(final String what, final Object expected, final Object actual) {
        final boolean ok = expected.equals(actual);
        System.out.printf("%s %s: expected %s, got %s%n", ok ? "PASS" : "FAIL", what, expected, actual);
        if (!ok) {
            failures.add(what);
        }
    }

    public static void main(final String[] args) {
        if (!JniUtils.loadNativeLibrary()) {
            System.out.println("FAIL native library: " + JniUtils.getLoadError());
            System.exit(1);
        }
        final SuggestionEngine engine = SuggestionEngine.open(new File(args[0]), Locale.ENGLISH);
        if (engine == null) {
            System.out.println("FAIL could not open dictionary " + args[0]);
            System.exit(1);
        }

        // Typos
        expect(engine, "", "teh", "the", 1);
        expect(engine, "", "keybaord", "keyboard", 1);
        expect(engine, "", "recieve", "receive", 1);
        expect(engine, "", "dont", "don't", 1);
        expect(engine, "", "im", "I'm", 1);
        expect(engine, "", "helo", "hello", 5);
        expect(engine, "", "Thsi", "This", 1);
        expect(engine, "See you ", "tomo", "tomorrow", 1);
        // Completions and valid words
        expect(engine, "", "hello", "hello", 1);
        expect(engine, "", "WHAT", "WHAT", 1);
        expect(engine, "", "th", "the", 3);
        // Names that aren't in the dictionary: nothing far-fetched should be shown
        expectEquals("no junk for 'xyzzyq'", 0, engine.suggest("xyzzyq", "", 8, true).candidates.size());

        // Previous-word context parsing
        expectEquals("prev words 'Hi there. How are '", "[are, How, <S>]", prev("Hi there. How are "));
        expectEquals("prev words at start of field", "[<S>]", prev(""));
        expectEquals("prev words 'Hello, my '", "[my, Hello]", prev("Hello, my "));
        expectEquals("prev words 'I am '", "[am, I, <S>]", prev("I am "));
        expectEquals("prev words 'call me at 5 '", "[]", prev("call me at 5 "));
        expectEquals("isValidWord(Hello)", true, engine.isValidWord("Hello"));
        expectEquals("isValidWord(xqzt)", false, engine.isValidWord("xqzt"));

        // English, Hinglish and names together
        final File dir = new File(args[0]).getParentFile();
        final SuggestionEngine mixed = SuggestionEngine.open(new File(args[0]), new File(dir, "hinglish.dict"),
                new File(dir, "hinglish_spellings.dict"), new File(dir, "names.dict"), new File(dir, "short_forms.dict"), new File(dir, "next_words.bin"), Locale.ENGLISH);
        // On an empty line this could be "the" or "yeh" (t is next to y); LearnTest checks that habit decides.
        expect(mixed, "", "teh", "the", 2);
        expect(mixed, "I saw ", "teh", "the", 1);
        expect(mixed, "", "recieve", "receive", 1);
        expect(mixed, "", "lekin", "lekin", 1);
        expect(mixed, "mujhe ", "nahii", "nahii", 1);
        expect(mixed, "kal ", "subha", "subha", 1);
        expect(mixed, "mujhe ", "kuhc", "kuch", 1);
        expect(mixed, "main ghar ja ", "rhaa", "raha", 3);
        expect(mixed, "", "Lekin", "Lekin", 1);
        expect(mixed, "", "whatsapp", "WhatsApp", 1);
        expect(mixed, "", "satyam", "Satyam", 1);
        expect(mixed, "I will do it for ", "thi", "this", 1);
        expectEquals("isValidWord(satyam)", true, mixed.isValidWord("satyam"));
        expectEquals("isValidWord(krna)", true, mixed.isValidWord("krna"));
        expectEquals("isValidWord(xqzt), mixed", false, mixed.isValidWord("xqzt"));
        expectEquals("offensive word isn't suggested", false,
                words(mixed.suggest("chutiy", "", 8, true)).contains("chutiya"));
        mixed.setHinglishEnabled(false);
        expectEquals("isValidWord(krna), Hinglish off", false, mixed.isValidWord("krna"));
        expectEquals("lekin, Hinglish off", false, words(mixed.suggest("lekin", "", 8, true)).contains("lekin"));
        mixed.close();
        final SuggestionEngine partial = SuggestionEngine.open(new File(args[0]), new File("missing"), null, null, null, null, Locale.ENGLISH);
        expect(partial, "", "teh", "the", 1);
        partial.close();

        final long t0 = System.nanoTime();
        for (int i = 0; i < 500; i++) {
            engine.suggest("keyboar", "my new ", 8, true);
        }
        System.out.printf("INFO average suggest time: %.2f ms%n", (System.nanoTime() - t0) / 1e6 / 500);
        engine.close();

        if (!failures.isEmpty()) {
            System.out.println("FAILED: " + failures);
            System.exit(2);
        }
        System.out.println("ALL PASSED");
    }
}
