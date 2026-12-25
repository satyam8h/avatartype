/* Copyright (C) 2026 The Avatartype authors. All rights reserved. */

package com.avatartype.latinime;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Scores the Hindi conversion: java HindiTest MODEL [-v] FILE... Files are "roman TAB hindi", word by word. */
public final class HindiTest {
    static String lenient(final String w) {
        return w.replace("\u093c", "").replace("\u0901", "\u0902").replaceAll("[ङञणनम]\u094d(?=[क-म])", "\u0902")
                .replace("यी", "ई").replace("ये", "ए").replace("\u0911", "\u0906").replace("\u0949", "\u093e");
    }

    static String[] words(final String s) {
        final ArrayList<String> out = new ArrayList<>();
        for (final String t : s.trim().split("\\s+")) out.add(t.replaceAll("^[^\\p{L}\\p{M}]+|[^\\p{L}\\p{M}]+$", ""));
        return out.toArray(new String[0]);
    }

    private static void check(final String what, final boolean isRight) {
        if (!isRight) throw new AssertionError(what);
    }

    private static String first(final HindiScript script, final String latin, final String before, final Map<String, Float> bonus) {
        return script.convert(latin, before, bonus, 3, false).get(0);
    }

    private static void rules(final HindiScript script) {
        check("greeting", first(script, "namaste", "", Map.of()).equals("नमस्ते"));
        check("capitals don't matter", first(script, "Namaste", "", Map.of()).equals("नमस्ते"));
        check("letters only", script.convert("k2", "", Map.of(), 3, true).isEmpty() && script.convert("", "", Map.of(), 3, true).isEmpty()
                && script.convert("नमस्ते", "", Map.of(), 3, true).isEmpty() && !HindiScript.isConvertible("a".repeat(33)));
        check("words nobody knows get a spelling", !script.convert("vrantiko", "", Map.of(), 3, true).isEmpty());
        check("next words", script.nextWords("क्या कर ", 5).contains("रहे"));
        for (final String odd : new String[] {"q", "xzxzxz", "a".repeat(32), "zzzzzzzzzzzz"}) script.convert(odd, "मैं ", Map.of(), 8, true);
        // What the user picks comes first the next time, survives saving, and fades when something else is picked.
        final HindiChoices choices = new HindiChoices();
        final List<String> sat = script.convert("sat", "", Map.of(), 3, false);
        choices.onPicked("sat", sat.get(0), true);
        check("the usual word isn't kept", choices.takeChanges() == null);
        choices.onPicked("Sat", sat.get(1), false);
        choices.onPicked("sat", sat.get(1), false);
        final HindiChoices loaded = new HindiChoices();
        loaded.load(choices.takeChanges());
        check("picked word comes first", first(script, "sat", "", loaded.bonus("sat")).equals(sat.get(1)));
        for (int i = 0; i < 3; i++) loaded.onPicked("sat", sat.get(0), false);
        check("choices change", first(script, "sat", "", loaded.bonus("sat")).equals(sat.get(0)));
        loaded.load("rubbish");
        check("damaged file", loaded.bonus("sat").isEmpty());
        System.out.println("rules hold");
    }

    public static void main(final String[] args) throws Exception {
        final long t0 = System.nanoTime();
        final HindiScript script = HindiScript.load(Files.readAllBytes(Path.of(args[0])));
        System.out.printf("loaded in %d ms%n", (System.nanoTime() - t0) / 1000000);
        if (System.getenv("LM") != null) HindiScript.sWordWeight = Float.parseFloat(System.getenv("LM"));
        if (System.getenv("NEW") != null) HindiScript.sNewWord = Float.parseFloat(System.getenv("NEW"));
        if (System.getenv("BEAM") != null) HindiScript.sBeam = Float.parseFloat(System.getenv("BEAM"));
        rules(script);
        final boolean verbose = Arrays.asList(args).contains("-v");
        for (int a = 1; a < args.length; a++) {
            if (args[a].equals("-v")) continue;
            int n = 0, exact = 0, same = 0, three = 0, skipped = 0; long slowest = 0, time = 0;
            final List<String> lines = Files.readAllLines(Path.of(args[a]));
            final Map<String, HashSet<String>> single = new HashMap<>();
            for (final String line : lines) {
                if (line.startsWith("#") || line.isBlank()) continue;
                final String[] parts = line.split("\t");
                final String[] roman = words(parts[0]);
                final String[] hindi = parts[1].trim().split("\\s+");
                if (roman.length != hindi.length) { skipped++; continue; }
                final StringBuilder text = new StringBuilder(), shown = new StringBuilder();
                boolean isWrong = false;
                for (int i = 0; i < roman.length; i++) {
                    final ArrayList<String> right = new ArrayList<>();
                    for (final String h : hindi[i].split("/")) right.add(java.text.Normalizer.normalize(
                            h.replaceAll("[\u200c\u200d]", "").replaceAll("^[^\\p{L}\\p{M}]+|[^\\p{L}\\p{M}]+$", ""), java.text.Normalizer.Form.NFC));
                    final long start = System.nanoTime();
                    final List<String> got = script.convert(roman[i], text.toString(), Map.of(), 3, false);
                    final long t = System.nanoTime() - start;
                    final String best = got.isEmpty() ? roman[i] : got.get(0);
                    if (HindiScript.isConvertible(roman[i]) && right.get(0).codePoints().allMatch(c -> c >= 0x900 && c < 0x980)) {
                        n++; time += t; if (n > 500) slowest = Math.max(slowest, t);
                        boolean isSame = false, isIn = false;
                        for (final String r : right) {
                            isSame |= lenient(r).equals(lenient(best));
                            for (final String g : got) isIn |= lenient(r).equals(lenient(g));
                        }
                        if (right.contains(best)) exact++;
                        if (isSame) same++; else { isWrong = true; shown.append(roman[i]).append(" -> ").append(got).append(" not ").append(hindi[i]).append("; "); }
                        if (isIn) three++;
                    }
                    text.append(best).append(' ');
                    final char end = parts[1].trim().split("\\s+")[i].charAt(hindi[i].length() - 1);
                    if (end == '।' || end == '.' || end == '?') text.append("। ");
                }
                if (isWrong && verbose) System.out.println("   " + shown);
            }
            if (args[a].endsWith("chat-exam.tsv")) check("the chat sentences stay above 96%", same > 0.96 * n);
            System.out.printf("%-34s %6d words: first %.1f%% (letter for letter %.1f%%), in three %.1f%%; %.2f ms on average, slowest %.1f ms; %d lines skipped%n",
                    Path.of(args[a]).getFileName(), n, 100.0 * same / n, 100.0 * exact / n, 100.0 * three / n, time / 1e6 / n, slowest / 1e6, skipped);
        }
    }
}
