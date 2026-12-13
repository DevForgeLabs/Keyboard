# GhostType Android IME (`v7.1.0`)

AMOLED Monochrome Native Android Keyboard (`InputMethodService`) built with Kotlin, Jetpack Compose, Room SQLite, and an offline statistical language & autocorrection engine.

## What Was Fixed in `v7.1.0`
1. **Cross-File V6 $\rightarrow$ V7 Database Migration (`LegacyV6DatabaseMigrator.kt` & `GhostTypeDatabase.kt`):**
   - Migrates existing `ghosttype_v6.db` user vocabulary, N-gram transition counts, pair-specific correction feedback, and bounded clips into `ghosttype_v7.db` inside an atomic Room `@Transaction`.
   - Enforces idempotency via `migration_receipts` so repeated app restarts never double-count records.
   - Validates `PRAGMA integrity_check` and table schemas before reading, and renames `ghosttype_v6.db` to `ghosttype_v6.db.migrated.bak` only after transaction commit and post-import verification succeed.
2. **Sentence-Ending N-Gram Learning (`NgramLanguageModel.kt` & `GhostTypeService.kt`):**
   - Separates `startsNewSentence` from `endsCurrentSentence`.
   - Typing `"I like pizza."` learns `I -> like`, `like -> pizza`, `I like -> pizza`, and `pizza -> </s>`, without falsely recording `<s> -> pizza` as a sentence-start word.
3. **1:1 In-Memory & Database Count Parity:**
   - Uses a single unified increment (`NgramLanguageModel.LEARNING_DELTA = 1`) in memory and Room SQLite so process restarts cause zero ranking drift.
4. **Strict Pre-Mutation Privacy Guards (`GhostPredictionEngine.kt`):**
   - Checks `if (isIncognito || isSensitiveField) return null` at line 1 of every learning, feedback, block, pin, and persistence method.
5. **Complete Clear-Learned-Data (`GhostPredictionEngine.clearLearnedVocabulary`):**
   - Removes all non-base user-added words from `exactLowerMap`, the Prefix Trie, length/prefix/phonetic buckets, and unigram counts; clears user N-grams, accepted/rejected feedback, blocked words, and `LruCache`, while preserving the bundled base dictionary and base N-gram model.
6. **Honest Translation Architecture (`HybridTranslatorEngine.kt`):**
   - Explicitly separates offline English $\leftrightarrow$ Hindi word/phrase lookup from online-only language pairs, returning explicit `UNSUPPORTED_OFFLINE` / `NETWORK_ERROR` statuses instead of returning unchanged source text.

## Bundled Offline Corpus (`app/src/main/assets/lang_en_in/`)
- **Reproducible Generator:** `scripts/build_en_in_corpus.py`
- **Total Corpus Tokens Processed:** `161,776`
- **Lexicon Rows (`lexicon.tsv.gz`):** `86,167` (`400,810` bytes GZIP)
- **Bigram Rows (`ngrams.tsv.gz`):** `8,359`
- **Trigram Rows (`ngrams.tsv.gz`):** `8,404`
- **Total Statistical N-Gram Rows:** `16,763` (`88,029` bytes GZIP)

## Building & Testing
### Via GitHub Actions (Termux / Mobile Workflow)
Push this repository to GitHub (`main` branch). `.github/workflows/build.yml` runs `./gradlew testDebugUnitTest --info`, archives JUnit reports, builds Debug and Release APKs, and attaches `app-debug.apk` to GitHub Releases.

### Via Android Studio / Gradle CLI
```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug assembleRelease
```
