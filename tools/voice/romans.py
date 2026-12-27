#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Builds hindi_latin.tsv, how voice typing writes Hindi words in Latin letters: python3 tools/voice/romans.py DATA

DATA is the folder of tools/hindi/count.sh. Everyday words come from the hand-written lists of this project, English ones from
Aksharantar's pairs whose Latin side is in the English dictionary. Words that the rules of HindiToLatin spell the same way
are left out.
"""
import collections
import importlib.util
import json
import os
import re
import subprocess
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, "../..")
sys.path.insert(0, os.path.join(ROOT, "tools/hindi"))
from units import normal  # noqa: E402

spec = importlib.util.spec_from_file_location("hinglish_build", os.path.join(ROOT, "tools/hinglish/build.py"))
hinglish = importlib.util.module_from_spec(spec)
spec.loader.exec_module(hinglish)

MIN_ENGLISH = int(os.environ.get("MIN_ENGLISH", 160))  # of about 250, 60 of them for a matching sound; rarer words are mostly chance
PROTECTED = int(os.environ.get("PROTECTED", 12))  # how often a word has to be in the Hindi text to count as Hindi


def one(word):
    return normal(word).replace("\u0901", "\u0902")


def bones(word):
    """Only the consonants, with letters that can sound the same made equal."""
    for a, b in (("tion", "shn"), ("sion", "shn"), ("ture", "ch"), ("ph", "f"), ("ck", "k"), ("kn", "n"), ("wr", "r"), ("dge", "j"),
                 ("ght", "t"), ("qu", "k"), ("x", "ks"), ("ce", "se"), ("ci", "si"), ("cy", "si"), ("ch", "C"), ("c", "k"),
                 ("q", "k"), ("sh", "s"), ("z", "s"), ("ge", "j"), ("gi", "j"), ("gy", "j"), ("w", "v")):
        word = word.replace(a, b)
    return re.sub(r"(.)\1+", r"\1", re.sub("[aeiouyh]", "", word).lower())


def similar(english, plain):
    """Whether both sound roughly alike. Pairs that don't are translations or mistakes in the data."""
    a, b = bones(english), bones(plain)
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        new = [i]
        for j, y in enumerate(b, 1):
            new.append(min(row[j] + 1, new[-1] + 1, row[j - 1] + (x != y)))
        row = new
    return row[-1] <= max(len(a), len(b)) // 4 and a[:1] == b[:1]


ASSETS = os.path.join(ROOT, "app/src/main/assets/ime/dict/latinime")
OUT = os.environ.get("OUT", "/tmp/avatartype-hosttest")


def java(name, *args, lines):
    env = {k: v for k, v in os.environ.items() if k != "JAVA_TOOL_OPTIONS"}
    result = subprocess.run(["java", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", f"-Djava.library.path={OUT}/build", "-cp",
                             f"{OUT}/classes", "RomansHelper", name, *args],
                            input="\n".join(lines) + "\n", capture_output=True, text=True, env=env, check=True)
    return result.stdout.split("\n")[:len(lines)]


def has_all_vowels(hindi, latin):
    """Whether the spelling has a vowel wherever the Hindi word writes one: "kahani" for कहानी, not "kahni"."""
    pattern = "[aeiou]*"
    for part in re.findall("[क-ह]़?[ािीुूेैोौॉ्ृ]?|[अ-औऑ]", hindi):
        if re.match("[अ-औऑ]", part):
            pattern += "[aeiouyw]*"
        else:
            pattern += "[b-df-hj-np-tv-z]" + ("*" if part[0] in "यवञङ" else "+") + ("[aeiouyw]+" if part[-1] in "ािीुूेैोौॉ" else "[aeiour]*")
    return re.fullmatch(pattern + "[nmhs]*", latin.replace("x", "ks")) is not None


