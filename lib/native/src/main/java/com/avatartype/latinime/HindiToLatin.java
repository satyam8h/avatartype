/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes Hindi script the way people chat: "फ्रेंडली भी होते हैं" becomes "friendly bhi hote hain". Used for voice typing,
 * which hears everything in Hindi script. Everyday words and English ones come from a table (tools/voice/romans.py), the
 * others are spelled by rules. Pure logic without Android, so it can be tested on a desktop.
 */
public final class HindiToLatin {
    private static final char NUKTA = '\u093c', VIRAMA = '\u094d', ANUSVARA = '\u0902', CHANDRABINDU = '\u0901';
    private static final Map<Character, String> CONSONANTS = new HashMap<>(), VOWELS = new HashMap<>(), SIGNS = new HashMap<>();

    static {
        final String[] consonants = {"क", "k", "ख", "kh", "ग", "g", "घ", "gh", "ङ", "n", "च", "ch", "छ", "chh", "ज", "j", "झ", "jh",
                "ञ", "n", "ट", "t", "ठ", "th", "ड", "d", "ढ", "dh", "ण", "n", "त", "t", "थ", "th", "द", "d", "ध", "dh", "न", "n",
                "प", "p", "फ", "f", "ब", "b", "भ", "bh", "म", "m", "य", "y", "र", "r", "ल", "l", "ळ", "l", "व", "v", "श", "sh",
                "ष", "sh", "स", "s", "ह", "h"};
        for (int i = 0; i < consonants.length; i += 2) CONSONANTS.put(consonants[i].charAt(0), consonants[i + 1]);
        final String[] vowels = {"अ", "a", "आ", "A", "इ", "i", "ई", "I", "उ", "u", "ऊ", "U", "ऋ", "ri", "ए", "e", "ऐ", "ai", "ओ", "o",
                "औ", "au", "ऑ", "o", "ऍ", "e", "ऎ", "e", "ऒ", "o"};
        for (int i = 0; i < vowels.length; i += 2) VOWELS.put(vowels[i].charAt(0), vowels[i + 1]);
        final String[] signs = {"ा", "A", "ि", "i", "ी", "I", "ु", "u", "ू", "U", "ृ", "ri", "े", "e", "ै", "ai", "ो", "o", "ौ", "au",
                "ॉ", "o", "ॅ", "e", "ॆ", "e", "ॊ", "o"};
        for (int i = 0; i < signs.length; i += 2) SIGNS.put(signs[i].charAt(0), signs[i + 1]);
    }

    /** The longer names first. */
    private static final String[] LETTERS = {"डब्ल्यू", "w", "डब्लू", "w", "क्यू", "q", "एक्स", "x", "वाई", "y", "जेड", "z", "एफ", "f",
            "एच", "h", "एल", "l", "एम", "m", "एन", "n", "एस", "s", "आई", "i", "आर", "r", "यू", "u", "जे", "j", "के", "k", "बी", "b",
            "सी", "c", "डी", "d", "जी", "g", "पी", "p", "टी", "t", "वी", "v", "ए", "a", "ई", "e", "ओ", "o"};

    private final Map<String, String> mWords = new HashMap<>();
    /** English words by [letterKey], the most usual ones first. */
    private final Map<String, Integer> mEnglish = new HashMap<>();
    private final List<String> mEnglishWords = new ArrayList<>();

    /**
     * @param table lines of "Hindi TAB Latin" in UTF-8; "~" stands before the sound of an English word, "^" before its skeleton; "=" and an
     * English word, the most usual ones first */
    public HindiToLatin(final byte[] table) {
        for (final String line : new String(table, StandardCharsets.UTF_8).split("\n")) {
            final int tab = line.indexOf('\t');
            if (tab < 0 && line.startsWith("=")) {
                mEnglish.putIfAbsent(letterKey(line.substring(1)), mEnglishWords.size());
                mEnglishWords.add(line.substring(1));
            }
            if (tab > 0) mWords.put(line.substring(0, tab), line.substring(tab + 1));
        }
    }

    /** Hindi words become Latin ones, everything else stays as it is. */
    public String convert(final String text) {
        final StringBuilder out = new StringBuilder();
        int at = 0;
        while (at < text.length()) {
            int end = at;
            while (end < text.length() && HindiScript.isHindiLetter(text.charAt(end))) end++;
            if (end == at) {
                out.append(text.charAt(at++));
            } else {
                out.append(word(text.substring(at, end)));
                at = end;
            }
        }
        return out.toString();
    }

