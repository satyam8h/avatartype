#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Builds the Hinglish and the names/modern words dictionaries for the suggestion engine.

    python3 tools/hinglish/build.py [--leftovers]

Reads words.txt, verbs.txt, names.txt and from-dataset.txt next to this file and writes hinglish.dict and names.dict
(AOSP binary format version 202, read by libnative/latinime) into the app's assets. Same input, same output.
"""
import os
import re
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "../../app/src/main/assets/ime/dict/latinime")
VERSION = "1"

VARIANT_STEP = 9  # each further spelling of a word is a bit weaker than the one before it
WEAKEST = 45


# ---- Word lists ----

def lists(name):
    """Yields (spellings, strength) for the "@n" word lists."""
    strength = None
    for line in open(os.path.join(HERE, name), encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("@"):
            strength = int(line[1:])
            continue
        for entry in line.split():
            yield entry.split("/"), strength


# Known, so that they aren't "corrected" into something else, but never suggested.
OFFENSIVE = set("""chut choot chutiya chutia chutiye chutiyapa lund lunde gand gaand gandu gaandu bhosdi bhosdike bhosdiwala
madarchod behenchod bhenchod bc mc randi lauda loda lode laude jhaat jhant tatti saala saale""".split())
OFFENSIVE_FORMS = re.compile("^(chod|chud)(?!h)")


def is_offensive(word):
    return word in OFFENSIVE or OFFENSIVE_FORMS.match(word) is not None


def add(words, word, strength):
    strength = max(WEAKEST, min(250, strength))
    if len(word) > 1 or strength >= 170:
        words[word] = max(words.get(word, 0), strength)


def vowel(stem):
    return stem[-1] in "aeiou"


# How strong each form is compared with the stem's own strength.
def verb_forms(stem):
    """All regular forms of one spelling of a stem, as (form, offset)."""
    out = [(stem, -8)]
    for ending, offset in [
        ("na", 0), ("ne", -4), ("ni", -10), ("ta", -4), ("te", -8), ("ti", -8), ("naa", -35), ("taa", -38),
        ("kar", -14), ("ke", -10), ("kr", -40), ("ney", -38), ("tey", -40), ("nay", -50),
    ]:
        out.append((stem + ending, offset))
    if stem in ("de", "le"):
        s = stem[0]
        i = {"d": "diy", "l": "liy"}[s]
        out += [(s + "o", 5), (i + "a", 5), (i + "aa", -25), (i + "e", -5), (s + "i", 0), (s + "ee", -30), (s + "e", 5),
                (s + "unga", 0), (s + "oonga", -20), (s + "ungi", -8), (s + "ega", -2), (s + "egi", -8), (s + "enge", -4),
                (s + "ein", -12), (s + "en", -20), (s + "oge", -5), (s + "ogi", -14), (s + "ijiye", -5), (s + "ijiyega", -25),
                (s + "ijie", -25), (s + "u", -10), (s + "oon", -14), (s + "un", -18)]
        return out
    if stem in ("ho",):
        out += [("ho", 0), ("hoga", 0), ("hogi", -5), ("honge", -5), ("hoge", -12), ("hogaa", -30), ("houn", -40),
                ("hounga", -30), ("hoiye", -50), ("hoyega", -30), ("hoyegi", -34), ("hoega", -34), ("hoenge", -34)]
        return out
    if vowel(stem):
        # bata: bataya, bataye, batayi, batao, bataunga, batayega, batayenge, bataiye
        out += [(stem + e, o) for e, o in [
            ("ya", 2), ("yaa", -34), ("ye", -4), ("yi", -4), ("e", -14), ("i", -18), ("o", 2), ("oo", -36),
            ("unga", -4), ("oonga", -20), ("ungi", -10), ("oongi", -26), ("u", -8), ("un", -14), ("oon", -12), ("on", -40),
            ("yega", -4), ("ega", -12), ("yegi", -10), ("egi", -18), ("yenge", -6), ("enge", -14), ("yge", -45),
            ("yein", -14), ("yen", -14), ("ein", -14), ("en", -18), ("oge", -8), ("ogey", -36), ("ogi", -16),
            ("iye", -6), ("iyega", -26), ("iyee", -45), ("ie", -26), ("iyo", -45),
        ]]
        return out
    # bol: bola, bole, boli, bolo, bolunga, bolega, bolenge, boliye
    irregular_past = stem in ("kar", "kr")
    # The last "a" is dropped before a vowel: badal, but badla, badlo, badlunga.
    short = re.sub(r"([aeiou][^aeiou]+)a([^aeiou]+)$", r"\1\2", stem)
    if short != stem:
        out += [(stem + e, -34) for e in ("a", "o", "e", "i")]
    out += [(short + e, o) for e, o in [
        ("a", -60 if irregular_past else 0), ("e", -4), ("i", -20 if irregular_past else -4), ("ii", -40), ("o", 0), ("oo", -36),
        ("ey", -34), ("unga", -4), ("oonga", -20), ("ungi", -10), ("oongi", -26), ("u", -8), ("un", -16), ("oon", -12),
        ("ega", -4), ("egaa", -38), ("egi", -10), ("enge", -6), ("ein", -12), ("en", -14), ("oge", -8), ("ogey", -36), ("ogi", -16),
        ("iye", -8), ("iyega", -28), ("ie", -26), ("iyo", -45), ("wa", -40),
        ("wana", -30), ("wane", -34), ("wao", -34), ("waya", -34), ("waye", -38), ("wa", -36), ("wayi", -38),
    ]]
    return out


JOINED = ["do", "diya", "di", "de", "dena", "dunga", "dungi", "dega", "denge", "doge", "dogi", "dijiye", "dijiyega", "dein", "den", "lo", "liya", "li", "lena", "lunga", "lenge",
          "gaya", "gya", "gayi", "gyi", "gaye", "jao", "jaye", "jata", "jati", "jate", "jana", "jayega", "jayegi", "jayenge", "raha",
          "rahi", "rahe", "rha", "rhi", "rhe", "sakta", "sakti", "sakte", "skta", "skti", "skte", "chuka", "chuki"]


def inflections(word):
    """Plural and "with a word after it" forms: sadak: sadakein, sadakon; ladka: ladke, ladkon; ladki: ladkiyan."""
    if word.endswith("i") and len(word) > 3:
        return [word + "yan", word + "ya", word + "yon", word + "yo"]
    if word.endswith("a") and len(word) > 3:
        stem = word[:-1]
        return [stem + "e", stem + "on", stem + "o"]
    if not vowel(word) and len(word) > 2:
        return [word + e for e in ("on", "o", "ein", "en")]
    return []


LONG_AND_SHORT = [("aa", "a"), ("ee", "i"), ("oo", "u")]


def sound_alikes(word):
    """Other ways to write the same sounds: long vowels (dikhana: dikhaana), v/w, z/j, ph/f, cch/chh, final -ein/-en."""
    out = set()
    for long, short in LONG_AND_SHORT:
        for match in re.finditer(long, word):
            out.add(word[:match.start()] + short + word[match.end():])
        # Not at the end: "karnaa" is only typed for fun. Not next to another vowel: that is a different sound.
        for match in re.finditer(f"(?<![aeiou]){short}(?![aeiou]|$)", word):
            out.add(word[:match.start()] + long + word[match.end():])
    for word in [word]:
        for a, b in [("v", "w"), ("w", "v"), ("z", "j"), ("ph", "f"), ("chh", "ch"), ("cch", "chh"), ("cch", "chch"), ("q", "k"),
                     ("ksh", "x"), ("sh", "s"), ("ein$", "en"), ("ein$", "e"), ("ein$", "ey"), ("ye$", "yein"), ("ai", "e")]:
            other = re.sub(a, b, word, count=1)
            if other != word:
                out.add(other)
    return out


def hinglish_words(english):
    """Returns (words to suggest, further spellings that are only recognised when somebody types them)."""
    suggested, recognised = {}, {}
    usual = set()
    for spellings, strength in lists("words.txt"):
        usual.add(spellings[0])
        for i, spelling in enumerate(spellings):
            # Common words are often typed in two ways ("nahi", "nhi"). A single letter is a bad suggestion.
            is_suggested = i < (2 if strength >= 145 else 1) and len(spelling) > 1
            if i > 0 and re.search("(aa|ee|ii)$", spelling) and not re.search("(aa|ee|ii)$", spellings[0]):
                is_suggested = False  # "thaa" for "tha": fine to type, silly to suggest
            add(suggested if is_suggested else recognised, spelling, strength - VARIANT_STEP * i)
    for line in open(os.path.join(HERE, "verbs.txt"), encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        spellings, strength = line.split()
        joins = spellings.startswith("+")
        strength = int(strength)
        for i, stem in enumerate(spellings.lstrip("+").split("/")):
            for form, offset in verb_forms(stem):
                # Rare verbs only get their normal forms, or the dictionary fills up with spellings nobody types.
                if strength + offset - 14 * i >= WEAKEST and (strength >= 115 or offset > -25):
                    is_suggested = offset >= -18 if i == 0 else offset >= -4 and i == 1 and strength >= 150
                    add(suggested if is_suggested else recognised, form, strength + offset - 14 * i)
            if joins:
                for tail in JOINED:
                    add(recognised, stem + tail, strength - 62 - 12 * i)
    for line in open(os.path.join(HERE, "from-dataset.txt"), encoding="utf-8"):
        if not line.startswith("#") and line.strip():
            word, strength = line.split()
            add(suggested if int(strength) >= 105 else recognised, word, int(strength))
    nouns = [s[0] for s, strength in lists("words.txt") if strength <= 160]
    # Every recognised spelling hides a possible typing mistake, so the rules below only cover what is really common.
    for word, strength in list(suggested.items()):
        if len(word) > 3 and strength >= 105:
            for other in sound_alikes(word):
                add(recognised, other, strength - 60)
    for word in nouns:
        for form in inflections(word):
            add(recognised, form, 70)
    for word in OFFENSIVE:
        add(recognised, word, 90)
    # English already knows these. Only usual spellings stay (main, din, par), to complete and rank them as Hinglish.
    def is_english(word):
        # A rare name ("Jana") must not hide a common Hinglish word, a common one ("Sam") may.
        return word in english and not (word in CAPITAL_ONLY and english[word] < 100)

    suggested = {w: s for w, s in suggested.items() if not is_english(w) or w in usual}
    recognised = {w: s for w, s in recognised.items() if not is_english(w) and w not in suggested}
    return suggested, recognised


# English and chat words whose short forms are as common as those of Hinglish words.
SHORTENED_ENGLISH = """please message reply hello because tomorrow weekend about before people really good morning night
thanks love back birthday call come phone sorry seriously probably definitely friend number okay have what when where with
your from this that they would should could just know think work school college class exam""".split()


# Abbreviations from chats that aren't words of any dictionary.
TEXTING = """abt afaik afk aka asap atm bae bby bc bcoz bcz bday bf bff bih brb brh bro btw cba congo coz cuz cya dm dms dnt def dw
fam fb fomo ftw fwiw fyi gf gg gm gn gonna gotta gimme gr8 gtg gud hbd hbu hmu hru icymi idc idgaf idk iirc ikr ily imo imho
irl istg jk kk lemme lmao lmk lol lolz mf mins msg msgs nbd ngl np nvm obv ofc ok okk okie okies omg omw orz otw outta pic
pics pls plz ppl prob probs prolly ptm rn rofl sd shld shoulda smh sry srsly srs sup sus tba tbf tbh tc tfw tgif thnk thnks
thnx tho thru tht thx tmi tmr tmrw tnx ttyl ty tysm txt ur vc vibe wanna wassup wbu wdym whts wkend wknd wtf wya wyd xoxo ya
yaa yea yolo yoo yup yt ytd insta snap oye abe hlo hii hiii hmm hmmm haan uff arey""".split()


def short_forms(suggested, recognised, english):
    """Common words without some of their vowels: "krna", "hmesha", "tmrw". Autocorrect must leave them alone."""
    common = [w for w, s in suggested.items() if s >= 118 and 3 <= len(w) <= 9]
    out = {w: 60 for w in TEXTING if w.isalpha() and w not in english}
    for word in SHORTENED_ENGLISH:  # Without all vowels only: a single missing one is a slip in English.
        out[word[0] + re.sub("[aeiou]", "", word[1:])] = 60
    for word in common:
        places = [i for i, c in enumerate(word) if c in "aeiou" and i > 0]
        for mask in range(1, 1 << len(places)):
            gone = {p for k, p in enumerate(places) if mask >> k & 1}
            form = "".join(c for i, c in enumerate(word) if i not in gone)
            if len(form) >= 2 and form not in english and form not in suggested and form not in recognised:
                out[form] = 60
            elif len(form) >= 2 and form in CAPITAL_ONLY and english[form] < 100:
                out[form] = 60
    return out


def name_words():
    words = {}
    for spellings, strength in lists("names.txt"):
        for i, spelling in enumerate(spellings):
            add(words, spelling, strength - VARIANT_STEP * i)
    return words


# ---- English words, to leave out extra spellings that would only get in the way of English ----

CAPITAL_ONLY = set()


def read_english():
    """Words of main_en.dict with their strength, in lower case.

    CAPITAL_ONLY gets those that English only has with a capital: "WO", "Jana". Nobody means them by "wo" and "jana".
    """
    data = open(os.path.join(ASSETS, "main_en.dict"), "rb").read()
    small = set()
    words, stack = {}, [(struct.unpack(">I", data[8:12])[0], "")]
    while stack:
        pos, prefix = stack.pop()
        count, pos = data[pos], pos + 1
        if count >= 0x80:
            count, pos = (count & 0x7F) << 8 | data[pos], pos + 1
        for _ in range(count):
            flags, pos = data[pos], pos + 1
            chars = prefix
            while data[pos] != 0x1F:
                if data[pos] >= 0x20:
                    chars, pos = chars + chr(data[pos]), pos + 1
                else:
                    chars, pos = chars + chr(int.from_bytes(data[pos:pos + 3], "big")), pos + 3
                if not flags & 0x20:
                    break
            else:
                pos += 1
            strength = -1
            if flags & 0x10:
                strength, pos = data[pos], pos + 1
            size = flags >> 6
            if size:
                stack.append((pos + int.from_bytes(data[pos:pos + size], "big"), chars))
                pos += size
            if flags & 0x08:
                pos += struct.unpack(">H", data[pos:pos + 2])[0]
            assert not flags & 0x04, "word pairs aren't supported"
            if strength >= 0 and not flags & 0x02:
                words[chars.lower()] = max(words.get(chars.lower(), 0), strength)
                if chars == chars.lower():
                    small.add(chars)
    CAPITAL_ONLY.clear()
    CAPITAL_ONLY.update(set(words) - small)
    return words


# ---- Binary format, see libnative/latinime/src/dictionary/structure/v2 ----

class Node:
    __slots__ = ("chars", "strength", "is_offensive", "children", "start", "size", "address_size")

    def __init__(self, chars, strength):
        self.chars, self.strength, self.children = chars, strength, None
        self.address_size = 1
        self.is_offensive = False


class Array:
    __slots__ = ("nodes", "start")

    def __init__(self, nodes):
        self.nodes, self.start = nodes, 0


def make_array(entries, before=""):
    """entries: sorted (rest of the word, strength)."""
    nodes, i = [], 0
    while i < len(entries):
        j = i
        while j < len(entries) and entries[j][0][0] == entries[i][0][0]:
            j += 1
        group = entries[i:j]
        common = os.path.commonprefix([group[0][0], group[-1][0]])
        node = Node(common, group[0][1] if group[0][0] == common else None)
        node.is_offensive = node.strength is not None and is_offensive(before + common)
        rest = [(w[len(common):], s) for w, s in group if len(w) > len(common)]
        if rest:
            node.children = make_array(rest, before + common)
        nodes.append(node)
        i = j
    return Array(nodes)


def flatten(array, out):
    out.append(array)
    for node in array.nodes:
        if node.children:
            flatten(node.children, out)
    return out


def node_size(node):
    chars = len(node.chars) + (1 if len(node.chars) > 1 else 0)
    return 1 + chars + (node.strength is not None) + (node.address_size if node.children else 0)


def encode(words, description, dictionary_id):
    for word in words:
        assert all(0x20 <= ord(c) < 0x7F for c in word), word
    root = make_array(sorted(words.items()))
    arrays = flatten(root, [])
    while True:
        position = 0
        for array in arrays:
            array.start = position
            position += 1 if len(array.nodes) < 0x80 else 2
            for node in array.nodes:
                node.start = position
                position += node_size(node)
        grown = False
        for array in arrays:
            for node in array.nodes:
                if node.children:
                    field = node.start + node_size(node) - node.address_size
                    offset = node.children.start - field
                    needed = 1 if offset < 0x100 else 2 if offset < 0x10000 else 3
                    if needed > node.address_size:
                        node.address_size, grown = needed, True
        if not grown:
            break
    body = bytearray()
    for array in arrays:
        n = len(array.nodes)
        body += bytes([n]) if n < 0x80 else struct.pack(">H", n | 0x8000)
        for node in array.nodes:
            flags = 0x20 if len(node.chars) > 1 else 0
            if node.strength is not None:
                flags |= 0x10
            if node.is_offensive:
                flags |= 0x01
            if node.children:
                flags |= node.address_size << 6
            body.append(flags)
            body += node.chars.encode("ascii")
            if len(node.chars) > 1:
                body.append(0x1F)
            if node.strength is not None:
                body.append(node.strength)
            if node.children:
                offset = node.children.start - len(body)
                body += offset.to_bytes(node.address_size, "big")
    attributes = {"description": description, "locale": "en", "dictionary": dictionary_id, "date": "1798000000",
                  "version": VERSION}
    header = b"".join(k.encode() + b"\x1f" + v.encode() + b"\x1f" for k, v in attributes.items())
    return struct.pack(">IHHI", 0x9BC13AFE, 202, 0, 12 + len(header)) + header + bytes(body)


def main():
    if not os.path.exists(os.path.join(HERE, "from-dataset.txt")):
        open(os.path.join(HERE, "from-dataset.txt"), "w").close()
    english = read_english()
    suggested, recognised = hinglish_words(english)
    for words, name, description, dictionary_id in [
        (suggested, "hinglish.dict", "Hinglish", "main:en-hinglish"),
        (recognised, "hinglish_spellings.dict", "Further Hinglish spellings", "main:en-hinglish-spellings"),
        (short_forms(suggested, recognised, english), "short_forms.dict", "Short forms autocorrect leaves alone", "main:en-short"),
        (name_words(), "names.dict", "Names and modern words", "main:en-names"),
    ]:
        data = encode(words, description, dictionary_id)
        with open(os.path.join(ASSETS, name), "wb") as f:
            f.write(data)
        print(f"{name}: {len(words)} words, {len(data) / 1024:.0f} KB")
        if "--words" in sys.argv:
            with open(f"/tmp/{name}.txt", "w") as f:
                f.writelines(f"{w} {s}\n" for w, s in sorted(words.items()))


if __name__ == "__main__":
    main()
