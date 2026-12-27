/* Copyright (C) 2026 The Avatartype authors. All rights reserved. */

import com.avatartype.latinime.HindiToLatin;
import com.avatartype.voice.VoiceEngine;
import com.avatartype.voice.VoiceSession;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks the voice typing logic: VoiceTest TABLE [PACK RECORDING...]. Without a pack a fake ear is used, so CI needs no
 * download. Recordings are raw 16 kHz float samples; they are played one after the other with pauses, as if spoken live.
 */
public final class VoiceTest {
    private static void check(final String what, final boolean isRight) {
        if (!isRight) throw new AssertionError(what);
    }

    /** Hears one word per second of loud sound. */
    private static final class FakeEar implements VoiceSession.Ear {
        @Override
        public String listen(final short[] s, final int count, final float[] silence) {
            int loud = 0, last = 0;
            for (int i = 0; i < count; i++) if (Math.abs(s[i]) > 1000) { loud++; last = i; }
            silence[0] = (float) (count - last) / VoiceEngine.SAMPLE_RATE;
            return "shabd ".repeat(Math.round(loud / 14000f)).trim();
        }
    }

    private static List<String> play(final VoiceSession.Ear ear, final short[] sound, final double slowness) {
        final List<String> phrases = new ArrayList<>();
        final VoiceSession session = new VoiceSession(ear, new VoiceSession.Listener() {
            @Override public void onPhraseSoFar(final String text) {}
            @Override public void onPhrase(final String text) { phrases.add(text); }
        });
        final int piece = VoiceEngine.SAMPLE_RATE / 20;
        double busyUntil = 0;
        for (int at = 0; at + piece <= sound.length; at += piece) {
            final short[] part = java.util.Arrays.copyOfRange(sound, at, at + piece);
            session.add(part, piece);
            final double now = (double) at / VoiceEngine.SAMPLE_RATE;
            if (now < busyUntil) continue;
            final long start = System.nanoTime();
            session.step();
            busyUntil = now + (System.nanoTime() - start) / 1e9 * slowness;
        }
        session.finish();
        return phrases;
    }

    private static short[] tones(final double... seconds) {
        double total = 0;
        for (final double s : seconds) total += s;
        final short[] out = new short[(int) (total * VoiceEngine.SAMPLE_RATE)];
        final java.util.Random random = new java.util.Random(1);
        int at = 0;
        for (int k = 0; k < seconds.length; k++) {
            for (int i = 0; i < (int) (seconds[k] * VoiceEngine.SAMPLE_RATE) && at < out.length; i++, at++) {
                out[at] = (short) (random.nextGaussian() * 20 + (k % 2 == 1 ? 6000 * (i / 8 % 2 * 2 - 1) : 0));
            }
        }
        return out;
    }

    public static void main(final String[] args) throws Exception {
        final HindiToLatin latin = new HindiToLatin(Files.readAllBytes(Path.of(args[0])));
        check("table", latin.convert("फ्रेंडली भी होते हैं").equals("friendly bhi hote hain"));
        check("rules, " + latin.convert("जनता कहानी नमक मित्र"), latin.convert("जनता कहानी नमक मित्र").equals("janta kahani namak mitra"));
        check("written letter by letter", latin.convert("प्रीवाते फमिली टेम्पेरचरे").equals("private family temperature"));
        check("letter names", latin.convert("यूएसबी एसएससी").equals("usb ssc"));
        check("English letters stay", latin.convert("ok 5 बजे").equals("ok 5 baje"));
        check("three phrases", play(new FakeEar(), tones(1, 2, 1, 3, 1, 1, 2), 1).equals(
                List.of("shabd shabd", "shabd shabd shabd", "shabd")));
        check("silence says nothing", play(new FakeEar(), tones(30), 1).isEmpty());
        int words = 0;
        for (final String phrase : play(new FakeEar(), tones(1, 60, 1), 1)) words += phrase.split(" ").length;
        check("a minute without a pause is kept, words " + words, words >= 57 && words <= 72);
        System.out.println("voice rules hold");
        if (args.length < 2) return;

        final File pack = new File(args[1]);
        final File broken = File.createTempFile("pack", ".gguf");
        final byte[] all = Files.readAllBytes(pack.toPath());
        for (final int size : new int[] {0, 10, 5000, all.length / 2, all.length - 1000}) {
            Files.write(broken.toPath(), java.util.Arrays.copyOf(all, size));
            try {
                VoiceEngine.open(broken, 2);
                check("a broken pack is refused, " + size + " bytes", false);
            } catch (final IOException e) {
                System.out.println("broken pack of " + size + " bytes: " + e.getMessage());
            }
        }
        final VoiceEngine engine = VoiceEngine.open(pack, 2);
        int total = VoiceEngine.SAMPLE_RATE;
        final List<short[]> parts = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            final ByteBuffer in = ByteBuffer.wrap(Files.readAllBytes(Path.of(args[i]))).order(ByteOrder.LITTLE_ENDIAN);
            final short[] part = new short[in.remaining() / 4];
            for (int k = 0; k < part.length; k++) part[k] = (short) Math.max(-32768, Math.min(32767, in.getFloat() * 32768));
            parts.add(part);
            total += part.length + VoiceEngine.SAMPLE_RATE;
        }
        final short[] sound = new short[total];
        int at = VoiceEngine.SAMPLE_RATE;
        for (final short[] part : parts) {
            System.arraycopy(part, 0, sound, at, part.length);
            at += part.length + VoiceEngine.SAMPLE_RATE;
        }
        for (final double slowness : new double[] {1, 6}) {
            System.out.println("As fast as this computer / " + (int) slowness + ":");
            for (final String phrase : play(engine, sound, slowness)) System.out.println("   " + latin.convert(phrase));
        }
        engine.close();
    }
}
