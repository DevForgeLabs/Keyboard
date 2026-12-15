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
### Via GitHub Actions
The `.github/workflows/build.yml` workflow runs on pushes to any branch, pull requests, or when started manually from the **Actions** tab. It runs tests and APK assembly as independent jobs, so a test failure does not prevent APK generation. Download the `GhostType-Android-<run number>` artifact from the workflow run for the Debug and Release APKs; the Debug APK is the easiest version to install for testing. Test reports are uploaded separately as `GhostType-test-reports-<run number>`.

### Via Android Studio / Gradle CLI
Open this project in Android Studio and allow Gradle sync to complete, or run the tasks below with Gradle 8.11.1 and Android SDK 35 installed:
```bash
gradle testDebugUnitTest
gradle assembleDebug assembleRelease
```
