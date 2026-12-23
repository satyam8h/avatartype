/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

/**
 * Decides which part of a text field was typed by the user and is finished, so that only that is learned. Text that was
 * there before, was pasted or came from the app never counts, and a word that was corrected or deleted before the message
 * was sent isn't learned either: learning happens when the text leaves (sent, field closed, cursor moved away).
 * Pure logic without Android, so it can be tested on a desktop.
 */
public final class TypedText {
    /** Receives finished text. */
    public interface Learner {
        /**
         * @param text        text up to the cursor; may begin in the middle of a long text
         * @param from        words that begin here or later were typed by the user
         * @param isFromStart whether the text begins at the start of the text field
         */
        void learn(String text, int from, boolean isFromStart);
    }

    /** From this many typed characters on, the older half is learned without waiting for the end. */
    private static final int LONG_TEXT = 400;
    /** An app may report the text a few letters late while the user types fast. */
    private static final int LATE_LETTERS = 16;

    private final Learner mLearner;
    private boolean mIsAllowed = false;
    private String mText = "";
    private boolean mIsFromStart = false;
    /** How many characters at the end of mText were typed and not learned yet. */
    private int mTyped = 0;
    private boolean mIsDeleting = false;

    public TypedText(final Learner learner) {
        mLearner = learner;
    }

    /** A text field was opened (or the rules for it changed). Nothing is learned in it unless [isAllowed]. */
    public synchronized void onFieldOpened(final boolean isAllowed) {
        finish(false);
        mIsAllowed = isAllowed;
    }

    /** The text field is closing. */
    public synchronized void onFieldClosed() {
        finish(false);
        mIsAllowed = false;
    }

    /** Search, Go or Send on the keyboard: the last word is finished too. */
    public synchronized void onEnterAction() {
        finish(true);
    }

    /**
     * The user typed a key or picked a word.
     *
     * @param text            the text up to the cursor after that
     * @param committedLength how long the typed or picked text is
     */
    public synchronized void onTyped(final String text, final int committedLength, final boolean isFromStart) {
        if (!mIsAllowed) {
            return;
        }
        mIsDeleting = false;
        int same = 0;
        final int limit = Math.min(text.length(), mText.length());
        while (same < limit && text.charAt(same) == mText.charAt(same)) {
            same++;
        }
        final int removed = mText.length() - same;
        final int added = text.length() - same;
        // One key replaces at most the word at the cursor, and adds at most a space on each side. Anything else means
        // that the text changed in the meantime.
        if (added > committedLength + 2 || hasSpaceInside(mText.substring(same))) {
            finish(true);
            mTyped = Math.min(committedLength, text.length());
        } else {
            mTyped = Math.max(0, mTyped - removed) + added;
        }
        mText = text;
        mIsFromStart = isFromStart;
        if (mTyped > LONG_TEXT) {
            // Learn everything but the last few words, which may still be corrected.
            int cut = text.length() - LONG_TEXT / 2;
            while (cut < text.length() && !Character.isWhitespace(text.charAt(cut))) {
                cut++;
            }
            mLearner.learn(text.substring(0, cut), text.length() - mTyped, isFromStart);
            mTyped = text.length() - cut;
        }
    }

    private static boolean hasSpaceInside(final String text) {
        final String trimmed = text.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** The cursor is inside a word: half words must not be learned. */
    public synchronized void onInsideWord(final String text, final boolean isFromStart) {
        finish(false);
        mText = text;
        mIsFromStart = isFromStart;
    }

    /** The user is about to delete something. */
    public synchronized void onDelete() {
        mIsDeleting = true;
    }

    /** The text up to the cursor as the app reports it. */
    public synchronized void onReported(final String text, final boolean isFromStart) {
        if (!mIsAllowed || text.equals(mText)) {
            return;
        }
        if (mIsDeleting && mText.startsWith(text)) {
            mTyped = Math.max(0, mTyped - (mText.length() - text.length()));
            mText = text;
            mIsFromStart = isFromStart;
            mIsDeleting = false;
            return;
        }
        if (!text.isEmpty() && mText.startsWith(text) && mText.length() - text.length() <= LATE_LETTERS) {
            return; // The app is late, or the cursor moved a little; the next event will tell.
        }
        // Only the part of the text that is kept in view changed.
        if (!text.isEmpty() && (mText.endsWith(text) || text.endsWith(mText) && !mText.isEmpty())) {
            mTyped = Math.min(mTyped, text.length());
            mText = text;
            mIsFromStart = isFromStart;
            return;
        }
        onOtherChange(text, isFromStart);
    }

    /** Sent, pasted into, cursor moved, changed by the app: what was typed so far is finished. */
    private void onOtherChange(final String text, final boolean isFromStart) {
        // An empty field after typing means that the message was sent, so its last word is complete.
        finish(text.isEmpty() && !mIsDeleting);
        mText = text;
        mIsFromStart = isFromStart;
        mIsDeleting = false;
    }

    private void finish(final boolean isLastWordComplete) {
        if (mIsAllowed && mTyped > 0) {
            int end = mText.length();
            if (!isLastWordComplete) {
                while (end > 0 && (Character.isLetterOrDigit(mText.charAt(end - 1)) || mText.charAt(end - 1) == '\'')) {
                    end--;
                }
            }
            final int from = mText.length() - mTyped;
            if (end > from) {
                mLearner.learn(mText.substring(0, end), from, mIsFromStart);
            }
        }
        mText = "";
        mIsFromStart = false;
        mTyped = 0;
        mIsDeleting = false;
    }
}
