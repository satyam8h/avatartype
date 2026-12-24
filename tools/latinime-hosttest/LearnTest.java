/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

import com.avatartype.latinime.SuggestionEngine;
import com.avatartype.latinime.TapHabit;
import com.avatartype.latinime.Taps;
import com.avatartype.latinime.TypedText;
import com.avatartype.latinime.TypingCheck;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Tests what is learned, when, and that it can be removed again. Usage: LearnTest DICT */
public final class LearnTest {
    private static int failures = 0;
    private static String dict;

    private static void check(final String what, final Object expected, final Object actual) {
        final boolean ok = expected.equals(actual);
        System.out.printf("%s %s%s%n", ok ? "PASS" : "FAIL", what, ok ? "" : ": expected " + expected + ", got " + actual);
        failures += ok ? 0 : 1;
    }

    private static SuggestionEngine open() {
        final File dir = new File(dict).getParentFile();
        final SuggestionEngine engine = SuggestionEngine.open(new File(dict), new File(dir, "hinglish.dict"),
                new File(dir, "hinglish_spellings.dict"), new File(dir, "names.dict"), new File(dir, "short_forms.dict"), new File(dir, "next_words.bin"), Locale.ENGLISH);
        if (engine == null) {
            throw new IllegalStateException("Engine didn't open");
        }
        return engine;
    }

    private static List<String> words(final SuggestionEngine engine, final String before, final String typed) {
        final List<String> out = new ArrayList<>();
        for (final SuggestionEngine.Candidate c : engine.suggest(typed, before, 3, true).candidates) {
            out.add(c.word);
        }
        return out;
    }

    private static void type(final SuggestionEngine engine, final String message, final int times) {
        for (int i = 0; i < times; i++) {
            engine.learn(message, 0, true);
        }
    }

    // ----- What counts as typed -----

    private static final class Field {
        final List<String> learned = new ArrayList<>();
        final TypedText typed = new TypedText((text, from, isFromStart) -> learned.add(text.substring(0, from) + "|" + text.substring(from)));
        String text = "";

        Field(final String initial) {
            typed.onFieldOpened(true);
            text = initial;
            typed.onReported(text, true);
        }

        Field keys(final String keys) {
            for (final char c : keys.toCharArray()) {
                if (c == '<') {
                    typed.onDelete();
                    text = text.substring(0, text.length() - 1);
                    typed.onReported(text, true);
                } else {
                    text += c;
                    typed.onTyped(text, 1, true);
                    typed.onReported(text, true);
                }
            }
            return this;
        }

        /** Picks a suggestion for the word at the cursor. */
        Field pick(final String word) {
            text = text.substring(0, text.lastIndexOf(' ') + 1) + word;
            typed.onTyped(text, word.length(), true);
            return this;
        }

        Field appSets(final String newText) {
            text = newText;
            typed.onReported(text, true);
            return this;
        }
    }

    private static void testTypedText() {
        check("message sent", "[|kal milte hain]", new Field("").keys("kal milte hain").appSets("").learned.toString());
        check("corrected before sending", "[|kal milte hain]",
                new Field("").keys("kal mitle<<<lte hain").appSets("").learned.toString());
        check("deleted with backspace", "[]", new Field("").keys("oops<<<<").learned.toString());
        final Field cleared = new Field("").keys("never mind this");
        cleared.typed.onDelete();
        check("all selected and deleted", "[]", cleared.appSets("").learned.toString());
        check("suggestion picked", "[|lekin main]", new Field("").keys("lek").pick("lekin").keys(" main").appSets("").learned.toString());
        check("text that was there before", "[Hello Ravi, |thanks]", new Field("Hello Ravi, ").keys("thanks").appSets("").learned.toString());
        check("half of a word that was there", "[Hel|lo ji]", new Field("Hel").keys("lo ji").appSets("").learned.toString());
        final Field pasted = new Field("").keys("dekh ");
        pasted.appSets("dekh https://example.com/some/long/address and more text").keys(" ok");
        check("pasted text", "[|dekh , dekh https://example.com/some/long/address and more text| ok]", pasted.appSets("").learned.toString());
        final Field closed = new Field("").keys("kal aaun");
        closed.typed.onFieldClosed();
        check("closed in the middle of a word", "[|kal ]", closed.learned.toString());
        final Field search = new Field("").keys("arijit singh");
        search.typed.onEnterAction();
        search.typed.onFieldClosed();
        check("search key, learned once", "[|arijit singh]", search.learned.toString());
        final Field secret = new Field("");
        secret.typed.onFieldOpened(false);
        check("field where nothing may be learned", "[]", secret.keys("my secret words").appSets("").learned.toString());
        final Field fast = new Field("");
        for (final String text : new String[] {"k", "ka", "kal", "kal ", "kal m"}) {
            fast.typed.onTyped(text, 1, true);
        }
        fast.typed.onReported("ka", true);
        fast.typed.onTyped("kal mi", 1, true);
        check("app reports late", "[|kal mi]", fast.appSets("").learned.toString());
        final Field unseen = new Field("");
        unseen.typed.onTyped("some old text x", 1, true);
        check("typed before the text was reported", "[some old text |x]", unseen.appSets("").learned.toString());
        final StringBuilder longText = new StringBuilder();
        final Field note = new Field("");
        for (int i = 0; i < 100; i++) {
            note.keys("word" + (char) ('a' + i % 26) + " ");
            longText.append("word").append((char) ('a' + i % 26)).append(' ');
        }
        note.typed.onFieldClosed();
        final StringBuilder learned = new StringBuilder();
        for (final String part : note.learned) {
            learned.append(part.substring(part.indexOf('|') + 1));
        }
        check("long text is learned completely and once", longText.toString().replaceAll("\\s+", " ").trim(),
                learned.toString().replaceAll("\\s+", " ").trim());
    }

