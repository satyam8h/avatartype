/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package com.avatartype.latinime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Cuts a text into words and says for each one which words stand in front of it. */
final class TextWords {
    /** Stands for the start of a sentence, where the previous word would be. */
    static final String START = "";
    /** Longer "words" are pasted keys, long addresses or a cat on the keyboard. */
    static final int MAX_LENGTH = 24;

    static final class Word {
        /** As written, without punctuation around it. */
        final String text;
        /** Position in the text. */
        final int start;
        final int end;
        /** The word before, in lower case; START at the start of a sentence; null if not known. */
        final String previous;
        /** The word before that one, like previous. */
        final String beforePrevious;
        /** The word before that one, like previous. */
        final String third;

        Word(final String text, final int start, final int end, final String previous, final String beforePrevious,
                final String third) {
            this.text = text;
            this.start = start;
            this.end = end;
            this.previous = previous;
            this.beforePrevious = beforePrevious;
            this.third = beforePrevious == null ? null : third;
        }
    }

    /** What stands in front of the cursor: the last three words, like in {@link Word}. */
    static final class Context {
        final String previous;
        final String beforePrevious;
        /** The word before [beforePrevious], or the start mark; null if there is none. */
        final String third;

        Context(final String previous, final String beforePrevious, final String third) {
            this.previous = previous;
            this.beforePrevious = beforePrevious;
            this.third = beforePrevious == null ? null : third;
        }
    }

    final List<Word> words = new ArrayList<>();
    /** The context for a word that would be typed after the text. */
    final Context end;

    /**
     * @param isFromStart whether the text begins at the start of the text field; if not, its first piece may be
     *                    half a word and is skipped
     */
    TextWords(final String text, final boolean isFromStart) {
        String previous = isFromStart ? START : null;
        String beforePrevious = null;
        String third = null;
        int i = 0;
        boolean isFirst = !isFromStart;
        while (i < text.length()) {
            final char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                if (c == '\n') {
                    previous = START;
                    beforePrevious = null;
                    third = null;
                }
                i++;
                isFirst = false;
                continue;
            }
            int end = i;
            while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
                end++;
            }
            int from = i;
            int to = end;
            while (from < to && !Character.isLetterOrDigit(text.charAt(from)) && !isMark(text.charAt(from))) {
                from++;
            }
            while (to > from && !Character.isLetterOrDigit(text.charAt(to - 1)) && !isMark(text.charAt(to - 1))) {
                to--;
            }
            final String token = text.substring(i, end);
            if (!isFirst && isWord(text, from, to)) {
                final String word = text.substring(from, to).replace('’', '\'');
                words.add(new Word(word, from, to, previous, beforePrevious, third));
                third = beforePrevious;
                beforePrevious = previous;
                previous = key(word);
            } else if (to > from) {
                // A number, an address, a code: what follows it says nothing.
                previous = null;
                beforePrevious = null;
                third = null;
            }
            if (SuggestionEngine.endsSentence(token)) {
                previous = START;
                beforePrevious = null;
                third = null;
            } else if (to > from && to < end && ",;:".indexOf(text.charAt(to)) >= 0) {
                beforePrevious = null;
                third = null;
            }
            isFirst = false;
            i = end;
        }
        this.end = new Context(previous, beforePrevious, third);
    }

    static String key(final String word) {
        return word.replace('’', '\'').toLowerCase(Locale.ROOT);
    }

    private static boolean isMark(final char c) {
        final int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
    }

    /** Letters only, with ' or - allowed between them. No numbers, no addresses. */
    private static boolean isWord(final String text, final int from, final int to) {
        if (to <= from || to - from > MAX_LENGTH) {
            return false;
        }
        for (int i = from; i < to; i++) {
            final char c = text.charAt(i);
            if (!Character.isLetter(c) && !isMark(c) && (i == from || i == to - 1 || c != '\'' && c != '’' && c != '-')) {
                return false;
            }
        }
        return true;
    }
}