def main():
    data = sys.argv[1]
    subprocess.check_call(["bash", os.path.join(ROOT, "tools/latinime-hosttest/build.sh")], stdout=subprocess.DEVNULL,
                          stderr=subprocess.DEVNULL, env={**os.environ, "OUT": OUT})
    subprocess.check_call(["javac", "-encoding", "UTF-8", "-cp", f"{OUT}/classes", "-d", f"{OUT}/classes",
                           os.path.join(HERE, "RomansHelper.java")])
    count = {}
    for line in open(os.path.join(data, "uni.tsv"), encoding="utf-8"):
        w, n, _ = line.split("\t")
        count[one(w)] = count.get(one(w), 0) + int(n)

    # All words whose sound is compared, in one go.
    sounds = {}

    def sound(word):
        return sounds[word]

    english = hinglish.read_english()
    suggested, recognised = hinglish.hinglish_words(english)
    names = {w.lower() for w in hinglish.name_words()}
    usable = {w: n for w, n in english.items() if re.fullmatch("[a-z]{3,}", w) and w not in hinglish.OFFENSIVE}
    table = {}

    # Everyday Hinglish, the most usual spelling.
    words = sorted(w for w in suggested if re.fullmatch("[a-z]{2,}", w))
    for latin, hindi in zip(words, java("hindi", ASSETS + "/hindi.bin", lines=words)):
        hindi = one(hindi)
        if hindi and (hindi not in table or suggested[latin] > suggested[table[hindi]]):
            table[hindi] = latin

    # If the plain spelling is a usual one, there is no reason for another: "kahani", not "kahni".
    keys = sorted(table)
    for hindi, plain in zip(keys, java("rules", lines=keys)):
        if not has_all_vowels(hindi, table[hindi]) or plain in suggested and suggested[plain] >= suggested[table[hindi]]:
            table[hindi] = plain

    # English words: from the pairs, and what the Hindi model makes of an English word. A Hindi word is only taken for an
    # English one if its plain spelling isn't good Hinglish already, or "aa jaana" would become "aa gone".
    found, pairs = collections.defaultdict(dict), []
    with zipfile.ZipFile(os.path.join(data, "hin.zip")) as z:
        for line in z.open("hin_train.json"):
            d = json.loads(line)
            latin = d["english word"].strip().lower()
            if d["source"] not in ("Dakshina", "Existing") and latin in usable:
                found[one(d["native word"])][latin] = usable[latin]
                pairs.append((one(d["native word"]), latin))
    words = sorted(usable)
    for latin, hindi in zip(words, java("hindi", ASSETS + "/hindi.bin", lines=words)):
        if hindi:
            found[one(hindi)][latin] = found[one(hindi)].get(latin, usable[latin]) + 60
    every = sorted({*found, *count, *table})
    sounds.update(zip(every, java("sound", lines=every)))
    attested = {(sound(hindi), latin) for hindi, latin in pairs}
    by_sound = collections.defaultdict(collections.Counter)
    for hindi, latins in found.items():
        for latin, n in latins.items():
            by_sound[sound(hindi)][latin] = max(by_sound[sound(hindi)][latin], n)
    # "phasta" (gets stuck) must not take the place of "fast": Hindi words ending like that have no vowel at the end.
    for hindi in [h for h, latin in table.items() if re.search("[क-ह]़?$", h) and latin[-1] in "aeiou" and h in found]:
        if any((sound(hindi), latin) in attested for latin in found[hindi]):
            del table[hindi]
    borrowed = {}
    common = sorted(h for h, n in count.items() if n >= (4 if h in found else 30) and h not in table and len(h) > 2)
    for hindi, plain in zip(common, java("rules", lines=common)):
        if plain in suggested or plain in recognised or plain in names or plain in ("mitra", "indra", "chandra", "shastra"):
            continue
        options = found.get(hindi) or by_sound.get(sound(hindi))
        if options:
            # Somebody has written this pair and it sounds alike, or it is a usual word with exactly the same sounds.
            fitting = [(n, latin) for latin, n in options.items() if similar(latin, plain) and (
                (sound(hindi), latin) in attested or n >= MIN_ENGLISH and bones(latin) == bones(plain))]
            fitting = [(n, latin) for n, latin in fitting if has_all_vowels(hindi, latin)
                       or len(latin) > 7 and hindi[-1] not in "ािीुूेैोौंँ"]
            if fitting:
                table[hindi] = max(fitting)[1]
                borrowed[hindi] = count[hindi]
    for name in (os.path.join(ROOT, "tools/hindi/chat-spellings.tsv"), os.path.join(HERE, "spellings.tsv")):
        for line in open(name, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                h, latin = line.rstrip("\n").split("\t")
                table[one(h)] = latin.split()[0] if name.endswith("chat-spellings.tsv") else latin
    keys = sorted(table)
    ruled = java("rules", lines=keys)
    # Speech recognition writes English words in ever new ways. Those that sound like a known English word and like no Hindi
    # word are found by their sound.
    hindi_sounds = {sound(h) for h, n in count.items() if n >= 30 and h not in borrowed}
    by_sound = {}
    for hindi in sorted(borrowed, key=borrowed.get):
        if len(sound(hindi)) >= 4 and sound(hindi) not in hindi_sounds and hindi in table:
            by_sound[sound(hindi)] = table[hindi]
    # The speech model also leaves out or mixes up vowels: "फमिली" for "फैमिली". Then the consonants have to do.
    every = sorted({*borrowed, *count})
    skeletons = dict(zip(every, java("skeleton", lines=every)))
    hindi_skeletons = {skeletons[h] for h, n in count.items() if n >= 30 and h not in borrowed}
    by_skeleton = {}
    for hindi in sorted(borrowed, key=lambda h: english[table[h]] + min(20, count[h] ** 0.5) if table.get(h) in english else 0):
        if skeletons[hindi] and skeletons[hindi] not in hindi_skeletons and hindi in table:
            by_skeleton[skeletons[hindi]] = table[hindi]
    kept = [(h, table[h]) for h, r in zip(keys, ruled) if r != table[h]]
    spoken = sorted((w for w, n in english.items() if n >= 100 and re.fullmatch("[a-z]{4,}", w) and w not in suggested
                     and w not in names and w not in hinglish.OFFENSIVE), key=lambda w: (-english[w], w))

    def write(protected, spoken):
        with open(path, "w", encoding="utf-8") as f:
            f.writelines(f"{h}\t{latin}\n" for h, latin in sorted(kept + protected))
            f.writelines(f"~{s}\t{latin}\n" for s, latin in sorted(by_sound.items()))
            f.writelines(f"^{s}\t{latin}\n" for s, latin in sorted(by_skeleton.items()))
            f.writelines(f"={w}\n" for w in spoken)

    # Hindi words that would be taken for English ones get a line of their own.
    path = os.path.join(ASSETS, "hindi_latin.tsv")
    hindi = sorted(h for h, n in count.items() if n >= PROTECTED and h not in borrowed and h not in dict(kept))
    write([], [])
    without = java("table", path, lines=hindi)
    write([], spoken)
    protected = [(h, a) for h, a, b in zip(hindi, without, java("table", path, lines=hindi)) if a != b]
    write(protected, spoken)
    print(len(protected), "protected,", len(spoken), "English words")
    print(len(table), "words,", len(kept), "of them against the rules,", len(by_sound), "sounds,", len(by_skeleton), "skeletons")


if __name__ == "__main__":
    main()
