/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/**
 * Runs swipes through the engine, the same code as in the app, and counts how often the meant word comes first or is
 * among the first four. Usage: SwipeTest ASSETS SWIPES.tsv [--no-context] [--misses] [--gate] [setting=value ...]
 * With --gate it also checks learned words, and fails if fewer swipes are right than the limits below.
 */
public final class SwipeTest {
    // A little below what was reached (89.8 and 94.1), because the C++ compiler may round differently.
    private static final double MIN_FIRST = 89;
    private static final double MIN_FOUR = 93.5;

    static SuggestionEngine open(final File assets) throws Exception {
        final File dict = new File(assets, "dict/latinime");
        final SuggestionEngine engine = SuggestionEngine.open(new File(dict, "main_en.dict"), new File(dict, "hinglish.dict"),
                new File(dict, "hinglish_spellings.dict"), new File(dict, "names.dict"), new File(dict, "short_forms.dict"),
                new File(dict, "next_words.bin"), Locale.ENGLISH);
        final long start = System.nanoTime();
        if (!engine.prepareSwipe(Files.readAllBytes(new File(assets, "swipe/encoder.bin").toPath()))) {
            throw new IllegalStateException("The swipe model can't be read");
        }
        System.out.printf(Locale.ROOT, "Ready after %d ms%n", (System.nanoTime() - start) / 1_000_000);
        return engine;
    }

    /** Set by a "# keys" line, as files of the app's swipe check have it. Otherwise the usual QWERTY layout. */
    private static float[][] sKeys;

    private static void readKeys(final String line) {
        final String[] parts = line.substring("# keys ".length()).split(" ");
        sKeys = new float[2][parts.length];
        for (int i = 0; i < parts.length; i++) {
            final String[] values = parts[i].split(",");
            // -1 was "no such key".
            sKeys[0][i] = Integer.parseInt(values[0]) / 1000f;
            sKeys[1][i] = Integer.parseInt(values[1]) / 1000f;
        }
    }

    static SwipePath path(final String points) {
        final String[] parts = points.split(" ");
        final float[] x = new float[parts.length];
        final float[] y = new float[parts.length];
        final float[] t = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            final String[] values = parts[i].split(",");
            x[i] = Integer.parseInt(values[0]) / 1000f;
            y[i] = Integer.parseInt(values[1]) / 1000f;
            t[i] = Integer.parseInt(values[2]);
        }
        return sKeys != null ? new SwipePath(x, y, t, sKeys[0], sKeys[1]) : SwipePath.onQwerty(x, y, t);
    }

    static String lettersOf(final String word) {
        return word.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]", "");
    }

    public static void main(final String[] args) throws Exception {
        boolean withContext = true;
        boolean showMisses = false;
        boolean isGate = false;
        for (int i = 2; i < args.length; i++) {
            if (args[i].equals("--no-context")) {
                withContext = false;
            } else if (args[i].equals("--gate")) {
                isGate = true;
            } else if (args[i].equals("--misses")) {
                showMisses = true;
            } else {
                final String[] setting = args[i].split("=");
                final Field field = SuggestionEngine.class.getDeclaredField(setting[0]);
                field.setDouble(null, Double.parseDouble(setting[1]));
            }
        }
        final SuggestionEngine engine = open(new File(args[0]));
        int count = 0;
        int first = 0;
        int four = 0;
        int unknown = 0;
        long time = 0;
        for (final String line : Files.readAllLines(new File(args[1]).toPath())) {
            if (line.startsWith("# keys ")) {
                readKeys(line);
            }
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            final String[] fields = line.split("\t");
            final SwipePath path = path(fields[2]);
            final long start = System.nanoTime();
            final List<String> words = engine.swipe(path, withContext && !fields[1].isEmpty() ? fields[1] + " " : "", 8, false);
            time += System.nanoTime() - start;
            final String wanted = lettersOf(fields[0]);
            int place = 0;
            while (place < words.size() && !lettersOf(words.get(place)).equals(wanted)) {
                place++;
            }
            count++;
            first += place == 0 && !words.isEmpty() ? 1 : 0;
            four += place < Math.min(4, words.size()) ? 1 : 0;
            final boolean isKnown = engine.isValidWord(fields[0]);
            unknown += isKnown ? 0 : 1;
            if (showMisses && place != 0) {
                System.out.printf("%s%s\t%s\t%s%n", fields[0], isKnown ? "" : " (unknown)", place, words);
            }
        }
        System.out.printf(Locale.ROOT, "%d swipes: right word first %.1f%%, among four %.1f%%, not in a dictionary %.1f%%, %.1f ms each%n",
                count, 100.0 * first / count, 100.0 * four / count, 100.0 * unknown / count, time / 1e6 / count);
        if (isGate) {
            checkLearned(engine);
            if (100.0 * first / count < MIN_FIRST || 100.0 * four / count < MIN_FOUR) {
                throw new IllegalStateException("Swipe typing got worse: at least " + MIN_FIRST + " and " + MIN_FOUR + " are needed");
            }
        }
    }

    /** Straight from key to key. */
    private static SwipePath drawn(final String letters) {
        final SwipePath keys = SwipePath.onQwerty(new float[0], new float[0], new float[0]);
        final int perKey = 10;
        final int count = (letters.length() - 1) * perKey + 1;
        final float[] x = new float[count];
        final float[] y = new float[count];
        final float[] t = new float[count];
        for (int i = 0; i < count; i++) {
            final int from = letters.charAt(i / perKey) - 'a';
            final int to = letters.charAt(Math.min(letters.length() - 1, i / perKey + 1)) - 'a';
            final float part = i % perKey / (float) perKey;
            x[i] = keys.keysX[from] + (keys.keysX[to] - keys.keysX[from]) * part;
            y[i] = keys.keysY[from] + (keys.keysY[to] - keys.keysY[from]) * part;
            t[i] = i * 16;
        }
        return SwipePath.onQwerty(x, y, t);
    }

    private static void check(final boolean isRight, final String what, final Object got) {
        System.out.println((isRight ? "ok    " : "WRONG ") + what + ": " + got);
        if (!isRight) {
            throw new IllegalStateException(what);
        }
    }

    private static void checkLearned(final SuggestionEngine engine) {
        List<String> words = engine.swipe(drawn("vrantiko"), "", 8, false);
        check(!words.contains("Vrantiko"), "an unknown word can't be swiped", words);
        engine.keepWord("Vrantiko");
        words = engine.swipe(drawn("vrantiko"), "", 8, false);
        check(!words.isEmpty() && words.get(0).equals("Vrantiko"), "a learned word can be swiped", words);
        engine.removeWord("Vrantiko");
        words = engine.swipe(drawn("vrantiko"), "", 8, false);
        check(!words.contains("Vrantiko"), "a removed word is gone", words);
        engine.setHinglishEnabled(false);
        words = engine.swipe(drawn("kaise"), "", 8, false);
        check(!words.contains("kaise"), "no Hinglish when it is switched off", words);
        engine.setHinglishEnabled(true);
        words = engine.swipe(drawn("kaise"), "aap ", 8, false);
        check(!words.isEmpty() && words.get(0).equals("kaise"), "Hinglish after Hinglish", words);
        engine.close();
        check(engine.swipe(drawn("kaise"), "", 8, false).isEmpty(), "nothing after closing", "");
    }
}