    // ----- Autocorrect -----

    private static String corrected(final SuggestionEngine engine, final String before, final String typed) {
        final String correction = engine.suggest(typed, before, 4, true).autocorrection;
        return correction == null ? typed : correction;
    }

    private static void testAutocorrect() {
        final SuggestionEngine engine = open();
        final String[][] fixed = {{"I will ", "recieve", "receive"}, {"I saw ", "teh", "the"}, {"I ", "dont", "don't"},
                {"", "Tomorow", "Tomorrow"}, {"please send me the ", "documemt", "document"}, {"and ", "i", "I"},
                {"see you on ", "friday", "Friday"}, {"main kal ", "aaumga", "aaunga"}, {"yaar ", "mujje", "mujhe"}};
        for (final String[] f : fixed) {
            check(f[0] + f[1] + " -> " + f[2], f[2], corrected(engine, f[0], f[1]));
        }
        final String[][] kept = {{"main ", "kr"}, {"kya kr ", "rha"}, {"", "wo"}, {"aur ", "jana"}, {"yaar ", "krna"}, {"bhai ", "yaaar"},
                {"hello ", "bhaiyaa"}, {"I use ", "OTP"}, {"I met ", "Vrantiko"}, {"I met ", "Jonh"}, {"my ", "iPhnoe"}, {"code ", "ab12"},
                {"", "lekin"}, {"", "btw"}, {"see you ", "tmrw"}, {"", "plzz"}, {"tujhe ", "pta"}, {"", "un"}, {"aap ", "kijiye"},
                {"mujhe nahi pata ", "i"}, {"kal ", "chutiya"}};
        for (final String[] k : kept) {
            check(k[0] + k[1] + " stays", k[1], corrected(engine, k[0], k[1]));
        }
        engine.rejectCorrection("teh");
        check("taken back once: stays", "teh", corrected(engine, "I saw ", "teh"));
        check("... but isn't a word yet", false, engine.isValidWord("teh"));
        type(engine, "I saw teh dog", 1);
        check("taken back and sent: is a word", true, engine.isValidWord("teh"));

        // The finger was between two keys: which word it was depends on where.
        final Taps taps = new Taps();
        for (final char c : "hoje".toCharArray()) {
            taps.onLetter(c, c == 'j' ? 0.45f : 0f, 0f);
        }
        check("tap near the edge is known", true, taps.of("hoje") != null);
        check("no taps for another word", true, taps.of("home") == null && taps.of("hojes") == null);
        check("app is a letter behind", true, taps.of("hoj") != null);
        taps.onBackspace();
        check("backspace", true, taps.of("hoje") == null && taps.of("HOJ") != null);
        taps.clear();
        check("new word", true, taps.of("h") == null);
        final int centre = scoreOf(engine, "hsve", "have", new float[] {0, 0, 0, 0});
        final int edge = scoreOf(engine, "hsve", "have", new float[] {0, -0.45f, 0, 0});
        final int away = scoreOf(engine, "hsve", "have", new float[] {0, 0.45f, 0, 0});
        check("a tap towards the right key helps: " + away + " <= " + centre + " < " + edge, true, away <= centre && centre < edge);
        engine.close();
    }

    private static String mistakes(final String wanted, final String typed) {
        final StringBuilder out = new StringBuilder();
        for (final String[] m : TypingCheck.mistakes(wanted, typed)) {
            out.append(m[0]).append('>').append(m[1]).append(' ');
        }
        return out.toString().trim();
    }

