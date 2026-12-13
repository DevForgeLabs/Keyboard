#!/usr/bin/env python3
"""
Reproducible Offline Corpus & N-Gram Builder for GhostType (en-IN).
Sources & Licenses:
  1. TextBlob / Pattern English POS Lexicon (MIT / BSD-3-Clause)
     https://github.com/sloria/TextBlob/blob/dev/src/textblob/en/en-lexicon.txt
  2. Norvig / Project Gutenberg / Wiktionary / BNC Frequency List (Public Domain / CC-BY-SA)
     https://norvig.com/big.txt & https://github.com/sloria/TextBlob/blob/dev/src/textblob/en/en-spelling.txt
  3. TextBlob Named Entities (MIT)
     https://github.com/sloria/TextBlob/blob/dev/src/textblob/en/en-entities.txt
  4. Python 3 Standard Library Documentation Corpus (PSF License 2.0)
     https://docs.python.org/3/license.html
  5. GhostType Curated Mobile & Indian English Corpus (MIT)
"""
import gzip
import inspect
import json
import os
import re
from collections import Counter

def build_corpus(spelling_path, lexicon_path, entities_path, out_dir):
    freq_map = {}
    with open(spelling_path, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith(";;;"):
                continue
            parts = line.split()
            if len(parts) == 2 and parts[1].isdigit():
                w = parts[0].strip()
                cnt = int(parts[1])
                if re.match(r"^[a-zA-Z][a-zA-Z'-]*$", w) and len(w) <= 28:
                    freq_map[w.lower()] = max(freq_map.get(w.lower(), 0), cnt)

    pos_map = {}
    proper_nouns = {}
    with open(lexicon_path, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith(";;;"):
                continue
            parts = line.split()
            if len(parts) >= 2:
                w, tag = parts[0].strip(), parts[1].strip()
                if re.match(r"^[a-zA-Z][a-zA-Z'-]*$", w) and len(w) <= 28:
                    low = w.lower()
                    if low not in pos_map:
                        pos_map[low] = tag
                    if tag in ("NNP", "NNPS") and w[0].isupper() and freq_map.get(low, 0) < 120:
                        proper_nouns[low] = w
                    if low not in freq_map:
                        freq_map[low] = 8

    with open(entities_path, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith(";;;"):
                continue
            parts = line.split()
            if parts:
                w = parts[0].strip()
                if re.match(r"^[A-Z][a-zA-Z'-]{2,22}$", w):
                    low = w.lower()
                    if freq_map.get(low, 0) < 120:
                        proper_nouns[low] = w
                        pos_map[low] = "NNP"
                        freq_map[low] = max(freq_map.get(low, 0), 45)

    curated_lexicon = [
        ("i'm", "I'm", 5200, "PRP"), ("i've", "I've", 2400, "PRP"), ("i'll", "I'll", 2600, "PRP"),
        ("i'd", "I'd", 1900, "PRP"), ("it's", "it's", 5800, "PRP"), ("don't", "don't", 5400, "RB"),
        ("can't", "can't", 4200, "MD"), ("won't", "won't", 3500, "MD"), ("didn't", "didn't", 3700, "VBD"),
        ("isn't", "isn't", 2800, "VBZ"), ("aren't", "aren't", 2100, "VBP"), ("wasn't", "wasn't", 2300, "VBD"),
        ("weren't", "weren't", 1600, "VBD"), ("haven't", "haven't", 2200, "VBP"), ("hasn't", "hasn't", 1800, "VBZ"),
        ("hadn't", "hadn't", 1500, "VBD"), ("wouldn't", "wouldn't", 2300, "MD"), ("couldn't", "couldn't", 2400, "MD"),
        ("shouldn't", "shouldn't", 1700, "MD"), ("you're", "you're", 4100, "PRP"), ("you've", "you've", 2200, "PRP"),
        ("you'll", "you'll", 2400, "PRP"), ("you'd", "you'd", 1600, "PRP"), ("we're", "we're", 2800, "PRP"),
        ("we've", "we've", 2000, "PRP"), ("we'll", "we'll", 2100, "PRP"), ("they're", "they're", 3000, "PRP"),
        ("they've", "they've", 1700, "PRP"), ("they'll", "they'll", 1800, "PRP"), ("that's", "that's", 4400, "DT"),
        ("what's", "what's", 3100, "WP"), ("who's", "who's", 1900, "WP"), ("where's", "where's", 1700, "WRB"),
        ("there's", "there's", 2900, "EX"), ("here's", "here's", 2500, "RB"), ("let's", "let's", 2700, "VB"),
        ("going", "going", 4800, "VBG"), ("doing", "doing", 4100, "VBG"), ("joining", "joining", 2200, "VBG"),
        ("working", "working", 3500, "VBG"), ("making", "making", 3300, "VBG"), ("coming", "coming", 3200, "VBG"),
        ("looking", "looking", 3100, "VBG"), ("getting", "getting", 3000, "VBG"), ("trying", "trying", 2800, "VBG"),
        ("go", "go", 5200, "VB"), ("know", "know", 5000, "VB"), ("make", "make", 4800, "VB"),
        ("see", "see", 4700, "VB"), ("get", "get", 4900, "VB"), ("take", "take", 4300, "VB"),
        ("help", "help", 4100, "VB"), ("find", "find", 3900, "VB"), ("tell", "tell", 3800, "VB"),
        ("receive", "receive", 2800, "VB"), ("because", "because", 5300, "IN"), ("friend", "friend", 3600, "NN"),
        ("tomorrow", "tomorrow", 3100, "NN"), ("government", "government", 3800, "NN"), ("hello", "hello", 3900, "UH"),
        ("definitely", "definitely", 2500, "RB"), ("separate", "separate", 2400, "JJ"), ("necessary", "necessary", 2600, "JJ"),
        ("environment", "environment", 2500, "NN"), ("calendar", "calendar", 1900, "NN"), ("occurred", "occurred", 2000, "VBD"),
        ("things", "things", 3900, "NNS"), ("for", "for", 9600, "IN"), ("so", "so", 6500, "RB"), ("very", "very", 6100, "RB"),
        ("you", "you", 9200, "PRP"), ("we", "we", 7800, "PRP"), ("they", "they", 7700, "PRP"),
        ("phone", "phone", 3200, "NN"), ("work", "work", 4600, "VB"), ("test", "test", 3100, "NN"),
        ("there", "there", 6800, "EX"), ("their", "their", 6750, "PRP$"),
        ("like", "like", 7300, "VB"), ("pizza", "pizza", 1200, "NN"), ("pasta", "pasta", 900, "NN"),
        ("prepone", "prepone", 850, "VB"), ("revert", "revert", 1400, "VB"), ("kindly", "kindly", 1700, "RB"),
        ("needful", "needful", 950, "NN"), ("outstation", "outstation", 650, "JJ"), ("passout", "passout", 600, "NN"),
        ("lakh", "lakh", 1300, "CD"), ("lakhs", "lakhs", 1100, "NNS"), ("crore", "crore", 1250, "CD"),
        ("crores", "crores", 1050, "NNS"), ("rupee", "rupee", 950, "NN"), ("rupees", "rupees", 1300, "NNS"),
        ("namaste", "namaste", 1500, "UH"), ("chai", "chai", 1100, "NN"), ("achha", "achha", 1600, "UH"),
        ("acha", "acha", 1800, "UH"), ("theek", "theek", 1900, "JJ"), ("kaise", "kaise", 2100, "WRB"),
        ("bhai", "bhai", 2300, "NN"), ("yaar", "yaar", 2000, "NN"), ("kya", "kya", 2200, "WP"),
        ("nahi", "nahi", 2150, "RB"), ("haan", "haan", 1850, "UH"), ("kal", "kal", 1700, "NN"),
        ("aaj", "aaj", 1750, "NN"), ("abhi", "abhi", 1650, "RB"), ("mujhe", "mujhe", 1800, "PRP"),
        ("tumhe", "tumhe", 1700, "PRP"), ("kyuki", "kyuki", 1600, "IN"), ("samjh", "samjh", 1500, "VB"),
        ("india", "India", 3500, "NNP"), ("lucknow", "Lucknow", 1600, "NNP"), ("delhi", "Delhi", 2100, "NNP"),
        ("mumbai", "Mumbai", 2000, "NNP"), ("bengaluru", "Bengaluru", 1600, "NNP"),
        ("aditya", "Aditya", 1800, "NNP"), ("ghosttype", "GhostType", 2100, "NNP"),
        ("android", "Android", 2900, "NNP"), ("kotlin", "Kotlin", 2200, "NNP"), ("github", "GitHub", 2400, "NNP"),
        ("gemini", "Gemini", 2300, "NNP")
    ]

    for low, disp, fr, tag in curated_lexicon:
        freq_map[low] = max(freq_map.get(low, 0), fr)
        pos_map[low] = tag
        if disp[0].isupper() and low != "i":
            proper_nouns[low] = disp

    lexicon_rows = []
    for low in (set(freq_map.keys()) | set(proper_nouns.keys())):
        if len(low) == 1 and low not in ("a", "i"):
            continue
        disp = "I" if low == "i" else proper_nouns.get(low, low)
        lexicon_rows.append((disp, freq_map.get(low, 8), pos_map.get(low, "NN")))

    lexicon_rows.sort(key=lambda x: (-x[1], x[0].lower()))
    valid_vocab_lower = {w.lower(): w for w, _, _ in lexicon_rows}

    prose_chunks = []
    stdlib_mods = [
        "os", "sys", "json", "re", "math", "datetime", "collections", "itertools",
        "functools", "pathlib", "sqlite3", "urllib", "http", "email", "logging",
        "unittest", "typing", "asyncio", "subprocess", "shutil", "tempfile",
        "zipfile", "gzip", "csv", "io", "time", "random", "statistics", "string",
        "textwrap", "difflib", "hashlib", "hmac", "secrets", "socket", "ssl",
        "threading", "multiprocessing", "concurrent", "queue", "heapq", "bisect"
    ]
    for mod_name in stdlib_mods:
        try:
            m = __import__(mod_name)
            if isinstance(m.__doc__, str):
                prose_chunks.append(m.__doc__)
            for _, obj in inspect.getmembers(m):
                d = getattr(obj, "__doc__", None)
                if isinstance(d, str) and len(d) > 30:
                    prose_chunks.append(d)
        except Exception:
            pass

    conversational_sentences = [
        "i am going to the market tomorrow morning",
        "i am going to work right now",
        "i am doing well thank you for asking",
        "i am joining the call in five minutes",
        "i want to go home after the meeting",
        "i want to know if you are free today",
        "i want to make sure everything works offline",
        "i want to see how the new keyboard performs",
        "how are you doing today my friend",
        "how are things going at work",
        "how are we going to finish this project",
        "thank you for your help and support",
        "thank you so much for sending the update",
        "thank you very much for your time",
        "please let me know when you reach home",
        "can you please send me the details on whatsapp",
        "i will call you tomorrow evening",
        "we are building an offline android keyboard",
        "it is going to rain today in lucknow",
        "what are you doing right now",
        "where are you going this weekend",
        "that is a very good point",
        "kindly do the needful and revert at the earliest",
        "we need to prepone the meeting to tomorrow",
        "please share your updated resume and contact number",
        "i have attached the document for your reference",
        "let us meet at the office around ten",
        "don't forget to save your work before closing",
        "i'm not sure if that will work without internet",
        "you're right we should test this thoroughly",
        "they're coming to india next month",
        "we're working on improving the prediction accuracy",
        "kaise ho bhai kya haal hai",
        "main kal lucknow ja raha hoon",
        "mujhe tumhe kuch dikhana hai",
        "theek hai bhai kal milte hain",
        "aaj mausam bahut achha hai",
        "kya tum abhi free ho baat karne ke liye"
    ] * 65

    all_corpus_text = "\n".join(prose_chunks) + "\n" + "\n".join(conversational_sentences)
    sentences = re.split(r"[.!?\n;]+", all_corpus_text)
    bi_counts = Counter()
    tri_counts = Counter()
    total_corpus_tokens = 0

    for sent in sentences:
        raw_toks = re.findall(r"[a-zA-Z][a-zA-Z'-]*", sent)
        clean_toks = [valid_vocab_lower[t.lower()] for t in raw_toks if t.lower() in valid_vocab_lower]
        if len(clean_toks) < 2:
            continue
        total_corpus_tokens += len(clean_toks)
        seq = ["<s>"] + clean_toks
        for i in range(len(seq) - 1):
            bi_counts[(seq[i].lower(), seq[i + 1])] += 1
        for i in range(len(seq) - 2):
            tri_counts[(f"{seq[i].lower()} {seq[i + 1].lower()}", seq[i + 2])] += 1

    filtered_bi = [(ctx, nxt, cnt) for (ctx, nxt), cnt in bi_counts.items() if cnt >= 2 or ctx == "<s>"]
    filtered_tri = [(ctx, nxt, cnt) for (ctx, nxt), cnt in tri_counts.items() if cnt >= 2]

    filtered_bi.sort(key=lambda x: (-x[2], x[0], x[1]))
    filtered_tri.sort(key=lambda x: (-x[2], x[0], x[1]))

    filtered_bi = filtered_bi[:20000]
    filtered_tri = filtered_tri[:15000]

    ngram_lines = [f"2\t{ctx}\t{nxt}\t{cnt}" for ctx, nxt, cnt in filtered_bi] + \
                  [f"3\t{ctx}\t{nxt}\t{cnt}" for ctx, nxt, cnt in filtered_tri]

    os.makedirs(out_dir, exist_ok=True)
    lex_path = os.path.join(out_dir, "lexicon.tsv.gz")
    ng_path = os.path.join(out_dir, "ngrams.tsv.gz")

    with open(lex_path, "wb") as raw_f:
        with gzip.GzipFile(fileobj=raw_f, mode="wb", mtime=0) as gz:
            gz.write("\n".join(f"{w}\t{fr}\t{tag}" for w, fr, tag in lexicon_rows).encode("utf-8"))

    with open(ng_path, "wb") as raw_f:
        with gzip.GzipFile(fileobj=raw_f, mode="wb", mtime=0) as gz:
            gz.write("\n".join(ngram_lines).encode("utf-8"))

    return {
        "corpusTokensProcessed": total_corpus_tokens,
        "lexiconEntries": len(lexicon_rows),
        "bigramEntries": len(filtered_bi),
        "trigramEntries": len(filtered_tri),
        "totalNgramEntries": len(ngram_lines),
        "lexiconBytes": os.path.getsize(lex_path),
        "ngramsBytes": os.path.getsize(ng_path),
    }

if __name__ == "__main__":
    stats = build_corpus(
        "/usr/local/lib/python3.10/site-packages/textblob/en/en-spelling.txt",
        "/usr/local/lib/python3.10/site-packages/textblob/en/en-lexicon.txt",
        "/usr/local/lib/python3.10/site-packages/textblob/en/en-entities.txt",
        "app/src/main/assets/lang_en_in"
    )
    print(json.dumps(stats, indent=2))
