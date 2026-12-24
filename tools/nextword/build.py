#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Builds the starter data for next-word suggestions: which word follows which, in English and in Hinglish.

The app ships only these statistics, no text. What the owner types is learned on the phone on top of them.
Reads the two phrase lists and three datasets, which have to be cloned into one folder (default
/home/claude/ds, or DATASETS=...): Synthetic-Persona-Chat and Taskmaster (Google, CC BY 4.0) and hinglish-top-dataset
(Google, Apache 2.0). Their test parts are never used: they measure the result.
Usage: build.py [--sentences FILE]   (writes the test sentences for the exam)
"""
import collections, csv, glob, itertools, json, math, os, re, struct, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, "..", "..")
ASSETS = os.path.join(ROOT, "app/src/main/assets/ime/dict/latinime")
DATASETS = os.environ.get("DATASETS", "/home/claude/ds")
sys.path.insert(0, os.path.join(HERE, "..", "hinglish"))
import build as hinglish  # noqa: E402  (tools/hinglish/build.py)

csv.field_size_limit(10 ** 9)
START = "<s>"
WORD = re.compile(r"[a-z]+(?:['-][a-z]+)*")
MAX_WORDS = 14000
# The datasets are talks with assistants. Their favourite topics would show up everywhere, so they count less.
ASSISTANT = set("""alarm alarms alarmon reminder reminders timer timers playlist weather temperature forecast traffic song songs
music play set remind pandora spotify bot assistant snooze pizza order ordering uber lyft tickets ticket coffee drink""".split())
ASSISTANT_SHARE = 0.15
PHRASES_IN_ENGLISH = 0.3
ENGLISH, HINGLISH = 0, 1


def persona(name):
    with open(f"{DATASETS}/Synthetic-Persona-Chat/data/{name}", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            for line in row["Best Generated Conversation"].split("\n"):
                match = re.match(r"\s*User ?\d ?: ?(.*)", line)
                if match:
                    yield match.group(1)


def taskmaster():
    for name in sorted(glob.glob(f"{DATASETS}/Taskmaster/TM-1-2019/*dialogs.json")
                       + glob.glob(f"{DATASETS}/Taskmaster/TM-2-2020/data/*.json")):
        with open(name, encoding="utf-8") as f:
            for conversation in json.load(f):
                for part in conversation["utterances"]:
                    if part["speaker"] == "USER":
                        yield part["text"]


def hinglish_top(name):
    with open(f"{DATASETS}/hinglish-top-dataset/Dataset/{name}", encoding="utf-8") as f:
        for row in csv.DictReader(f, delimiter="\t", quoting=csv.QUOTE_NONE):
            yield row["cs_query"]


def phrases(name):
    """All sentences of a phrase list as (text, weight)."""
    for line in open(os.path.join(HERE, name), encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = [p[1:-1].split("|") if p.startswith("{") else [p] for p in re.findall(r"\{[^}]*\}|[^{}]+", line)]
        texts = [re.sub(r"\s+", " ", "".join(c)).strip() for c in itertools.product(*parts)]
        for text in texts:
            yield text, 1 / math.sqrt(len(texts))


def sentences(text):
    """Lists of lower-case words; a number or symbol starts a new list without the start mark."""
    text = text.replace("’", "'").replace("`", "'").replace(" ' ", "'")
    for sentence in re.split(r"[.!?\n]+", text):
        words = [START]
        for token in sentence.split():
            core = token.strip("\"'()[]{}*~_,;:-").lower()
            if WORD.fullmatch(core):
                words.append(core)
            elif core:
                if len(words) > 1:
                    yield words
                words = []
            if token[-1] in ",;:":  # The word after a comma follows only loosely.
                yield words
                words = words[-1:]
        if len(words) > 1:
            yield words


def spellings():
    """Other spelling -> usual spelling, for Hinglish words that can't be mistaken for another word."""
    group_of = collections.defaultdict(set)
    for forms, _ in hinglish.lists("words.txt"):
        for form in forms:
            group_of[form].add(forms[0])
    english = hinglish.read_english()
    first = {next(iter(g)) for g in group_of.values()}
    return {form: next(iter(g)) for form, g in group_of.items()
            if len(g) == 1 and form not in first and english.get(form, 0) < 100}


class Counts:
    def __init__(self):
        self.words = collections.Counter()
        self.pairs = collections.defaultdict(collections.Counter)
        self.triples = collections.defaultdict(collections.Counter)
        self.quads = collections.defaultdict(collections.Counter)

    def add(self, words, weight, is_assistant=False):
        for i in range(1, len(words)):
            self.words[words[i]] += weight
            if is_assistant and words[i] in ASSISTANT:
                if i > 1 and words[i - 1] in ASSISTANT:
                    continue
                self.pairs[words[i - 1]][words[i]] += weight * ASSISTANT_SHARE
                continue
            self.pairs[words[i - 1]][words[i]] += weight
            if i > 1:
                self.triples[words[i - 2], words[i - 1]][words[i]] += weight
            if i > 2:
                self.quads[words[i - 3], words[i - 2], words[i - 1]][words[i]] += weight