    /** "yu es bi" said as one word is "usb". Two letters could be anything, so at least three. */
    private static String letters(final String word) {
        final StringBuilder out = new StringBuilder();
        int at = 0;
        next:
        while (at < word.length()) {
            for (int i = 0; i < LETTERS.length; i += 2) {
                if (word.startsWith(LETTERS[i], at)) {
                    at += LETTERS[i].length();
                    out.append(LETTERS[i + 1]);
                    continue next;
                }
            }
            return null;
        }
        return out.length() >= 3 ? out.toString() : null;
    }

    private String word(final String hindi) {
        final String normal = normal(hindi);
        final String known = mWords.get(normal);
        if (known != null) return known;
        String alike = mWords.get("~" + sound(normal));
        if (alike == null) alike = mWords.get("^" + skeleton(normal));
        if (alike != null) return alike;
        final String spelled = spell(normal);
        final String english = english(spelled);
        return english != null ? english : spelled;
    }

    /**
     * The speech model writes many English words letter by letter: "प्रीवाते" for "private". Finds the English word with the
     * same letters, or with one vowel more, less or different. Hindi words that this would hit are in the table.
     */
    private String english(final String spelled) {
        final String key = letterKey(spelled);
        if (key.isEmpty()) return null;
        int best = mEnglish.getOrDefault(key, Integer.MAX_VALUE);
        if (best == Integer.MAX_VALUE) {
            for (int i = 1; i <= key.length(); i++) {
                final String before = key.substring(0, i), after = key.substring(i);
                for (final String vowel : ENGLISH_VOWELS) {
                    best = Math.min(best, mEnglish.getOrDefault(before + vowel + after, Integer.MAX_VALUE));
                    if (i < key.length() && isVowel(key.charAt(i))) {
                        best = Math.min(best, mEnglish.getOrDefault(before + vowel + key.substring(i + 1), Integer.MAX_VALUE));
                    }
                }
            }
        }
        return best == Integer.MAX_VALUE ? null : mEnglishWords.get(best);
    }

    private static final String[] ENGLISH_VOWELS = {"", "a", "e", "i", "o", "u"};

    private static boolean isVowel(final char c) {
        return "aeiou".indexOf(c) >= 0;
    }

    /** What stays the same when an English word is written in Hindi letters and back. Empty for short words. */
    public static String letterKey(final String latin) {
        String key = latin;
        for (int i = 0; i < SAME_LETTERS.length; i += 2) key = key.replace(SAME_LETTERS[i], SAME_LETTERS[i + 1]);
        final StringBuilder out = new StringBuilder();
        int consonants = 0;
        for (int i = 0; i < key.length(); i++) {
            final char c = key.charAt(i);
            if (i > 0 && c == key.charAt(i - 1)) continue;
            if (!isVowel(c)) consonants++;
            out.append(c);
        }
        if (out.length() > 2 && out.charAt(out.length() - 1) == 'e') out.setLength(out.length() - 1);
        return consonants >= 3 && out.length() >= 5 ? out.toString() : "";
    }

    private static final String[] SAME_LETTERS = {"tion", "shan", "sion", "shan", "ture", "cher", "chre", "cher", "ph", "f", "ck", "k",
            "ch", "C", "sh", "s", "th", "t", "ce", "se", "ci", "si", "cy", "si", "c", "k", "q", "k", "x", "ks", "z", "s", "w", "v",
            "ee", "i", "oo", "u", "ai", "e", "ou", "o", "au", "o", "y", "i"};

    /** The consonants only, and whether a vowel comes first. Empty if there are too few of them to tell words apart. */
    public static String skeleton(final String word) {
        final StringBuilder out = new StringBuilder();
        final String sound = sound(word);
        int consonants = 0;
        for (int i = 0; i < sound.length(); i++) {
            final char c = sound.charAt(i);
            if (c >= 'क' && c <= 'ह') {
                // "y" and "w" come and go between vowels: "यूट्यूब", "यूटुब".
                if (i > 0 && (c == 'य' || c == 'व')) continue;
                out.append(c);
                consonants++;
            } else if (c == ANUSVARA) {
                out.append(c);
            } else if (i == 0) {
                out.append('अ');
            }
        }
        return consonants >= 4 ? out.toString() : "";
    }

    private static final String SAME = "ीिूुईइऊउॉाऑआैेऐएौोॅेऍएऔओणनषश";

