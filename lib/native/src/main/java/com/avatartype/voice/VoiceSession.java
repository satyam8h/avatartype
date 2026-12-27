/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.voice;

import java.util.Arrays;

/**
 * Cuts what the microphone hears into phrases: listens to the current phrase again and again while it grows, and hands it
 * over when the speaker pauses. Pure logic without Android, so it can be tested on a desktop (tools/voice/run.sh).
 *
 * [add] is called by the thread that records, [step] and [finish] by the one that works.
 */
public final class VoiceSession {
    /** Turns sound into text. */
    public interface Ear {
        /**
         * @param silenceAtEnd [0] becomes the seconds after the last letter
         * @return null if it was cancelled
         */
        String listen(short[] samples, int count, float[] silenceAtEnd);
    }

    public interface Listener {
        /** What the current phrase looks like so far. It may still change. */
        void onPhraseSoFar(String text);

        /** A finished phrase. */
        void onPhrase(String text);
    }

    private static final int RATE = VoiceEngine.SAMPLE_RATE;
    private static final int WINDOW = RATE / 50;
    /** A pause this long ends a phrase. */
    private static final float PAUSE = 0.64f;
    /** Long phrases get slow to listen to again, so they end at the first small pause, on slow phones earlier ... */
    private static final float LONG = 10f, LONG_IF_SLOW = 5f, SMALL_PAUSE = 0.24f;
    /** ... or in the quietest moment of the last seconds, when they are this many times as long. */
    private static final float TOO_LONG = 1.6f, SEARCH_BACK = 4f;
    /** Kept from before the first sound, so its beginning isn't cut off. */
    private static final float LEAD = 0.4f;
    private static final float NEW_SOUND = 0.4f;

    private final Ear mEar;
    private final Listener mListener;
    private short[] mSound = new short[RATE * 20];
    private int mCount = 0;
    private int mHeardUntil = 0;
    /** How loud the quiet moments are here. Rises slowly, falls at once. */
    private float mNoise = 200f;
    /** The length of sound that this phone listens to in one second. */
    private float mSpeed = 10f;
    private long mLastSpeech = 0;
    private long mTotal = 0;
    private float mLevel = 0;

    public VoiceSession(final Ear ear, final Listener listener) {
        mEar = ear;
        mListener = listener;
    }

    public synchronized void add(final short[] samples, final int count) {
        if (mCount + count > mSound.length) {
            // Only if the phone can't keep up at all. More than a minute isn't kept.
            if (mCount + count > RATE * 60) return;
            mSound = Arrays.copyOf(mSound, Math.max(mSound.length * 2, mCount + count));
        }
        System.arraycopy(samples, 0, mSound, mCount, count);
        mCount += count;
        mTotal += count;
        mLevel = loudness(samples, 0, count);
    }

    /** How loud it is right now, 0 to 1. */
    public synchronized float level() {
        return (float) Math.max(0, Math.min(1, Math.log10(Math.max(1, mLevel / Math.max(50, mNoise))) / 1.5));
    }

    /** Seconds since somebody said something. */
    public synchronized float secondsOfSilence() {
        return (float) (mTotal - mLastSpeech) / RATE;
    }

    private static float loudness(final short[] samples, final int from, final int to) {
        double sum = 0;
        for (int i = from; i < to; i++) sum += (double) samples[i] * samples[i];
        return to > from ? (float) Math.sqrt(sum / (to - from)) : 0;
    }

    /** Whether anything in there is louder than the background. Learns how loud the background is. */
    private boolean hasSound(final short[] sound, final int count) {
        int loud = 0;
        for (int i = 0; i + WINDOW <= count; i += WINDOW) {
            final float level = loudness(sound, i, i + WINDOW);
            if (level > Math.max(60f, mNoise * 2.2f)) loud++;
            mNoise = level < mNoise ? 0.7f * mNoise + 0.3f * level : Math.min(1500f, mNoise * 1.002f);
        }
        return loud >= 4;
    }

    private synchronized void drop(final int samples) {
        final int n = Math.max(0, Math.min(samples, mCount));
        System.arraycopy(mSound, n, mSound, 0, mCount - n);
        mCount -= n;
        mHeardUntil = 0;
    }

    /** @return false if there is nothing to do yet */
    public boolean step() {
        final short[] sound;
        synchronized (this) {
            if (mCount - mHeardUntil < NEW_SOUND * RATE) return false;
            sound = Arrays.copyOf(mSound, mCount);
            mHeardUntil = mCount;
        }
        return listenTo(sound, false);
    }

    /** Hands over what is left. */
    public void finish() {
        final short[] sound;
        synchronized (this) {
            sound = Arrays.copyOf(mSound, mCount);
        }
        listenTo(sound, true);
    }

    private boolean listenTo(final short[] sound, final boolean isLast) {
        if (!hasSound(sound, sound.length)) {
            drop(sound.length - (int) (LEAD * RATE));
            return true;
        }
        final float[] silence = new float[1];
        int count = sound.length;
        final float longPhrase = Math.max(LONG_IF_SLOW, Math.min(LONG, mSpeed));
        final int limit = (int) (TOO_LONG * longPhrase * RATE);
        if (count > limit) count = quietest(sound, limit - (int) (SEARCH_BACK * RATE), limit);
        final float seconds = (float) count / RATE;
        final long start = System.nanoTime();
        final String text = mEar.listen(sound, count, silence);
        if (text == null) return true;
        if (seconds > 1.5f) mSpeed = 0.7f * mSpeed + 0.3f * seconds / Math.max(0.02f, (System.nanoTime() - start) / 1e9f);
        if (text.isEmpty()) {
            // Noise. Its end may be the beginning of a word.
            if (seconds > 3) drop(count - RATE);
            mListener.onPhraseSoFar("");
            return true;
        }
        synchronized (this) {
            mLastSpeech = Math.max(mLastSpeech, mTotal - mCount + count - (long) (silence[0] * RATE));
        }
        if (isLast || count < sound.length || silence[0] >= PAUSE || seconds >= longPhrase && silence[0] >= SMALL_PAUSE) {
            // What came after the last letter may already belong to the next word.
            final float kept = count < sound.length ? 0 : Math.min(LEAD, silence[0] / 2);
            mListener.onPhrase(text);
            drop(count - (int) (kept * RATE));
            if (isLast && count < sound.length) finish();
        } else {
            mListener.onPhraseSoFar(text);
        }
        return true;
    }

    private static int quietest(final short[] sound, final int from, final int to) {
        final int width = RATE / 10;
        int best = to;
        float bestLevel = Float.MAX_VALUE;
        for (int i = from; i + width <= to; i += WINDOW) {
            final float level = loudness(sound, i, i + width);
            if (level < bestLevel) {
                bestLevel = level;
                best = i + width / 2;
            }
        }
        return best;
    }
}