def shares(counter, extra):
    """Counts -> probabilities; [extra] keeps some of the probability for words that were never seen."""
    total = sum(counter.values()) + extra
    return {w: c / total for w, c in counter.items()}


def mix(main, other, main_share):
    if not other or not main:
        return main or other or {}
    return {w: main_share * main.get(w, 0) + (1 - main_share) * other.get(w, 0) for w in set(main) | set(other)}


def tables(counts, allowed, min_count, min_context, pair_top, triple_top, extra):
    pairs, triples, quads = {}, {}, {}
    for context, counter in counts.pairs.items():
        if sum(counter.values()) >= min_context:
            p = shares(counter, extra)
            pairs[context] = {w: p[w] for w, c in counter.most_common(pair_top * 3) if c >= min_count and w in allowed}
    for context, counter in counts.triples.items():
        if sum(counter.values()) >= min_context * 1.5:
            p = shares(counter, extra)
            triples[context] = {w: p[w] for w, c in counter.most_common(triple_top * 3) if c >= min_count and w in allowed}
    # Three words back: only contexts seen often, and only clear followers. Rarer ones are left to the triples.
    for context, counter in counts.quads.items():
        if sum(counter.values()) >= min_context * QUAD_CONTEXT:
            p = shares(counter, extra)
            quads[context] = {w: p[w] for w, c in counter.most_common(triple_top * 3)
                              if c >= min_count * QUAD_COUNT and w in allowed}
    return pairs, triples, quads


QUAD_CONTEXT = float(os.environ.get("QUAD_CONTEXT", "2"))
QUAD_COUNT = float(os.environ.get("QUAD_COUNT", "1"))
QUAD_TOP = int(os.environ.get("QUAD_TOP", "6"))


def top(table, n):
    out = {}
    for context, followers in table.items():
        best = sorted(followers.items(), key=lambda e: (-e[1], e[0]))[:n]
        if best:
            out[context] = best
    return out


def quantise(p):
    return max(0, min(255, round(-math.log(p) * 20)))


