/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

package dev.patrickgold.florisboard.ime.editor

/**
 * Decides where words are suggested although the field asks for none (TYPE_TEXT_FLAG_NO_SUGGESTIONS).
 *
 * Browsers set that flag for their address bar, and for every web page field with autocomplete="off", which includes
 * the search box of Google. They mean "don't change what is typed". So words are offered there, but nothing is corrected,
 * added or learned by itself. Everywhere else (terminals, code editors, user names) the flag is obeyed.
 */
object SearchFields {
    fun areSuggestionsAllowed(info: FlorisEditorInfo): Boolean {
        val attributes = info.inputAttributes
        if (!attributes.flagTextNoSuggestions) return true
        if (CodeApps.isCodeApp(info.packageName)) return false
        return info.imeOptions.action == ImeOptions.Action.SEARCH || when (attributes.variation) {
            InputAttributes.Variation.URI,
            InputAttributes.Variation.FILTER,
            InputAttributes.Variation.WEB_EDIT_TEXT,
            -> true
            else -> false
        }
    }

    /** Whether the field can hold a web address as well as words. */
    fun canHoldAddress(info: FlorisEditorInfo): Boolean =
        info.inputAttributes.flagTextNoSuggestions || info.inputAttributes.variation == InputAttributes.Variation.URI

    /** Whether [textBefore] ends in the middle of something like "www.flipk", "https://" or "name@gm". */
    fun endsInAddress(textBefore: CharSequence): Boolean {
        for (i in textBefore.indices.reversed()) {
            val c = textBefore[i]
            if (c.isWhitespace()) return false
            if (c in "./:@") return true
        }
        return false
    }
}
