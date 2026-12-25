#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Builds hindi.bin, the model that turns Latin letters into Hindi script (HindiScript.java reads it).

    python3 tools/hindi/build.py DATA

DATA holds hin.zip (Aksharantar), uni.tsv and bi.tsv (made by count.sh). See docs/dictionaries.md for sources, licences
and why CI can't rebuild the file.
"""
import collections
import json
import math
import os
import struct
import subprocess
import sys
import zipfile

from units import MATRA, NUKTA, normal, units

HERE = os.path.dirname(os.path.abspath(__file__))
ASSET = os.path.join(HERE, "../../app/src/main/assets/ime/dict/latinime/hindi.bin")
# Dakshina's licence (share-alike) doesn't fit, and "Existing" doesn't say where its pairs come from.
LEFT_OUT = ("Dakshina", "Existing")

MIN_COUNT = int(os.environ.get("MIN_COUNT", 5))  # 40 would be 1 MB smaller but knows far fewer rare words
CHAT_SHARE = float(os.environ.get("CHAT_SHARE", 0.6))  # sentences with "I" and "you" are closest to chats
MIN_PAIR = int(os.environ.get("MIN_PAIR", 12))
MAX_PAIRS = int(os.environ.get("MAX_PAIRS", 300000))
STEP = 0.1
NO_WORD = 255


def quantised(log_probability):
    return max(0, min(254, round(-log_probability / STEP)))


def read_pairs(data):
    with zipfile.ZipFile(os.path.join(data, "hin.zip")) as z:
        for line in z.open("hin_train.json"):
            d = json.loads(line)
            latin, hindi = d["english word"].strip().lower(), normal(d["native word"])
            if d["source"] not in LEFT_OUT and latin.isascii() and latin.isalpha():
                yield latin, hindi, d["source"]


def spellings(data, ids, chat):
    """{unit: {letters: log probability}}, learned from the pairs."""
    cache = os.path.join(data, "counts.tsv")
    if not os.path.exists(cache) or "--align" in sys.argv:
        aligner = os.path.join(data, "align")
        subprocess.check_call(["g++", "-O3", "-march=native", "-o", aligner, os.path.join(HERE, "align.cpp")])
        with open(os.path.join(data, "pairs.txt"), "w") as f:
            for latin, hindi, weight in [(l, h, 1) for l, h, _ in read_pairs(data)] + chat:
                cut = units(hindi)
                if cut and len(latin) <= 30:
                    f.write(f"{latin}\t{weight}\t{' '.join(str(ids.setdefault(u, len(ids))) for u in cut)}\n")
        with open(os.path.join(data, "pairs.txt")) as i, open(cache, "w") as o:
            subprocess.check_call([aligner, "8"], stdin=i, stdout=o)
        json.dump([list(u) for u in ids], open(os.path.join(data, "ids.json"), "w"), ensure_ascii=False)
    for u in json.load(open(os.path.join(data, "ids.json"))):
        ids.setdefault(tuple(u), len(ids))
    names = {i: u for u, i in ids.items()}
    count = collections.defaultdict(collections.Counter)
    for line in open(cache):
        unit, letters, n = line.rstrip("\n").split("\t")
        count[names[int(unit)]]["" if letters == "-" else letters] += float(n)
    # Rare units borrow from the same letter elsewhere, and from the letter without its dot.
    family = collections.defaultdict(collections.Counter)
    for (text, kind), c in count.items():
        family[text, kind in "afbs"].update(c)
        if NUKTA in text:
            continue
        family[text.replace(NUKTA, ""), kind in "afbs", "plain"].update(c)
    out = {}
    for unit in ids:
        text, kind = unit
        c, n = count[unit], sum(count[unit].values())
        f = collections.Counter(family[text, kind in "afbs"])
        if NUKTA in text or not f:
            f.update(family[text.replace(NUKTA, ""), kind in "afbs", "plain"])
        total = sum(f.values()) or 1
        k = 20
        p = {s: (c[s] + k * f[s] / total) / (n + k) for s in set(c) | set(f)}
        p = {s: v for s, v in p.items() if v > 1e-4}
        # People leave out vowels ("nhi", "kr"), which the pairs hardly show.
        if text in MATRA or kind in "afbs":
            short = [s.rstrip("aeiou") for s in p]
            for s, bare in zip(list(p), short):
                if bare != s and (bare or text in MATRA) and p[s] > 0.02:
                    p[bare] = p.get(bare, 0) + VOWEL_LOSS * p[s]
        if text in "ंँ" and kind == "Se":  # "kaha" for "कहां"
            p[""] = max(p.get("", 0), NASAL_LOSS)
        if p:
            s = sum(p.values())
            out[unit] = {letters: math.log(v / s) for letters, v in p.items()}
    return out


NASAL_LOSS = float(os.environ.get("NASAL_LOSS", 0.3))
VOWEL_LOSS = float(os.environ.get("VOWEL_LOSS", 0.01))


def read_words(data):
    """{word: probability}"""
    every, chat = {}, {}
    for line in open(os.path.join(data, "uni.tsv"), encoding="utf-8"):
        word, n, c = line.rstrip("\n").split("\t")
        if int(n) >= MIN_COUNT:
            every[word], chat[word] = int(n), int(c)
    a, b = sum(every.values()), sum(chat.values())
    return {w: (1 - CHAT_SHARE) * every[w] / a + CHAT_SHARE * chat[w] / b for w in every}


def read_next(data, words):
    """{word before: {word: probability}} and {word before: share left for all other words}."""
    count, total, kinds = collections.defaultdict(dict), collections.Counter(), collections.Counter()
    totals = {}
    for index in (2, 3):
        totals[index] = 0
    rows = []
    for line in open(os.path.join(data, "bi.tsv"), encoding="utf-8"):
        before, word, n, c = line.rstrip("\n").split("\t")
        if word in words and (before == "^" or before in words):
            rows.append((before, word, int(n), int(c)))
            totals[2] += int(n)
            totals[3] += int(c)
    factor = CHAT_SHARE / (1 - CHAT_SHARE) * totals[2] / totals[3] if CHAT_SHARE < 1 else 1
    for before, word, n, c in rows:
        v = n + factor * c
        total[before] += v
        kinds[before] += 1
        count[before][word] = v
    pairs = []
    for before, following in count.items():
        for word, v in following.items():
            gain = v * (math.log(v / total[before]) - math.log(words[word]))
            if v >= MIN_PAIR and gain > 0:
                pairs.append((gain, before, word))
    pairs.sort(reverse=True)
    kept = collections.defaultdict(dict)
    for _, before, word in pairs[:MAX_PAIRS]:
        kept[before][word] = max(count[before][word] - 3, 1) / total[before]
    left = {}
    for before, following in kept.items():
        rest = 1 - sum(following.values())
        unused = 1 - sum(words[w] for w in following)
        left[before] = max(rest, 1e-3) / max(unused, 0.05)
        for word in following:
            following[word] += 0  # interpolation isn't needed: the pairs kept are frequent
    return kept, left


def fit(latin, cut, table):
    """Log probability that this word is spelled like this, best way."""
    best = {0: 0.0}
    for unit in cut:
        options = table.get(unit, {})
        following = {}
        for at, score in best.items():
            for letters, p in options.items():
                if latin.startswith(letters, at) and score + p > following.get(at + len(letters), -1e9):
                    following[at + len(letters)] = score + p
        best = following
    return best.get(len(latin), -1e9)


def main():
    data = sys.argv[1]
    ids = {}
    chat = []
    chat_file = os.path.join(HERE, "chat-spellings.tsv")
    if os.path.exists(chat_file):
        for line in open(chat_file, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                hindi, latin = line.rstrip("\n").split("\t")
                chat += [(s, normal(hindi), i) for i, s in enumerate(latin.split())]
    table = spellings(data, ids, [(l, h, 30) for l, h, _ in chat])
    words = read_words(data)
    for _, hindi, _ in chat:
        words.setdefault(hindi, 1e-6)
    cuts = {}
    for word in list(words):
        cut = units(word)
        if cut is None or any(u not in table for u in cut):
            del words[word]
        else:
            cuts[word] = cut
    print(len(words), "words")

    order = sorted(table)
    number = {u: i for i, u in enumerate(order)}
    out = bytearray(struct.pack(">II", 0x41564831, len(order)))

    def string(s):
        b = s.encode()
        out.append(len(b))
        out.extend(b)

    for unit in order:
        string(unit[0])
        out.append(unit[1] in ("e", "Ve", "Me", "Se"))
        options = sorted(table[unit].items(), key=lambda x: -x[1])
        out.extend(struct.pack(">H", len(options)))
        for letters, p in options:
            string(letters)
            out.append(quantised(p))

    # The tree of words.
    root = {}
    for word, cut in cuts.items():
        node = root
        for unit in cut:
            node = node.setdefault(number[unit], {})
        node["word"] = word
    nodes, unit_of, node_of = [root], [0], {}
    i = 0
    while i < len(nodes):
        for unit in sorted(k for k in nodes[i] if k != "word"):
            nodes.append(nodes[i][unit])
            unit_of.append(unit)
        if "word" in nodes[i]:
            node_of[nodes[i]["word"]] = i
        i += 1
    out += struct.pack(">I", len(nodes))
    out += struct.pack(f">{len(nodes)}H", *unit_of)
    out += bytes(quantised(math.log(words[n["word"]])) if "word" in n else NO_WORD for n in nodes)
    out += bytes(len(n) - ("word" in n) for n in nodes)
    print(len(nodes), "nodes")

    following, left = read_next(data, words)
    before = sorted((0 if w == "^" else node_of[w], w) for w in following)
    out += struct.pack(">I", len(before)) + struct.pack(f">{len(before)}I", *(n for n, _ in before))
    out += bytes(quantised(math.log(left[w])) for _, w in before)
    out += struct.pack(f">{len(before)}H", *(len(following[w]) for _, w in before))
    listed = [sorted((node_of[x], p) for x, p in following[w].items()) for _, w in before]
    for row in listed:
        for node, _ in row:
            out += node.to_bytes(3, "big")
    for row in listed:
        out += bytes(quantised(math.log(p)) for _, p in row)
    print(sum(map(len, listed)), "pairs after", len(before), "words")

    # Spellings the rules find unlikely.
    seen, known = collections.Counter(), set()
    for latin, hindi, source in read_pairs(data):
        if hindi in cuts and words[hindi] > 2e-7 and (latin, hindi) not in known:
            known.add((latin, hindi))
            seen[hindi] += 1
    fixed = collections.defaultdict(list)
    for latin, hindi in known:
        p = math.log(0.5 / seen[hindi])
        if p > fit(latin, cuts[hindi], table) + 1.5:
            fixed[latin].append((node_of[hindi], p))
    for latin, hindi, rank in chat:
        if hindi in cuts:
            fixed[latin] = [f for f in fixed[latin] if f[0] != node_of[hindi]] + [(node_of[hindi], -1 - 0.35 * rank)]
    fixed = {k: v for k, v in fixed.items() if v}
    out += struct.pack(">I", len(fixed))
    for latin in sorted(fixed):
        string(latin)
        entries = sorted(fixed[latin], key=lambda x: -x[1])[:6]
        out.append(len(entries))
        for node, p in entries:
            out += struct.pack(">IB", node, quantised(p))
    print(len(fixed), "fixed spellings")

    # Which unit follows which, for words that aren't in the list.
    after = [collections.Counter() for _ in range(len(order) + 1)]
    for word, cut in cuts.items():
        last = len(order)
        for unit in cut:
            after[last][number[unit]] += 1
            last = number[unit]
    for c in after:
        total = sum(c.values()) or 1
        out += bytes(quantised(math.log(c[u] / total)) if c[u] else NO_WORD for u in range(len(order)))
    target = os.environ.get("OUT_FILE", ASSET)
    open(target, "wb").write(out)
    print(f"{target}: {len(out) / 1e6:.2f} MB")


if __name__ == "__main__":
    main()
