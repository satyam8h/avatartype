# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Cuts a Hindi word into the units whose spelling in Latin letters is learned.

A unit is a letter or sign plus what its spelling depends on: a consonant is written differently with a vowel sign after
it ("m"), as half letter ("v"), with its own a at the start, before a full syllable, elsewhere, or at the end of a word.
"""
NUKTA, VIRAMA = "\u093c", "\u094d"
MATRA = set("ािीुूृॅेैॉोौॆॊॄ")
SIGNS = set("ंँः")
CONSONANTS = {chr(c) for c in range(0x915, 0x93A)}
VOWELS = set("अआइईउऊऋएऐऑओऔऍऎऒ")
LABIAL = set("पफबभम")
# U+0958 to U+095F: one character for a letter with a dot
PRECOMPOSED = {chr(0x958 + i): c + NUKTA for i, c in enumerate("कखगजडढफय")}


def normal(word):
    """One way of writing each word: letters with a dot are two characters, no invisible joiners."""
    word = word.replace("\u200c", "").replace("\u200d", "")
    return "".join(PRECOMPOSED.get(c, c) for c in word)


def units(word):
    """[(text, context)] or None if this isn't a well-formed Hindi word."""
    letters = []  # (text, kind)
    i, n = 0, len(word)
    while i < n:
        c = word[i]
        if c in CONSONANTS:
            i += 1
            if i < n and word[i] == NUKTA:
                c += NUKTA
                i += 1
            if i < n and word[i] == VIRAMA:
                if i + 1 == n or word[i + 1] not in CONSONANTS:
                    return None
                letters.append((c + VIRAMA, "v"))
                i += 1
            elif i < n and word[i] in MATRA:
                letters.append((c, "m"))
                letters.append((word[i], "M"))
                i += 1
            else:
                letters.append((c, "a"))
        elif c in VOWELS:
            letters.append((c, "V"))
            i += 1
        elif c in SIGNS and letters and letters[-1][1] in "aMV":
            letters.append((c, "S"))
            i += 1
        else:
            return None
    return finish(letters)


def finish(letters):
    out = []
    last = len(letters) - 1
    for i, (text, kind) in enumerate(letters):
        following = letters[i + 1] if i < last else None
        if kind == "a":
            if following is None:
                kind = "e"
            elif following[1] == "S":
                kind = "s"
            elif i == 0 or i == 1 and letters[0][1] == "v":
                kind = "f"
            elif following[1] == "m":
                kind = "b"
        elif kind in "MV" and following is None:
            kind = kind + "e"
        elif kind == "S":
            kind = "Se" if following is None else "Sl" if following[0][0] in LABIAL else "S"
        out.append((text, kind))
    return out or None