    private static void testRealTyping() {
        check("no mistakes", "", mistakes("kal milte hain, ok?", "Kal milte hain ok "));
        check("wrong word", "milte>mulye", mistakes("kal milte hain", "kal mulye hain"));
        check("missing and additional", "kal> >yaar", mistakes("kal milte hain", "milte hain yaar"));
        check("forgotten space", "milte>miltehain hain>", mistakes("kal milte hain", "kal miltehain"));
        check("nothing typed", "ok>", mistakes("ok", ""));

        // Somebody who always hits the keys 0.2 too far right and 0.1 too low.
        final TapHabit habit = new TapHabit();
        final Taps.Offsets raw = new Taps.Offsets(new float[] {0.2f, 0.2f, 0.2f}, new float[] {0.1f, 0.1f, 0.1f});
        check("nothing learned: taps unchanged", 0.2f, habit.corrected("kal", raw).x[0]);
        for (int i = 0; i < 300; i++) {
            habit.learn("kal", "kal", raw);
        }
        check("learned key", true, Math.abs(habit.corrected("kal", raw).x[0]) < 0.03f && Math.abs(habit.corrected("kal", raw).y[0]) < 0.03f);
        check("other keys follow the average", true, habit.corrected("ppp", raw).x[0] < 0.05f);
        final String saved = habit.takeChanges();
        check("saved file has no letters of words", false, saved.contains("kal"));
        check("nothing new to save", true, habit.takeChanges() == null);
        final TapHabit loaded = new TapHabit();
        loaded.load(saved);
        check("survives a restart", true, Math.abs(loaded.corrected("kal", raw).x[0] - habit.corrected("kal", raw).x[0]) < 0.01f);
        loaded.load("garbage");
        check("damaged file is ignored", 0.2f, loaded.corrected("kal", raw).x[0]);
        final TapHabit slips = new TapHabit();
        for (int i = 0; i < 300; i++) {
            slips.learn("ksl", "kal", new Taps.Offsets(new float[] {0, -0.4f, 0}, new float[3]));
        }
        check("a slip counts for the key that was meant", true, slips.corrected("a", new Taps.Offsets(new float[1], new float[1])).x[0] < -0.2f);
        check("nothing learned: the key under the finger", 's', new TapHabit().aimedAt('s', -0.45f, 0));
        check("lands far right of a: a tap on the left edge of s is an a", 'a', slips.aimedAt('s', -0.4f, 0));
        check("the middle of a key always types it", 's', slips.aimedAt('s', -0.2f, 0.25f));
        check("capital letters stay", 'S', slips.aimedAt('S', 0, 0));
        check("other characters are left alone", '?', slips.aimedAt('?', 0.5f, 0.5f));
        final TapHabit low = new TapHabit();
        for (int i = 0; i < 300; i++) {
            low.learn("type", "type", new Taps.Offsets(new float[4], new float[] {0.4f, 0.4f, 0.4f, 0.4f}));
        }
        check("lands low: upper edge of the row below", 't', low.aimedAt('g', -0.5f, -0.4f));
        check("same place seen from the next key", 0.6f, Math.round(TapHabit.seenFrom('s', 'a', -0.4f, 0)[0] * 100) / 100f);
        habit.clear();
        check("forgotten", 0.2f, habit.corrected("kal", raw).x[0]);
    }

    private static int scoreOf(final SuggestionEngine engine, final String typed, final String word, final float[] x) {
        for (final SuggestionEngine.Candidate c : engine.suggest(typed, "I ", 8, true, new Taps.Offsets(x, new float[x.length])).candidates) {
            if (c.word.equals(word)) {
                return c.score;
            }
        }
        return Integer.MIN_VALUE;
    }

    // ----- What is learned from it -----

