# GhostType Offline Language Corpus Provenance (`en-IN` v3)

## Reproducibility
This dataset is generated deterministically by `scripts/build_en_in_corpus.py`. All counts below are verified directly against the compressed asset files inside `app/src/main/assets/lang_en_in/`.

## Data Sources & Licenses
1. **TextBlob / Pattern English POS Lexicon (`en-lexicon.txt`)**
   - URL: `https://github.com/sloria/TextBlob/blob/dev/src/textblob/en/en-lexicon.txt`
   - License: MIT / BSD-3-Clause
   - Role: Penn Treebank POS tags (`VB`, `VBD`, `VBG`, `NN`, `NNS`, `NNP`, `JJ`, `RB`, etc.) and validated inflected forms.
2. **Norvig / Project Gutenberg / Wiktionary / British National Corpus Frequency List (`en-spelling.txt`)**
   - URL: `https://norvig.com/big.txt` & `https://github.com/sloria/TextBlob/blob/dev/src/textblob/en/en-spelling.txt`
   - License: Public Domain / CC-BY-SA
   - Role: Unigram frequency counts.
3. **TextBlob Named Entities (`en-entities.txt`)**
   - URL: `https://github.com/sloria/TextBlob/blob/dev/src/textblob/en/en-entities.txt`
   - License: MIT
   - Role: Proper noun casing protection.
4. **Python 3 Standard Library Documentation Corpus**
   - URL: `https://docs.python.org/3/license.html`
   - License: Python Software Foundation License v2.0
   - Role: English sentence bigram and trigram transition statistics.
5. **GhostType Curated Mobile & Indian English Corpus**
   - URL: `https://github.com/DevForgeLabs/GhostType`
   - License: MIT
   - Role: Conversational English contractions, Indian English vocabulary (`prepone`, `revert`, `kindly`, `needful`, `outstation`, `passout`, `lakh`, `crore`), and everyday Hinglish tokens.

## Verified Dataset Counts & Definitions
- **Total Corpus Unigram Tokens Processed:** `161,776` (all validated word occurrences counted across the source prose and conversational corpora during N-gram extraction)
- **Unique Validated Lexicon Rows (`lexicon.tsv.gz`):** `86,167` (`400,810` bytes GZIP-compressed; unique canonical words with frequency prior and POS tag)
- **Filtered Bigram Rows (`ngrams.tsv.gz`):** `8,359` (unique `(w1, w2)` transitions with `count >= 2` or sentence-start `<s>`)
- **Filtered Trigram Rows (`ngrams.tsv.gz`):** `8,404` (unique `(w1 w2, w3)` transitions with `count >= 2`)
- **Total Statistical N-Gram Rows (`ngrams.tsv.gz`):** `16,763` (`88,029` bytes GZIP-compressed)