def main():
    english_words = hinglish.read_english()
    suggested, recognised = hinglish.hinglish_words(english_words)
    names = hinglish.name_words()
    form_of_name = {w.lower(): w for w in names}
    alias = spellings()

    def usable(word):
        return (word in english_words or word in suggested or word in form_of_name) and not hinglish.is_offensive(word)

    # English
    english = Counts()
    capital, seen = collections.Counter(), collections.Counter()
    for source, weight in [(persona("Synthetic-Persona-Chat_train.csv"), 1.0),
                           (persona("New-Persona-New-Conversations.csv"), 1.0), (taskmaster(), 0.1)]:
        for text in source:
            for words in sentences(text):
                english.add(words, weight, True)
            for word in re.findall(r"(?<=[a-z,] )[A-Za-z][A-Za-z'-]*", text):
                seen[word.lower()] += 1
                capital[word.lower()] += word[0].isupper()

    # Hinglish: the dataset is about alarms, weather and messages, so the chat phrases count more.
    dataset, chat, english_chat = Counts(), Counts(), Counts()
    for name in ["Human Annotated Data/train.tsv", "Synthetically Generated Data/train.tsv"]:
        for text in hinglish_top(name):
            for words in sentences(text):
                dataset.add([alias.get(w, w) for w in words], 1.0, True)
    for text, weight in phrases("hinglish-phrases.txt"):
        for words in sentences(text):
            chat.add([alias.get(w, w) for w in words], weight)

    for text, weight in phrases("english-phrases.txt"):
        for words in sentences(text):
            english_chat.add(words, weight)

    allowed = {w for c in itertools.chain(english.pairs.values(), english_chat.pairs.values(), dataset.pairs.values(), chat.pairs.values()) for w in c
               if usable(w) and (len(w) > 1 or w in "iau")}
    e2, e3, e4 = tables(english, allowed, 4, 12, 24, 10, 5)
    d2, d3, d4 = tables(dataset, allowed, 4, 12, 20, 6, 10)
    c2, c3, c4 = tables(chat, allowed, 0.01, 0.05, 40, 20, 0.5)
    p2, p3, p4 = tables(english_chat, allowed, 0.01, 0.05, 40, 20, 0.5)
    e2 = {c: mix(p2.get(c), e2.get(c), PHRASES_IN_ENGLISH) for c in set(p2) | set(e2)}
    e3 = {c: mix(p3.get(c), e3.get(c), PHRASES_IN_ENGLISH) for c in set(p3) | set(e3)}
    # A sentence in a chat rarely starts like an order to a voice assistant.
    h2 = {c: mix(c2.get(c), d2.get(c), 0.9 if c == START else 0.7) for c in set(c2) | set(d2)}
    h3 = {c: mix(c3.get(c), d3.get(c), 0.7) for c in set(c3) | set(d3)}
    e4 = {c: mix(p4.get(c), e4.get(c), PHRASES_IN_ENGLISH) for c in set(p4) | set(e4)}
    h4 = {c: mix(c4.get(c), d4.get(c), 0.7) for c in set(c4) | set(d4)}
    result = [(top(e2, 24), top(e3, 8), top(e4, QUAD_TOP)), (top(h2, 30), top(h3, 10), top(h4, QUAD_TOP))]

    # Keep the words that are used most.
    use = collections.Counter()
    for tables_of_language in result:
        for table in tables_of_language:
            for context, followers in table.items():
                for w, p in followers:
                    use[w] += p
                for w in (context if isinstance(context, tuple) else (context,)):
                    use[w] += 0.5
    del use[START]
    words = [START] + sorted(sorted(use, key=lambda w: (-use[w], w))[:MAX_WORDS])
    number = {w: i for i, w in enumerate(words)}

    def display(word):
        if word in form_of_name and english_words.get(word, 0) < 110:  # "up" is not Uttar Pradesh.
            return form_of_name[word]
        if word in ("i", "i'm", "i'll", "i've", "i'd") or seen[word] >= 50 and capital[word] > 0.97 * seen[word]:
            return word[0].upper() + word[1:]
        return word

    out = bytearray(b"AVNW" + struct.pack(">BH", 3, len(words)))
    for word in words:
        only_hinglish = word in suggested and word not in english_words and word not in form_of_name
        text = display(word).encode()
        out += struct.pack(">B", len(text) | (128 if only_hinglish else 0))
        out += text
    # How common each word is in either language.
    chat_words = collections.Counter()
    for counts, share in [(dataset, 0.4), (chat, 0.6)]:
        total = sum(counts.words.values())
        for w, c in counts.words.items():
            chat_words[w] += share * c / total
    total = sum(english.words.values())
    for word in words:
        out += struct.pack(">BB", quantise(max(english.words[word] / total, 3e-6)), quantise(max(chat_words[word], 3e-6)))
    aliases = sorted((a, number[w]) for a, w in alias.items() if w in number and a not in number)
    out += struct.pack(">H", len(aliases))
    for text, target in aliases:
        out += struct.pack(">B", len(text)) + text.encode() + struct.pack(">H", target)
    # Version 3: per language pairs, triples (key: two word numbers in 4 bytes) and quads (three in 8 bytes).
    for tables_of_language in result:
        for size, table in zip((4, 4, 8), tables_of_language):
            rows = []
            for context, followers in table.items():
                context = context if isinstance(context, tuple) else (START, context)
                if all(w in number for w in context):
                    key = 0
                    for w in context:
                        key = key * 65536 + number[w]
                    row = [(number[w], quantise(p)) for w, p in followers if w in number]
                    if row:
                        rows.append((key, row))
            rows.sort()
            out += struct.pack(">II", len(rows), sum(len(r) for _, r in rows))
            out += b"".join(struct.pack(">I" if size == 4 else ">Q", key) for key, _ in rows)
            out += b"".join(struct.pack(">B", len(row)) for _, row in rows)
            out += b"".join(struct.pack(">H", w) for _, row in rows for w, _ in row)
            out += b"".join(struct.pack(">B", q) for _, row in rows for _, q in row)
            print(len(rows), "contexts,", sum(len(r) for _, r in rows), "followers")
    with open(os.path.join(ASSETS, "next_words.bin"), "wb") as f:
        f.write(out)
    print(f"next_words.bin: {len(words)} words, {len(aliases)} other spellings, {len(out) / 1024:.0f} KB")
    for table, context in [(0, "how"), (0, "i"), (0, START), (1, "kya"), (1, "main"), (1, START), (1, "ghar"), (1, "nahi")]:
        print(context, "->", [(w, round(p, 3)) for w, p in result[table][0].get(context, [])[:8]])
    print("raha hoon ->", result[1][1].get(("raha", "hoon")), "\nkar raha ->", result[1][1].get(("kar", "raha")))

    if "--sentences" in sys.argv:
        path = sys.argv[sys.argv.index("--sentences") + 1]
        with open(path, "w", encoding="utf-8") as f:
            for tag, source in [("English", persona("Synthetic-Persona-Chat_test.csv")),
                                ("Hinglish", hinglish_top("Human Annotated Data/test.tsv"))]:
                for text in source:
                    for s in sentences(text):
                        if s and s[0] == START and len(s) > 3:
                            f.write(tag + "\t" + " ".join(s[1:]) + "\n")


if __name__ == "__main__":
    main()