    private static void testLearning() throws IOException {
        final SuggestionEngine engine = open();
        check("how -> are", true, words(engine, "how ", "").contains("are"));
        check("kya kar -> raha or rahe", true, words(engine, "kya kar ", "").toString().contains("rah"));
        check("kr rha -> hoon (other spellings)", true, words(engine, "main kr rha ", "").contains("hoon"));
        check("nothing after a number", "[]", words(engine, "call me at 5 ", "").toString());
        check("nothing for a lone apostrophe", "[]", words(engine, "how ", "'").toString());

        check("new word is unknown", false, engine.isValidWord("zorvex"));
        type(engine, "main zorvex dekh raha hoon", 1);
        check("typed once: still unknown", false, engine.isValidWord("zorvex"));
        check("typed once: not suggested", false, words(engine, "main ", "zorv").contains("zorvex"));
        type(engine, "main zorvex dekh raha hoon", 1);
        check("typed twice: known", true, engine.isValidWord("zorvex"));
        check("typed twice: completed", true, words(engine, "main ", "zorv").contains("zorvex"));
        check("typed twice: slip corrected", true, words(engine, "main ", "zorvwx").contains("zorvex"));
        check("next word learned", "zorvex", words(engine, "main ", "").get(0));
        type(engine, "I saw teh dog", 3);
        check("a slip typed 3 times isn't learned", false, engine.isValidWord("teh"));
        check("teh -> the", "the", words(engine, "I saw ", "teh").get(0));
        type(engine, "nice hahahahaha loooool wow", 4);
        check("hahahahaha isn't learned", false, engine.isValidWord("hahahahaha"));
        check("loooool isn't learned", false, engine.isValidWord("loooool"));
        type(engine, "mera PIN 4821 aur abc123 aur satyam@example.com", 5);
        check("no codes or addresses", false, engine.takeLearnedChanges().matches("(?s).*(4821|abc123|example).*"));

        type(engine, "I use QuickZap daily", 3);
        check("capitals kept", true, words(engine, "I use ", "quickz").contains("QuickZap"));
        type(engine, "Bazinga hai yeh", 3);
        check("capital at the start isn't part of the word", true, words(engine, "main ", "bazin").contains("bazinga"));
        type(engine, "Satyam bol raha hoon", 3);
        check("names keep their capital", true, words(engine, "main ", "satya").contains("Satyam"));
        type(engine, "main nhi aaunga", 6);
        check("own spelling preferred", true, words(engine, "main ", "").contains("nhi"));
        check("own spelling replaces the usual one", false, words(engine, "yeh ", "").contains("nahi") && words(engine, "yeh ", "").contains("nhi"));

        type(engine, "tu chutiya hai", 4);
        check("rude word isn't predicted", false, words(engine, "tu ", "").contains("chutiya"));

        engine.setHinglishEnabled(false);
        check("Hinglish off: no Hinglish next words", false, words(engine, "please ", "").contains("bata"));
        engine.setHinglishEnabled(true);

        // Offering and keeping the typed word
        check("new name is offered", true, engine.suggest("Vrantiko", "I met ", 3, true).isNewWordLikely);
        check("slip isn't offered", false, engine.suggest("recieve", "I will ", 3, true).isNewWordLikely);
        check("known word isn't offered", false, engine.suggest("lekin", "", 3, true).isNewWordLikely);
        check("code isn't offered", false, engine.suggest("xq7zz", "", 3, true).isNewWordLikely);
        engine.keepWord("Vrantiko");
        check("kept once: known", true, engine.isValidWord("Vrantiko"));
        check("kept once: completed", "Vrantiko", words(engine, "I met ", "vrant").get(0));
        engine.removeWord("vrantiko");
        check("kept word can be removed", false, engine.isValidWord("Vrantiko"));
        check("new line starts with a capital", true, Character.isUpperCase(words(engine, "ok\n", "").get(0).charAt(0)));
        engine.setCapitalizing(false);
        // "I" and "I'm" are always written with a capital, so look at the other words.
        boolean lower = true;
        for (final String word : words(engine, "ok. ", "")) {
            if (!word.equals("I") && !word.startsWith("I'")) {
                lower &= Character.isLowerCase(word.charAt(0));
            }
        }
        check("no capitals if switched off", true, lower);
        engine.setCapitalizing(true);

        // Which language comes first when nothing says it
        final SuggestionEngine habit = open();
        type(habit, "please send this before you leave work today because they need more time", 8);
        check("English writer: teh -> the", "the", words(habit, "", "teh").get(0));
        habit.clearLearned();
        type(habit, "mujhe abhi nahi pata yaar kya kar raha hai woh", 8);
        check("Hinglish writer: teh -> yeh", "yeh", words(habit, "", "teh").get(0));
        habit.close();

        // Saving and loading
        final File file = File.createTempFile("learned", ".txt");
        type(engine, "main zorvex dekh raha hoon", 1);
        SuggestionEngine.saveLearned(file, engine.takeLearnedChanges());
        check("nothing new to save", true, engine.takeLearnedChanges() == null);
        final SuggestionEngine restarted = open();
        check("file is read", true, restarted.loadLearned(file));
        check("new word survives a restart", true, words(restarted, "main ", "zorv").contains("zorvex"));
        check("next word survives a restart", words(engine, "main ", "").toString(), words(restarted, "main ", "").toString());
        check("capitals survive a restart", true, words(restarted, "I use ", "quickz").contains("QuickZap"));
        check("own spelling survives a restart", true, words(restarted, "main ", "").contains("nhi"));

        // Removing
        restarted.removeWord("zorvex");
        check("removed: unknown again", false, restarted.isValidWord("zorvex"));
        check("removed: not completed", false, words(restarted, "main ", "zorv").contains("zorvex"));
        check("removed: not predicted", false, words(restarted, "main ", "").contains("zorvex"));
        restarted.removeWord("hoon");
        check("removed dictionary word isn't predicted", false, words(restarted, "main kar raha ", "").contains("hoon"));
        check("removed dictionary word isn't completed", false, words(restarted, "main kar raha ", "hoo").contains("hoon"));
        SuggestionEngine.saveLearned(file, restarted.takeLearnedChanges());
        check("a removed word is gone from the file", false, Files.readString(file.toPath()).matches("(?s).*[wp]\t[^\n]*zorvex.*"));
        type(restarted, "main kar raha hoon", 3);
        check("typing it in full brings it back", true, words(restarted, "main kar raha ", "").contains("hoon"));
        restarted.clearLearned();
        SuggestionEngine.saveLearned(file, restarted.takeLearnedChanges());
        check("everything forgotten", 0, restarted.learnedWordCount());
        check("the file is empty too", 3L, Files.lines(file.toPath()).count());

        // Damaged files
        final String good = "avatartype-learned-words\t1\nclock\t5\nw\thello\t1\t2.0\t5\t0\n";
        for (final String bad : new String[] {"", "garbage", good, good + "w\tbroken\nend\n"}) {
            Files.writeString(file.toPath(), bad);
            check("damaged file is noticed", false, restarted.loadLearned(file));
            check("and nothing of it is used", 0, restarted.learnedWordCount());
        }
        restarted.close();
        engine.close();
        check("missing file is fine", true, open().loadLearned(new File("/does/not/exist")));
        file.delete();
    }

