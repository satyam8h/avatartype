/* Copyright (C) 2026 The Avatartype authors. All rights reserved. */

import com.avatartype.latinime.HindiScript;
import com.avatartype.latinime.HindiToLatin;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Answers every line of stdin with one line, for romans.py: hindi MODEL, rules, or table FILE. */
public final class RomansHelper {
    public static void main(final String[] args) throws Exception {
        final BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        final StringBuilder out = new StringBuilder();
        final HindiScript script = args[0].equals("hindi") ? HindiScript.load(Files.readAllBytes(Path.of(args[1]))) : null;
        final HindiToLatin latin = new HindiToLatin(args[0].equals("table") ? Files.readAllBytes(Path.of(args[1])) : new byte[0]);
        String line;
        while ((line = in.readLine()) != null) {
            if (script != null) {
                final List<String> found = script.convert(line, "x ", Map.of(), 1, false);
                out.append(found.isEmpty() ? "" : found.get(0));
            } else if (args[0].equals("skeleton")) {
                out.append(HindiToLatin.skeleton(line));
            } else if (args[0].equals("sound")) {
                out.append(HindiToLatin.sound(line));
            } else {
                out.append(latin.convert(line));
            }
            out.append('\n');
        }
        System.out.write(out.toString().getBytes(StandardCharsets.UTF_8));
        System.out.flush();
    }
}
