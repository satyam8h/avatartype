/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

import com.avatartype.latinime.SuggestionEngine;
import com.avatartype.latinime.TapHabit;
import com.avatartype.latinime.Taps;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Scores the suggestion engine on fixed English and Hinglish texts, so every stage can prove that it
 * made suggestions better, not worse. Same input gives the same scores. All scores are percentages
 * and higher is better.
 *
 * Usage: Scoreboard DICT DATA_DIR BASELINE_FILE [--update]
 * Exit code 0 = no score dropped, 2 = a score dropped, 1 = could not run.
 */
public final class Scoreboard {
    /** A score may move this many points before it counts as a drop. */
    private static final double TOLERANCE = 0.3;
    private static final int SHOWN = 3;

    private static final String[] ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    private static final double[] ROW_STARTS = {0, 0.5, 1.5};

    private static SuggestionEngine engine;
    private static final Map<String, double[]> scores = new LinkedHashMap<>();
    private static final List<Long> nanos = new ArrayList<>();

    private static List<String> lines(final Path file) throws IOException {
        final List<String> out = new ArrayList<>();
        for (final String line : Files.readAllLines(file)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                out.add(line.trim());
            }
        }
        return out;
    }

    private static void count(final String name, final double hits, final double total) {
        final double[] s = scores.computeIfAbsent(name, k -> new double[2]);
        s[0] += hits;
        s[1] += total;
    }

    /** Position of [word] in the visible suggestions, or -1. Upper and lower case don't matter. */
    private static int rank(final String typed, final String before, final String word) {
        final long t0 = System.nanoTime();
        final List<SuggestionEngine.Candidate> got = engine.suggest(typed, before, SHOWN, true).candidates;
        if (!typed.isEmpty()) {
            nanos.add(System.nanoTime() - t0);
        }
        for (int i = 0; i < got.size(); i++) {
            if (got.get(i).word.equalsIgnoreCase(word)) {
                return i;
            }
        }
        return -1;
    }

    /** A letter whose key touches the key of [c]. */
    private static char neighbour(final char c, final Random random) {
        final List<Character> near = new ArrayList<>();
        for (int r = 0; r < ROWS.length; r++) {
            final int col = ROWS[r].indexOf(c);
            if (col < 0) {
                continue;
            }
            // Each row sits half a key further right than the one above it.
            final int[][] around = {{r, col - 1}, {r, col + 1}, {r - 1, col}, {r - 1, col + 1}, {r + 1, col - 1}, {r + 1, col}};
            for (final int[] p : around) {
                if (p[0] >= 0 && p[0] < ROWS.length && p[1] >= 0 && p[1] < ROWS[p[0]].length()) {
                    near.add(ROWS[p[0]].charAt(p[1]));
                }
            }
        }
        return near.isEmpty() ? c : near.get(random.nextInt(near.size()));
    }

    /** Four typical slips: wrong neighbour key, missed letter, extra neighbour letter, swapped letters. */
    private static Set<String> typos(final String word) {
        final Random random = new Random(word.hashCode());
        final Set<String> out = new LinkedHashSet<>();
        final int a = random.nextInt(word.length());
        out.add(word.substring(0, a) + neighbour(word.charAt(a), random) + word.substring(a + 1));
        final int b = 1 + random.nextInt(word.length() - 1);
        out.add(word.substring(0, b) + word.substring(b + 1));
        final int c = random.nextInt(word.length());
        out.add(word.substring(0, c + 1) + neighbour(word.charAt(c), random) + word.substring(c + 1));
        final int d = random.nextInt(word.length() - 1);
        out.add(word.substring(0, d) + word.charAt(d + 1) + word.charAt(d) + word.substring(d + 2));
        out.remove(word);
        return out;
    }

    private static void scoreText(final String name, final List<String> sentences) {
        final Set<String> seen = new LinkedHashSet<>();
        for (final String sentence : sentences) {
            final StringBuilder before = new StringBuilder();
            for (final String word : sentence.split(" ")) {
                final String text = before.toString();
                // "Left alone": the best suggestion for a correctly typed word is the word itself. When
                // it isn't, autocorrect would be tempted to break a correct word.
                final List<SuggestionEngine.Candidate> top = engine.suggest(word, text, 1, true).candidates;
                final boolean leftAlone = top.isEmpty() || top.get(0).word.equalsIgnoreCase(word);
                count(name + ": correct words left alone", leftAlone ? 1 : 0, 1);

                if (!text.isEmpty()) {
                    count(name + ": next word in top 3", rank("", text, word) >= 0 ? 1 : 0, 1);
                }

                // Taps needed when the word is picked as soon as it shows up; a normal word costs
                // its letters plus a space.
                int taps = word.length() + 1;
                for (int typed = 0; typed < word.length(); typed++) {
                    if (rank(word.substring(0, typed), text, word) >= 0) {
                        taps = typed + 1;
                        break;
                    }
                }
                count(name + ": taps saved", word.length() + 1 - taps, word.length() + 1);

                final String lower = word.toLowerCase(Locale.ENGLISH);
                if (lower.length() >= 3 && seen.add(lower)) {
                    for (final String typo : typos(lower)) {
                        final int rank = rank(typo, text, word);
                        count(name + ": typo fixed, first suggestion", rank == 0 ? 1 : 0, 1);
                        count(name + ": typo fixed, top 3", rank >= 0 ? 1 : 0, 1);
                    }
                }
                before.append(word).append(' ');
            }
        }
    }

    /** Middle of a key on a keyboard with keys of 1 x 1; null for anything but a letter. */
    private static double[] keyOf(final char c) {
        for (int r = 0; r < ROWS.length; r++) {
            final int col = ROWS[r].indexOf(c);
            if (col >= 0) {
                return new double[] {ROW_STARTS[r] + col + 0.5, r + 0.5};
            }
        }
        return null;
    }

    /**
     * Types every word with an inaccurate finger, now and then with a missed, doubled or swapped letter, and lets
     * autocorrect decide. A changed word that was typed correctly is the worst thing that can happen.
     */
    private static void scoreAutocorrect(final String name, final List<String> sentences) {
        for (final String sentence : sentences) {
            final StringBuilder before = new StringBuilder();
            for (final String word : sentence.split(" ")) {
                final String lower = word.toLowerCase(Locale.ENGLISH);
                for (int round = 0; round < 3; round++) {
                    final Random random = new Random((before + word + round).hashCode() * 31L);
                    final StringBuilder meant = new StringBuilder(lower);
                    if (lower.length() >= 3 && random.nextDouble() < 0.03) {
                        final int i = 1 + random.nextInt(lower.length() - 1);
                        switch (random.nextInt(3)) {
                            case 0: meant.deleteCharAt(i); break;
                            case 1: meant.insert(i, lower.charAt(i)); break;
                            default: meant.deleteCharAt(i).insert(i - 1, lower.charAt(i)); break;
                        }
                    }
                    final float[] x = new float[meant.length()];
                    final float[] y = new float[meant.length()];
                    final StringBuilder typed = new StringBuilder();
                    for (int i = 0; i < meant.length(); i++) {
                        final double[] key = keyOf(meant.charAt(i));
                        if (key == null) {
                            typed.append(meant.charAt(i));
                            continue;
                        }
                        final double tapX = key[0] + 0.24 * random.nextGaussian();
                        final double tapY = key[1] + 0.19 * random.nextGaussian();
                        final int r = (int) Math.max(0, Math.min(2, Math.floor(tapY)));
                        final int col = (int) Math.max(0, Math.min(ROWS[r].length() - 1, Math.floor(tapX - ROW_STARTS[r])));
                        typed.append(ROWS[r].charAt(col));
                        x[i] = (float) (tapX - ROW_STARTS[r] - col - 0.5);
                        y[i] = (float) (tapY - r - 0.5);
                    }
                    final String correction = engine.suggest(typed.toString(), before.toString(), 4, true, new Taps.Offsets(x, y)).autocorrection;
                    final String result = correction == null ? typed.toString() : correction.toLowerCase(Locale.ENGLISH);
                    if (typed.toString().equals(lower)) {
                        // "dont" -> "don't" is no damage.
                        count(name + ": autocorrect leaves correct words alone", result.replace("'", "").equals(lower.replace("'", "")) ? 1 : 0, 1);
                    } else {
                        count(name + ": autocorrect fixes wrong words", result.equals(lower) ? 1 : 0, 1);
                        count(name + ": autocorrect doesn't make another word", correction == null || result.equals(lower) ? 1 : 0, 1);
                    }
                }
                before.append(word).append(' ');
            }
        }
    }

    /** The same with taps of real people (see real-taps.tsv), while the keyboard learns where their fingers land. */
    private static void scoreRealThumbs(final String name, final List<String> sentences, final List<String> tapLines) {
        final Map<String, Map<Character, String[]>> people = new LinkedHashMap<>();
        for (final String line : tapLines) {
            final String[] f = line.split("\t");
            people.computeIfAbsent(f[0], k -> new LinkedHashMap<>()).put(f[1].charAt(0), f[2].split(" "));
        }
        for (final Map.Entry<String, Map<Character, String[]>> person : people.entrySet()) {
            final TapHabit habit = new TapHabit();
            final Random random = new Random(person.getKey().hashCode());
            for (final String sentence : sentences) {
                final StringBuilder before = new StringBuilder();
                for (final String word : sentence.split(" ")) {
                    final String lower = word.toLowerCase(Locale.ENGLISH);
                    final float[] x = new float[lower.length()];
                    final float[] y = new float[lower.length()];
                    final StringBuilder typed = new StringBuilder();
                    for (int i = 0; i < lower.length(); i++) {
                        final char c = lower.charAt(i);
                        final double[] key = keyOf(c);
                        if (key == null) {
                            typed.append(c);
                            continue;
                        }
                        final String[] taps = person.getValue().get(c);
                        final String[] tap = taps[random.nextInt(taps.length)].split(",");
                        final double tapX = key[0] + Integer.parseInt(tap[0]) / 100.0;
                        final double tapY = key[1] + Integer.parseInt(tap[1]) / 100.0;
                        final int r = (int) Math.max(0, Math.min(2, Math.floor(tapY)));
                        final int col = (int) Math.max(0, Math.min(ROWS[r].length() - 1, Math.floor(tapX - ROW_STARTS[r])));
                        final char hit = ROWS[r].charAt(col);
                        final float offX = (float) (tapX - ROW_STARTS[r] - col - 0.5);
                        final float offY = (float) (tapY - r - 0.5);
                        final char letter = habit.aimedAt(hit, offX, offY);
                        final float[] seen = TapHabit.seenFrom(hit, letter, offX, offY);
                        typed.append(letter);
                        x[i] = Math.max(-1, Math.min(1, seen[0]));
                        y[i] = Math.max(-1, Math.min(1, seen[1]));
                    }
                    final String text = typed.toString();
                    final Taps.Offsets raw = new Taps.Offsets(x, y);
                    final SuggestionEngine.Suggestions got = engine.suggest(text, before.toString(), 4, true, habit.corrected(text, raw));
                    if (got.autocorrection != null || got.isTypedWordValid) {
                        habit.learn(text, got.autocorrection != null ? got.autocorrection : text, raw);
                    }
                    final String result = (got.autocorrection == null ? text : got.autocorrection.toLowerCase(Locale.ENGLISH)).replace("'", "");
                    final boolean isRight = result.equals(lower.replace("'", ""));
                    count(name + ", real thumbs: word typed without a mistake", text.equals(lower) ? 1 : 0, 1);
                    count(name + ", real thumbs: word right after space", isRight ? 1 : 0, 1);
                    if (text.equals(lower)) {
                        count(name + ", real thumbs: correct words left alone", isRight ? 1 : 0, 1);
                    }
                    before.append(word).append(' ');
                }
            }
        }
    }

    private static double percent(final double[] s) {
        return s[1] == 0 ? 0 : 100.0 * s[0] / s[1];
    }

    public static void main(final String[] args) throws IOException {
        final Path data = Path.of(args[1]);
        final Path baselineFile = Path.of(args[2]);
        final boolean update = args.length > 3 && args[3].equals("--update");
        final File dir = new File(args[0]).getParentFile();
        engine = SuggestionEngine.open(new File(args[0]), new File(dir, "hinglish.dict"),
                new File(dir, "hinglish_spellings.dict"), new File(dir, "names.dict"), new File(dir, "short_forms.dict"), new File(dir, "next_words.bin"), Locale.ENGLISH);
        if (engine == null) {
            System.out.println("FAIL could not open the engine or " + args[0] + ": " + SuggestionEngine.getNativeLoadError());
            System.exit(1);
        }

        scoreText("English", lines(data.resolve("english-sentences.txt")));
        scoreText("Hinglish", lines(data.resolve("hinglish-sentences.txt")));
        scoreAutocorrect("English", lines(data.resolve("english-sentences.txt")));
        scoreAutocorrect("Hinglish", lines(data.resolve("hinglish-sentences.txt")));
        scoreAutocorrect("Chat short forms", lines(data.resolve("chat-messages.txt")));
        final List<String> taps = lines(data.resolve("real-taps.tsv"));
        scoreRealThumbs("English", lines(data.resolve("english-sentences.txt")), taps);
        scoreRealThumbs("Hinglish", lines(data.resolve("hinglish-sentences.txt")), taps);
        final List<String> unknown = new ArrayList<>();
        for (final String line : lines(data.resolve("hinglish-words.txt"))) {
            final String[] spellings = line.split(" ");
            final boolean known = engine.isValidWord(spellings[0]);
            count("Hinglish: common words known", known ? 1 : 0, 1);
            if (!known) {
                unknown.add(spellings[0]);
            }
            for (int i = 1; i < spellings.length; i++) {
                count("Hinglish: other spellings known", engine.isValidWord(spellings[i]) ? 1 : 0, 1);
            }
        }
        for (final String word : lines(data.resolve("modern-words.txt"))) {
            final boolean known = engine.isValidWord(word);
            count("Modern words and names known", known ? 1 : 0, 1);
            if (!known) {
                unknown.add(word);
            }
        }
        // Learns every second sentence and scores the others, so learning can't break without anybody noticing.
        for (final String language : new String[] {"English", "Hinglish"}) {
            final List<String> all = lines(data.resolve(language.toLowerCase(Locale.ROOT) + "-sentences.txt"));
            final List<String> tested = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                if (i % 2 == 0) {
                    tested.add(all.get(i));
                } else {
                    engine.learn(all.get(i), 0, true);
                }
            }
            scoreText(language + " after learning", tested);
        }
        engine.close();

        final Map<String, Double> baseline = new LinkedHashMap<>();
        if (Files.exists(baselineFile)) {
            for (final String line : lines(baselineFile)) {
                final String[] parts = line.split("\t");
                baseline.put(parts[0], Double.parseDouble(parts[1]));
            }
        }

        final List<String> dropped = new ArrayList<>();
        final StringBuilder saved = new StringBuilder("# Copyright (C) 2026 The Avatartype authors. All rights reserved.\n"
                + "# Best accepted scores in percent. Written by tools/scoreboard/run.sh --update.\n");
        System.out.println("| Score (higher is better) | Now | Before | Change |\n| --- | ---: | ---: | ---: |");
        for (final Map.Entry<String, double[]> e : scores.entrySet()) {
            final double now = percent(e.getValue());
            final Double old = baseline.remove(e.getKey());
            saved.append(String.format(Locale.ROOT, "%s\t%.1f%n", e.getKey(), now));
            System.out.printf(Locale.ROOT, "| %s | %.1f%% | %s | %s |%n", e.getKey(), now,
                    old == null ? "new" : String.format(Locale.ROOT, "%.1f%%", old),
                    old == null ? "" : String.format(Locale.ROOT, "%+.1f", now - old));
            if (old != null && now < old - TOLERANCE) {
                dropped.add(e.getKey());
            }
        }
        for (final String missing : baseline.keySet()) {
            dropped.add(missing + " (no longer measured)");
        }

        nanos.sort(null);
        System.out.printf(Locale.ROOT, "%nSuggestion time on this computer (not a phone): typical %.2f ms, slowest 5%% above %.2f ms%n",
                nanos.get(nanos.size() / 2) / 1e6, nanos.get(nanos.size() * 95 / 100) / 1e6);
        System.out.println("Unknown words: " + String.join(" ", unknown));

        if (update) {
            Files.writeString(baselineFile, saved);
            System.out.println("Baseline updated: " + baselineFile);
        } else if (!dropped.isEmpty()) {
            System.out.println("::error::Scores dropped: " + String.join("; ", dropped));
            System.exit(2);
        } else {
            System.out.println("No score dropped.");
        }
    }
}