    /** A year of typing: it must stay small and fast. */
    private static void testSize() throws IOException {
        final SuggestionEngine engine = open();
        final Random random = new Random(1);
        final String[] made = new String[30_000];
        for (int i = 0; i < made.length; i++) {
            final StringBuilder word = new StringBuilder();
            for (int j = 0; j < 3 + random.nextInt(3); j++) {
                word.append("bdfghjklmnprstvz".charAt(random.nextInt(16))).append("aeiou".charAt(random.nextInt(5)));
            }
            made[i] = word.toString();
        }
        final long t0 = System.nanoTime();
        int messages = 0;
        for (; messages < 30_000; messages++) {
            final StringBuilder message = new StringBuilder();
            for (int j = 0; j < 8; j++) {
                // Few words are used often, many rarely.
                message.append(made[(int) (made.length * Math.pow(random.nextDouble(), 4))]).append(' ');
            }
            engine.learn(message.toString(), 0, true);
        }
        final double each = (System.nanoTime() - t0) / 1e6 / messages;
        final long t1 = System.nanoTime();
        final String content = engine.takeLearnedChanges();
        final double save = (System.nanoTime() - t1) / 1e6;
        final File file = File.createTempFile("learned", ".txt");
        SuggestionEngine.saveLearned(file, content);
        final long t2 = System.nanoTime();
        final SuggestionEngine again = open();
        final long t3 = System.nanoTime();
        check("big file is read", true, again.loadLearned(file));
        final double load = (System.nanoTime() - t3) / 1e6;
        final long t4 = System.nanoTime();
        for (int i = 0; i < 500; i++) {
            again.suggest("keyboa", "my new " + made[i] + " ", 8, true);
        }
        System.out.printf("INFO %d messages: learning %.2f ms each, %d words kept, file %d KB, save %.0f ms, open %.0f ms, load %.0f ms, suggest %.2f ms%n",
                messages, each, again.learnedWordCount(), file.length() / 1024, save, (t3 - t2) / 1e6, load, (System.nanoTime() - t4) / 1e6 / 500);
        check("limit on words", true, again.learnedWordCount() <= 6_000);
        check("limit on file size", true, file.length() < 1_500_000);
        check("one letter costs under 10 ms on a computer", true, (System.nanoTime() - t4) / 1e6 / 500 < 10);
        file.delete();
        engine.close();
        again.close();
    }

    public static void main(final String[] args) throws IOException {
        dict = args[0];
        testTypedText();
        testAutocorrect();
        testRealTyping();
        testLearning();
        testSize();
        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 2);
    }
}