    /** The same for spellings of an English word that sound alike: "फ्रेंडली", "फ्रैंडली". Also used to make the table. */
    public static String sound(final String word) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c == NUKTA) continue;
            for (int k = 0; k < SAME.length(); k += 2) {
                if (SAME.charAt(k) == c) {
                    c = SAME.charAt(k + 1);
                    break;
                }
            }
            // A nasal before another consonant is the same as the dot: "मम्बई" and "मंबई".
            if (c == VIRAMA && i > 0 && i + 1 < word.length() && "ङञनणम".indexOf(word.charAt(i - 1)) >= 0 &&
                    word.charAt(i + 1) >= 'क' && word.charAt(i + 1) <= 'म') {
                out.setCharAt(out.length() - 1, ANUSVARA);
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    /** One way of writing each word, also for the table: letters with a dot are two characters, one sign for the nasal. */
    public static String normal(final String word) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < word.length(); i++) {
            final char c = word.charAt(i);
            if (c >= 0x958 && c <= 0x95f) {
                out.append("कखगजडढफय".charAt(c - 0x958)).append(NUKTA);
            } else if (c == CHANDRABINDU) {
                out.append(ANUSVARA);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** One consonant or group with the vowel after it. "?" is the a that Hindi doesn't write, which is often silent. */
    private static final class Sound {
        String start = "", vowel = "", end = "";
        int consonants = 0;
    }

    /** Spells a word by its sound. Capital letters stand for long vowels until the end. */
    static String spell(final String word) {
        final String named = letters(word);
        if (named != null) return named;
        final List<Sound> sounds = new ArrayList<>();
        final int length = word.length();
        Sound sound = new Sound();
        int i = 0;
        while (i < length) {
            final char c = word.charAt(i++);
            final String consonant = CONSONANTS.get(c);
            if (consonant != null) {
                String letters = consonant;
                if (i < length && word.charAt(i) == NUKTA) {
                    i++;
                    letters = c == 'ज' ? "z" : consonant;
                }
                if (letters.equals("v") && sound.consonants > 0) letters = "w";
                if (letters.equals("n") && c == 'ञ' && sound.start.equals("j")) {
                    sound.start = "g";
                    letters = "y";
                }
                // "bachcha" is hard to read, "baccha" is what people write.
                if (letters.startsWith("ch") && sound.start.equals("ch")) sound.start = "c";
                sound.start += letters;
                sound.consonants++;
                final char next = i < length ? word.charAt(i) : 0;
                if (next == VIRAMA) {
                    i++;
                    if (i < length) continue;
                } else if (SIGNS.containsKey(next)) {
                    sound.vowel = SIGNS.get(next);
                    i++;
                } else {
                    sound.vowel = "?";
                }
            } else if (VOWELS.containsKey(c)) {
                sound.vowel = VOWELS.get(c);
            } else {
                continue;
            }
            if (i < length && word.charAt(i) == ANUSVARA) {
                i++;
                sound.end = i < length && "पफबभम".indexOf(word.charAt(i)) >= 0 ? "m" : "n";
            } else if (i < length && word.charAt(i) == '\u0903') {
                i++;
                sound.end = "h";
            }
            sounds.add(sound);
            sound = new Sound();
        }
        final int count = sounds.size();
        if (count == 0) return word;
        // The unwritten a is silent at the end, unless a group like in "mitra" can't be said without it, and between two
        // sounded syllables: "जनता" is "janta".
        final Sound last = sounds.get(count - 1);
        final boolean needsVowel = last.consonants > 1 && last.start.matches(".*[^ryl][ryvw]|.*[^rl]l");
        if (last.vowel.equals("?") && last.end.isEmpty() && (count > 1 || last.consonants > 1) && !needsVowel) last.vowel = "";
        for (int s = count - 2; s > 0; s--) {
            final Sound middle = sounds.get(s), before = sounds.get(s - 1), after = sounds.get(s + 1);
            if (middle.vowel.equals("?") && middle.end.isEmpty() && middle.consonants == 1 && !before.vowel.isEmpty() &&
                    before.end.isEmpty() && !after.vowel.isEmpty() && !after.vowel.equals("?") && after.consonants == 1) {
                middle.vowel = "";
            }
        }
        int syllables = 0;
        for (final Sound s : sounds) if (!s.vowel.isEmpty()) syllables++;
        final boolean isClosed = last.vowel.isEmpty() || !last.end.isEmpty();
        final StringBuilder out = new StringBuilder();
        for (final Sound s : sounds) {
            // In words of one syllable people do write long vowels: "naam", "theek", "khoon".
            final boolean isLong = syllables == 1 && isClosed;
            out.append(s.start).append(s.vowel.replace("?", "a").replace("A", isLong ? "aa" : "a").replace("I", isLong ? "ee" : "i")
                    .replace("U", isLong ? "oo" : "u")).append(s.end);
        }
        return out.toString();
    }
}
