/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.voice;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

/** Hears Hindi and Hinglish speech with a voice pack (libnative/voice), on the phone and without any network. */
public final class VoiceEngine implements VoiceSession.Ear {
    public static final int SAMPLE_RATE = 16000;

    private static boolean sIsLoaded = false;
    private static boolean sIsUsable = false;

    private long mHandle;

    private VoiceEngine(final long handle) {
        mHandle = handle;
    }

    /** Whether this phone can do it: only 64-bit processors are fast enough. */
    public static synchronized boolean isSupported() {
        if (!sIsLoaded) {
            sIsLoaded = true;
            final String arch = String.valueOf(System.getProperty("os.arch"));
            if (arch.contains("64")) {
                sIsUsable = isLoading(arch.contains("aarch64") && hasDotProduct() ? "avatartype_voice_dot" : "avatartype_voice");
            }
        }
        return sIsUsable;
    }

    private static boolean isLoading(final String library) {
        try {
            System.loadLibrary(library);
            return true;
        } catch (final UnsatisfiedLinkError e) {
            return false;
        }
    }

    /** All processor cores have to have it, or a thread would crash when it moves to another core. */
    private static boolean hasDotProduct() {
        int cores = 0, able = 0;
        try (BufferedReader in = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (!line.startsWith("Features")) continue;
                cores++;
                final String features = line + " ";
                if (features.contains(" asimddp ") && features.contains(" asimdhp ")) able++;
            }
        } catch (final IOException e) {
            return false;
        }
        return cores > 0 && cores == able;
    }

    /** @throws IOException if the file isn't a usable voice pack; the message says why */
    public static VoiceEngine open(final File pack, final int threads) throws IOException {
        if (!isSupported()) throw new IOException("this phone is not supported");
        final String[] error = new String[1];
        final long handle = nativeOpen(pack.getAbsolutePath(), threads, error);
        if (handle == 0) throw new IOException(error[0]);
        return new VoiceEngine(handle);
    }

    @Override
    public synchronized String listen(final short[] samples, final int count, final float[] silenceAtEnd) {
        return mHandle == 0 ? null : nativeListen(mHandle, samples, count, silenceAtEnd);
    }

    public synchronized void close() {
        if (mHandle != 0) nativeClose(mHandle);
        mHandle = 0;
    }

    private static native long nativeOpen(String path, int threads, String[] error);
    private static native String nativeListen(long handle, short[] samples, int count, float[] silenceAtEnd);
    private static native void nativeClose(long handle);
}
