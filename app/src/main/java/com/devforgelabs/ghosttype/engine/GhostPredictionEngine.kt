package com.devforgelabs.ghosttype.engine

import android.util.Log
import com.devforgelabs.ghosttype.storage.LearnedWordEntity
import com.devforgelabs.ghosttype.storage.LexiconDao
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import kotlin.math.abs

class GhostPredictionEngine(
    private val lexiconDao: LexiconDao? = null
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class TrieNode {
        val children = ConcurrentHashMap<Char, TrieNode>(4)
        @Volatile var entry: LexicalEntry? = null
    }

    private val trieRoot = TrieNode()
    private val exactLowerMap = ConcurrentHashMap<String, LexicalEntry>()
    private val baseEntriesSnapshot = ConcurrentHashMap<String, LexicalEntry>()
    private val byLengthBuckets = ConcurrentHashMap<Int, CopyOnWriteArrayList<LexicalEntry>>()
    private val byPrefixLenBuckets = ConcurrentHashMap<String, CopyOnWriteArrayList<LexicalEntry>>()
    private val byPhoneticBuckets = ConcurrentHashMap<String, CopyOnWriteArrayList<LexicalEntry>>()
    private val blockedWords = ConcurrentHashMap.newKeySet<String>()

    val ngramModel = NgramLanguageModel()
    val scorer = CandidateScorer()

    private val _readiness = MutableStateFlow(EngineReadiness.UNINITIALIZED)
    val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()

    private val indexedCount = AtomicInteger(0)
    private val predictionCache: MutableMap<String, SuggestionResult> = Collections.synchronizedMap(object : LinkedHashMap<String, SuggestionResult>(512, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SuggestionResult>?) = size > 512 })
    private fun cacheGet(k: String) = synchronized(predictionCache) { predictionCache[k] }
    private fun cachePut(k: String, v: SuggestionResult) { synchronized(predictionCache) { predictionCache[k] = v } }
    private fun cacheClear() { synchronized(predictionCache) { predictionCache.clear() } }
    private val generationCounter = AtomicLong(0L)

    private val rejectedPairs = ConcurrentHashMap<String, Int>()
    private val acceptedPairs = ConcurrentHashMap<String, Int>()

    @Volatile
    var lastAutoCorrection: PendingAutoCorrection? = null

    private val ambiguousWordsWithContractions = mapOf(
        "its" to "it's",
        "ill" to "I'll",
        "id" to "I'd",
        "well" to "we'll",
        "were" to "we're"
    )

    // High-confidence, frequent misspellings that sparse n-gram context can otherwise rank too low.
    // Only used when the user has not explicitly rejected that correction or strongly learned the typed form.
    private val highConfidenceTypoCorrections = mapOf(
        "teh" to "the", "helllo" to "hello", "recieve" to "receive", "becuase" to "because",
        "freind" to "friend", "tommorow" to "tomorrow", "goverment" to "government",
        "definately" to "definitely", "seperate" to "separate", "occured" to "occurred",
        "enviroment" to "environment", "calender" to "calendar", "neccessary" to "necessary",
        "wprk" to "work", "fone" to "phone", "accomodate" to "accommodate",
        "acheive" to "achieve", "beleive" to "believe", "buisness" to "business",
        "comming" to "coming", "embarass" to "embarrass", "existance" to "existence",
        "foriegn" to "foreign", "gratefull" to "grateful", "happend" to "happened",
        "immediatly" to "immediately", "independant" to "independent", "knowlege" to "knowledge",
        "libary" to "library", "mispell" to "misspell", "noticable" to "noticeable",
        "occassion" to "occasion", "persistant" to "persistent", "posession" to "possession",
        "priviledge" to "privilege", "publically" to "publicly", "recomend" to "recommend",
        "refered" to "referred", "religous" to "religious", "untill" to "until"
    )

    private val indianHinglishTokens = setOf(
        "kaise", "kya", "hai", "hain", "ho", "hoon", "bhai", "yaar", "haal", "acha", "accha",
        "theek", "kal", "aaj", "abhi", "mujhe", "tumhe", "kyuki", "samjh", "nahi", "haan",
        "namaste", "prepone", "revert", "kindly", "needful", "outstation", "passout", "lakh", "crore"
    )

    private val macros = mapOf(
        ";imp" to "import androidx.compose.runtime.*",
        ";log" to "Log.d(\"GhostType\", \"debug\")",
        ";php" to "<?php\n\n?>",
        ";sql" to "SELECT * FROM users WHERE id = ?;"
    )

    companion object {
        private const val TAG = "GhostPredictionEngine"
        private val UNICODE_TOKEN_REGEX = Regex("[\\p{L}\\p{M}\\p{N}'-]+")
        private val NON_PROSE_REGEX = Regex("(.*[@:/_\\.\\d].*)|(.*[a-z][A-Z].*)")

        fun tokenizeUnicode(text: String): List<String> =
            UNICODE_TOKEN_REGEX.findAll(text).map { it.value }.toList()

        fun inferSafePosTag(word: String, isMidSentenceCapitalized: Boolean = false): String {
            val low = word.lowercase()
            return when {
                isMidSentenceCapitalized && word.firstOrNull()?.isUpperCase() == true -> "NNP"
                low.length >= 5 && low.endsWith("ing") -> "VBG"
                low.length >= 4 && low.endsWith("ly") -> "RB"
                low.length >= 4 && low.endsWith("ed") -> "VBD"
                else -> "UNK"
            }
        }
    }

    init {
        seedBootstrapLexicon()
    }

    private fun logWarn(msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.w(TAG, msg, tr) else Log.w(TAG, msg)
        } catch (_: Throwable) {
            System.err.println("[$TAG] $msg ${tr?.message ?: ""}")
        }
    }

    private fun seedBootstrapLexicon() {
        val bootstrap = listOf(
            Triple("the", 80000, "DT"), Triple("to", 28000, "TO"), Triple("and", 38000, "CC"),
            Triple("I", 7600, "PRP"), Triple("you", 9200, "PRP"), Triple("is", 9700, "VBZ"),
            Triple("in", 22000, "IN"), Triple("for", 9600, "IN"), Triple("it", 10600, "PRP"),
            Triple("that", 12500, "WDT"), Triple("on", 6600, "IN"), Triple("with", 9700, "IN")
        )
        for ((w, freq, pos) in bootstrap) {
            insertLexicalEntry(w, freq, pos, isBaseBundled = true)
            ngramModel.recordBaseUnigram(w.lowercase(), freq, w)
        }
        ngramModel.rebuildUnigramFallbackIndex()
    }

    fun getIndexedWordCount(): Int = indexedCount.get()

    fun getPairAcceptedCount(typed: String, corrected: String): Int =
        acceptedPairs["${typed.lowercase()}->${corrected.lowercase()}"] ?: 0

    fun getPairRejectedCount(typed: String, corrected: String): Int =
        rejectedPairs["${typed.lowercase()}->${corrected.lowercase()}"] ?: 0

    fun isWordInDictionary(word: String): Boolean = exactLowerMap.containsKey(word.lowercase())

    fun loadLanguagePackFromStreams(lexiconStream: InputStream, ngramsStream: InputStream, isGzipped: Boolean = true) {
        _readiness.value = EngineReadiness.LOADING_ASSETS
        try {
            val lexIn = if (isGzipped) GZIPInputStream(lexiconStream) else lexiconStream
            lexIn.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val parts = line.split('	')
                    if (parts.size >= 2) {
                        val word = parts[0].trim()
                        val freq = parts[1].trim().toIntOrNull() ?: 20
                        val pos = parts.getOrNull(2)?.trim()?.ifEmpty { "UNK" } ?: "UNK"
                        if (word.isNotEmpty()) {
                            insertLexicalEntry(word, freq, pos, isBaseBundled = true)
                            ngramModel.recordBaseUnigram(word.lowercase(), freq, word)
                        }
                    }
                }
            }

            val ngIn = if (isGzipped) GZIPInputStream(ngramsStream) else ngramsStream
            ngramModel.loadNgramsFromStream(ngIn)
            ngramModel.rebuildUnigramFallbackIndex()
            cacheClear()
            _readiness.value = EngineReadiness.READY
        } catch (e: Exception) {
            logWarn("Failed to load language pack assets; entering DEGRADED_RECOVERY", e)
            ngramModel.rebuildUnigramFallbackIndex()
            cacheClear()
            _readiness.value = EngineReadiness.DEGRADED_RECOVERY
        }
    }

    /**
     * Restores persisted user vocabulary, N-grams, and pair feedback from Room SQLite.
     * Clears any prior user-learned overlay first so repeated calls never double-count.
     */
    suspend fun loadPersistedUserLearning() {
        val dao = lexiconDao ?: return
        try {
            val thirtyDaysAgo = System.currentTimeMillis() - (30L * 24 * 60 * 60 * 1000)
            dao.decayStaleWords(thirtyDaysAgo)
            dao.pruneExcessWords(25000)

            // Reset user overlay before re-hydrating from authoritative Room state
            clearInMemoryUserOverlayOnly()

            dao.getAllLearnedWords().forEach { item ->
                if (item.isBlocked) {
                    blockedWords.add(item.wordLower)
                    removeWordFromIndexes(item.wordLower)
                } else {
                    val safePos = item.posTag.ifEmpty { "UNK" }
                    insertLexicalEntry(
                        word = item.displayWord,
                        frequency = (400 + item.frequency * 90).coerceAtMost(6000),
                        posTag = safePos,
                        isPinnedMemory = item.isPinnedMemory,
                        userBoostCount = item.frequency,
                        isBaseBundled = false
                    )
                    ngramModel.recordUserUnigram(item.wordLower, item.frequency.coerceAtLeast(1), item.displayWord)
                }
            }

            dao.getAllNgrams().forEach { ng ->
                if (ng.contextKey.contains(" ")) {
                    ngramModel.recordUserTrigram(ng.contextKey, ng.nextWord, ng.count)
                } else {
                    ngramModel.recordUserBigram(ng.contextKey, ng.nextWord, ng.count)
                }
            }

            dao.getAllFeedback().forEach { fb ->
                val pairKey = "${fb.typedLower}->${fb.correctedWordLower}"
                if (fb.rejectedCount > 0) rejectedPairs[pairKey] = fb.rejectedCount
                if (fb.acceptedCount > 0) acceptedPairs[pairKey] = fb.acceptedCount
            }

            ngramModel.rebuildUnigramFallbackIndex()
            cacheClear()
        } catch (e: Exception) {
            logWarn("Failed to restore persisted user learning from Room", e)
        }
    }

    fun insertLexicalEntry(
        word: String,
        frequency: Int,
        posTag: String = "UNK",
        isPinnedMemory: Boolean = false,
        userBoostCount: Int = 0,
        isBaseBundled: Boolean = false
    ) {
        val lower = word.lowercase()
        if (blockedWords.contains(lower)) return

        val phon = PhoneticEncoder.encode(word)
        val isProper = posTag.startsWith("NNP") ||
                (word.firstOrNull()?.isUpperCase() == true && lower != "i" && !lower.startsWith("i'"))

        val updatedEntry = exactLowerMap.compute(lower) { _, existing ->
            if (existing == null) {
                LexicalEntry(
                    displayWord = word,
                    frequency = frequency,
                    posTag = posTag,
                    phoneticKey = phon,
                    isProperNoun = isProper,
                    isPinnedMemory = isPinnedMemory,
                    userBoostCount = userBoostCount
                )
            } else {
                existing.copy(
                    displayWord = if (isPinnedMemory || existing.isProperNoun) existing.displayWord else word,
                    frequency = maxOf(existing.frequency, frequency),
                    posTag = if (existing.posTag == "UNK" && posTag != "UNK") posTag else existing.posTag,
                    isPinnedMemory = existing.isPinnedMemory || isPinnedMemory,
                    userBoostCount = maxOf(existing.userBoostCount, userBoostCount)
                )
            }
        } ?: return

        if (isBaseBundled) {
            baseEntriesSnapshot.putIfAbsent(lower, updatedEntry.copy(isPinnedMemory = false, userBoostCount = 0))
        }

        indexEntryIntoTrieAndBuckets(lower, updatedEntry)
    }

    private fun indexEntryIntoTrieAndBuckets(lower: String, entry: LexicalEntry) {
        var node = trieRoot
        for (ch in lower) {
            node = node.children.computeIfAbsent(ch) { TrieNode() }
        }
        node.entry = entry

        val lenBucket = byLengthBuckets.computeIfAbsent(lower.length) { CopyOnWriteArrayList() }
        val existingLenIdx = lenBucket.indexOfFirst { it.displayWord.equals(entry.displayWord, ignoreCase = true) }
        if (existingLenIdx >= 0) {
            lenBucket[existingLenIdx] = entry
        } else {
            indexedCount.incrementAndGet()
            lenBucket.add(entry)
            val prefixKey = "${lower.take(2)}:${lower.length}"
            byPrefixLenBuckets.computeIfAbsent(prefixKey) { CopyOnWriteArrayList() }.add(entry)
            if (entry.phoneticKey.isNotEmpty()) {
                byPhoneticBuckets.computeIfAbsent(entry.phoneticKey) { CopyOnWriteArrayList() }.add(entry)
            }
        }
    }

    private fun removeWordFromIndexes(lower: String) {
        val removed = exactLowerMap.remove(lower) ?: return
        indexedCount.decrementAndGet()

        var node: TrieNode? = trieRoot
        for (ch in lower) {
            node = node?.children?.get(ch)
        }
        node?.entry = null

        byLengthBuckets[lower.length]?.removeIf { it.displayWord.equals(removed.displayWord, ignoreCase = true) }
        byPrefixLenBuckets["${lower.take(2)}:${lower.length}"]?.removeIf { it.displayWord.equals(removed.displayWord, ignoreCase = true) }
        if (removed.phoneticKey.isNotEmpty()) {
            byPhoneticBuckets[removed.phoneticKey]?.removeIf { it.displayWord.equals(removed.displayWord, ignoreCase = true) }
        }
    }

    fun expandMacro(token: String): String? = macros[token]

    fun invalidateCache() {
        cacheClear()
    }

    fun predictAsync(
        currentWord: String,
        precedingWords: List<String>,
        endsWithSentencePunctuation: Boolean,
        languagePref: LanguagePreference = LanguagePreference.MIXED,
        aggressiveness: AutocorrectAggressiveness = AutocorrectAggressiveness.CONSERVATIVE,
        isSensitiveField: Boolean = false,
        onResult: (SuggestionResult) -> Unit
    ) {
        val gen = generationCounter.incrementAndGet()
        if (isSensitiveField) {
            onResult(SuggestionResult("", emptyList(), isComposingWord = false))
            return
        }

        val cleanPrev = precedingWords.flatMap { tokenizeUnicode(it) }.takeLast(3)
        val cacheKey = "${_readiness.value.name}|${languagePref.name}|${aggressiveness.name}|$endsWithSentencePunctuation|${cleanPrev.joinToString("")}|$currentWord"
        cacheGet(cacheKey)?.let { cached ->
            onResult(cached)
            return
        }

        engineScope.launch {
            val computed = computeSuggestionsSync(
                currentWord = currentWord,
                precedingWords = cleanPrev,
                endsWithSentencePunctuation = endsWithSentencePunctuation,
                languagePref = languagePref,
                isSensitiveField = false
            )
            cachePut(cacheKey, computed)
            if (generationCounter.get() == gen) {
                try {
                    withContext(Dispatchers.Main.immediate) {
                        if (generationCounter.get() == gen) onResult(computed)
                    }
                } catch (_: Throwable) {
                    if (generationCounter.get() == gen) onResult(computed)
                }
            }
        }
    }

    fun computeSuggestionsSync(
        currentWord: String,
        precedingWords: List<String>,
        endsWithSentencePunctuation: Boolean,
        languagePref: LanguagePreference = LanguagePreference.MIXED,
        isSensitiveField: Boolean = false
    ): SuggestionResult {
        if (isSensitiveField) {
            return SuggestionResult("", emptyList(), isComposingWord = false)
        }

        val cleanPrev = precedingWords.flatMap { tokenizeUnicode(it) }.takeLast(3)
        val prevPosTags = cleanPrev.map { exactLowerMap[it.lowercase()]?.posTag ?: "UNK" }

        // Mode A: Next-Word Prediction
        if (currentWord.isBlank()) {
            val generatedNext = generateNextWordCandidates(cleanPrev, endsWithSentencePunctuation, languagePref)
            val scoredNext = generatedNext
                .map { entry ->
                    val cased = formatSentenceCase(entry.displayWord, endsWithSentencePunctuation || cleanPrev.isEmpty())
                    scorer.scoreNextWordCandidate(
                        entry = entry.copy(displayWord = cased),
                        ngramModel = ngramModel,
                        precedingWords = cleanPrev,
                        precedingPosTags = prevPosTags,
                        sentenceEnded = endsWithSentencePunctuation
                    )
                }
                .filter { it.totalScore >= 0.14 }
                .sortedByDescending { it.totalScore }
                .distinctBy { it.word.lowercase() }
                .take(3)

            return SuggestionResult(typedLiteral = "", candidates = scoredNext, isComposingWord = false)
        }

        // Mode B: Real-Time Word Completion & Spelling Suggestion
        if (NON_PROSE_REGEX.matches(currentWord)) {
            return SuggestionResult(typedLiteral = currentWord, candidates = emptyList(), isComposingWord = true)
        }

        val lower = currentWord.lowercase()
        val generatedComposing = generateComposingCandidates(lower, languagePref)

        val scored = generatedComposing
            .map { (entry, isComp) ->
                val casedWord = preserveCapitalization(entry.displayWord, currentWord)
                val pairKey = "$lower->${entry.displayWord.lowercase()}"
                val accCnt = acceptedPairs[pairKey] ?: 0
                val rejCnt = rejectedPairs[pairKey] ?: 0
                scorer.scoreComposingCandidate(
                    typed = currentWord,
                    entry = entry.copy(displayWord = casedWord),
                    ngramModel = ngramModel,
                    precedingWords = cleanPrev,
                    precedingPosTags = prevPosTags,
                    sentenceEnded = endsWithSentencePunctuation,
                    isCompletion = isComp,
                    pairAcceptedCount = accCnt,
                    pairRejectedCount = rejCnt
                )
            }
            .filter { it.word != currentWord && it.rejectedCount < 2 && it.totalScore >= 0.42 }
            .sortedByDescending { it.totalScore }
            .distinctBy { it.word.lowercase() }
            .take(3)

        return SuggestionResult(typedLiteral = currentWord, candidates = scored, isComposingWord = true)
    }

    private fun generateNextWordCandidates(
        cleanPrev: List<String>,
        endsWithSentencePunctuation: Boolean,
        languagePref: LanguagePreference
    ): List<LexicalEntry> {
        val merged = LinkedHashMap<String, LexicalEntry>()

        val distCandidates = ngramModel.predictNextWordsFromDistribution(cleanPrev, endsWithSentencePunctuation, limit = 15)
        for (word in distCandidates) {
            val low = word.lowercase()
            if (blockedWords.contains(low) || !matchesLanguagePref(word, languagePref)) continue
            val entry = exactLowerMap[low] ?: LexicalEntry(word, 120, "UNK", PhoneticEncoder.encode(word))
            merged.putIfAbsent(low, entry)
        }

        if (merged.size < 6) {
            for ((low, entry) in exactLowerMap) {
                if (merged.size >= 10) break
                if (entry.isPinnedMemory && !blockedWords.contains(low) && matchesLanguagePref(entry.displayWord, languagePref)) {
                    merged.putIfAbsent(low, entry)
                }
            }
        }

        return merged.values.toList()
    }

    private fun generateComposingCandidates(
        lower: String,
        languagePref: LanguagePreference
    ): List<Pair<LexicalEntry, Boolean>> {
        val merged = LinkedHashMap<String, Pair<LexicalEntry, Boolean>>()

        ambiguousWordsWithContractions[lower]?.let { contraction ->
            val cEntry = exactLowerMap[contraction.lowercase()]
            if (cEntry != null && !blockedWords.contains(contraction.lowercase())) {
                merged[contraction.lowercase()] = cEntry to false
            }
        }

        highConfidenceTypoCorrections[lower]?.let { corrected ->
            exactLowerMap[corrected]?.let { entry -> merged[corrected] = entry to false }
        }

        for (entry in collectTriePrefixEntries(lower, limit = 30)) {
            val eLow = entry.displayWord.lowercase()
            if (!blockedWords.contains(eLow) && matchesLanguagePref(entry.displayWord, languagePref)) {
                merged[eLow] = entry to true
            }
        }

        for (collapsed in EditDistanceMetrics.collapseRepeatedRuns(lower)) {
            exactLowerMap[collapsed]?.let { entry ->
                if (!blockedWords.contains(collapsed)) merged.putIfAbsent(collapsed, entry to false)
            }
        }

        for (entry in gatherSpellingCandidates(lower, limit = 35)) {
            val eLow = entry.displayWord.lowercase()
            if (!blockedWords.contains(eLow) && matchesLanguagePref(entry.displayWord, languagePref)) {
                merged.putIfAbsent(eLow, entry to false)
            }
        }

        return merged.values.toList()
    }

    fun autoCorrectWord(
        word: String,
        precedingWords: List<String>,
        aggressiveness: AutocorrectAggressiveness,
        isSensitiveField: Boolean = false
    ): String {
        if (isSensitiveField || aggressiveness == AutocorrectAggressiveness.OFF || word.length < 2) return word
        if (NON_PROSE_REGEX.matches(word)) return word

        val lower = word.lowercase()
        if (lower in setOf("hh", "yr", "me", "ye", "wo", "ki", "ka", "ke", "ho", "ni", "tu", "a", "i", "ok")) return word
        if (ambiguousWordsWithContractions.containsKey(lower)) return word

        val existingEntry = exactLowerMap[lower]
        val curatedCorrection = highConfidenceTypoCorrections[lower]
        if (curatedCorrection != null && existingEntry?.isPinnedMemory != true && (existingEntry?.userBoostCount ?: 0) < 5) {
            val pairKey = "$lower->$curatedCorrection"
            val correctedEntry = exactLowerMap[curatedCorrection]
            if ((rejectedPairs[pairKey] ?: 0) == 0 && !blockedWords.contains(curatedCorrection)) {
                return preserveCapitalization(correctedEntry?.displayWord ?: curatedCorrection, word)
            }
        }
        if (existingEntry != null) {
            val isObscureLowercaseSurname = existingEntry.isProperNoun && word.first().isLowerCase() && existingEntry.frequency < 80
            if (!isObscureLowercaseSurname) {
                if (existingEntry.isProperNoun) return existingEntry.displayWord
                return preserveCapitalization(existingEntry.displayWord, word)
            }
        }
        if (precedingWords.isNotEmpty() && word.first().isUpperCase() && !word.all { it.isUpperCase() }) {
            return word
        }

        val cleanPrev = precedingWords.flatMap { tokenizeUnicode(it) }.takeLast(3)
        val prevPosTags = cleanPrev.map { exactLowerMap[it.lowercase()]?.posTag ?: "UNK" }

        val candidatePool = LinkedHashMap<String, LexicalEntry>()
        for (collapsed in EditDistanceMetrics.collapseRepeatedRuns(lower)) {
            exactLowerMap[collapsed]?.let { candidatePool[collapsed] = it }
        }
        for (entry in gatherSpellingCandidates(lower, limit = 45)) {
            candidatePool.putIfAbsent(entry.displayWord.lowercase(), entry)
        }

        val bestCandidate = candidatePool.values
            .filter { !blockedWords.contains(it.displayWord.lowercase()) }
            .map { entry ->
                val cased = preserveCapitalization(entry.displayWord, word)
                val pairKey = "$lower->${entry.displayWord.lowercase()}"
                val accCnt = acceptedPairs[pairKey] ?: 0
                val rejCnt = rejectedPairs[pairKey] ?: 0
                scorer.scoreComposingCandidate(
                    typed = word,
                    entry = entry.copy(displayWord = cased),
                    ngramModel = ngramModel,
                    precedingWords = cleanPrev,
                    precedingPosTags = prevPosTags,
                    sentenceEnded = false,
                    isCompletion = false,
                    pairAcceptedCount = accCnt,
                    pairRejectedCount = rejCnt
                )
            }
            .filter { it.rejectedCount == 0 && it.editSimilarity >= 0.52 }
            .maxByOrNull { it.totalScore }

        if (bestCandidate != null && bestCandidate.confidence >= aggressiveness.confidenceThreshold) {
            return bestCandidate.word
        }

        return word
    }

    private fun gatherSpellingCandidates(lower: String, limit: Int): List<LexicalEntry> {
        val ranked = LinkedHashMap<String, Pair<LexicalEntry, Double>>()
        val maxLenDiff = if (lower.length >= 6) 2 else 1
        val maxAllowedDist = if (lower.length >= 7) 2.1 else 1.5

        fun consider(entry: LexicalEntry) {
            val cLow = entry.displayWord.lowercase()
            if (cLow == lower || ranked.containsKey(cLow)) return
            if (abs(cLow.length - lower.length) > maxLenDiff) return
            val dist = EditDistanceMetrics.weightedDamerauLevenshtein(lower, cLow)
            if (dist <= maxAllowedDist) {
                val priority = (dist * 1000.0) - kotlin.math.ln((entry.frequency + entry.userBoostCount * 200).coerceAtLeast(1).toDouble()) * 85.0
                ranked[cLow] = entry to priority
            }
        }

        val phonKey = PhoneticEncoder.encode(lower)
        if (phonKey.isNotEmpty()) {
            byPhoneticBuckets[phonKey]?.forEach { consider(it) }
        }

        val firstChar = lower.first()
        val secondChar = lower.getOrNull(1)
        val prefixCandidates = LinkedHashSet<String>()
        if (lower.length >= 2 && secondChar != null) {
            prefixCandidates.add(lower.take(2))
            prefixCandidates.add("$secondChar$firstChar")
            for (alt in "qwertyuiopasdfghjklzxcvbnm") {
                if (KeyboardProximityMap.areNeighbors(firstChar, alt)) {
                    prefixCandidates.add("$alt$secondChar")
                }
                if (KeyboardProximityMap.areNeighbors(secondChar, alt)) {
                    prefixCandidates.add("$firstChar$alt")
                }
            }
        } else {
            prefixCandidates.add(lower)
        }

        for (pfx in prefixCandidates) {
            for (len in (lower.length - maxLenDiff)..(lower.length + maxLenDiff)) {
                byPrefixLenBuckets["$pfx:$len"]?.forEach { consider(it) }
            }
        }

        if (ranked.size < 6) {
            for (len in (lower.length - maxLenDiff)..(lower.length + maxLenDiff)) {
                val bucket = byLengthBuckets[len] ?: continue
                for (entry in bucket) {
                    if (entry.frequency < 50 && entry.userBoostCount == 0) continue
                    val cLow = entry.displayWord.lowercase()
                    val cFirst = cLow.first()
                    if (cFirst == firstChar || KeyboardProximityMap.areNeighbors(firstChar, cFirst) ||
                        (secondChar != null && cFirst == secondChar)) {
                        consider(entry)
                    }
                }
            }
        }

        return ranked.values
            .sortedBy { it.second }
            .map { it.first }
            .take(limit)
    }

    private fun collectTriePrefixEntries(prefixLower: String, limit: Int): List<LexicalEntry> {
        var node = trieRoot
        for (ch in prefixLower) {
            node = node.children[ch] ?: return emptyList()
        }
        val matches = ArrayList<LexicalEntry>(limit * 2)
        fun dfs(curr: TrieNode) {
            if (matches.size >= limit * 4) return
            curr.entry?.let { matches.add(it) }
            for (child in curr.children.values) {
                dfs(child)
            }
        }
        dfs(node)
        return matches
            .sortedByDescending { it.frequency + (if (it.isPinnedMemory) 3000 else 0) + (it.userBoostCount * 150) }
            .take(limit)
    }

    /**
     * P0-2 & P0-3 & P0-4:
     * - Strict privacy guard BEFORE any in-memory or DB mutation.
     * - Distinguishes `startsNewSentence` vs `endsCurrentSentence`.
     * - Uses identical `LEARNING_DELTA = 1` in both memory and Room SQLite.
     */
    fun recordCommittedWord(
        recentWordsInSentence: List<String>,
        committedWord: String,
        startsNewSentence: Boolean,
        endsCurrentSentence: Boolean,
        isIncognito: Boolean,
        isSensitiveField: Boolean
    ): Job? {
        if (isIncognito || isSensitiveField) return null
        val clean = tokenizeUnicode(committedWord).firstOrNull() ?: return null
        if (clean.length < 2 || NON_PROSE_REGEX.matches(clean)) return null
        val lower = clean.lowercase()
        if (blockedWords.contains(lower)) return null

        val prevEntry = exactLowerMap[lower]
        val cleanHistory = recentWordsInSentence.flatMap { tokenizeUnicode(it) }.takeLast(3)
        val inferredPos = prevEntry?.posTag ?: inferSafePosTag(clean, isMidSentenceCapitalized = !startsNewSentence && cleanHistory.isNotEmpty())
        val newBoost = ((prevEntry?.userBoostCount ?: 0) + NgramLanguageModel.LEARNING_DELTA).coerceAtMost(500)
        val newFreq = ((prevEntry?.frequency ?: 350) + 60).coerceAtMost(6500)
        val canonicalDisplay = prevEntry?.displayWord ?: clean

        insertLexicalEntry(
            word = canonicalDisplay,
            frequency = newFreq,
            posTag = inferredPos,
            isPinnedMemory = prevEntry?.isPinnedMemory ?: false,
            userBoostCount = newBoost,
            isBaseBundled = false
        )

        ngramModel.observeSentenceTransition(
            precedingWordsInSentence = cleanHistory,
            committedWord = canonicalDisplay,
            startsNewSentence = startsNewSentence,
            endsCurrentSentence = endsCurrentSentence
        )
        cacheClear()

        val dao = lexiconDao ?: return null
        return ioScope.launch {
            try {
                dao.incrementLearnedWord(
                    wordLower = lower,
                    displayWord = canonicalDisplay,
                    delta = NgramLanguageModel.LEARNING_DELTA,
                    posTag = inferredPos,
                    isPinnedMemory = prevEntry?.isPinnedMemory ?: false
                )
                if (startsNewSentence || cleanHistory.isEmpty()) {
                    dao.incrementNgram("<s>", canonicalDisplay, delta = NgramLanguageModel.LEARNING_DELTA)
                } else {
                    val w1 = cleanHistory.last().lowercase()
                    dao.incrementNgram(w1, canonicalDisplay, delta = NgramLanguageModel.LEARNING_DELTA)
                    if (cleanHistory.size >= 2) {
                        val w2w1 = "${cleanHistory[cleanHistory.size - 2].lowercase()} $w1"
                        dao.incrementNgram(w2w1, canonicalDisplay, delta = NgramLanguageModel.LEARNING_DELTA)
                    } else {
                        dao.incrementNgram("<s> $w1", canonicalDisplay, delta = NgramLanguageModel.LEARNING_DELTA)
                    }
                }
                if (endsCurrentSentence) {
                    dao.incrementNgram(lower, "</s>", delta = NgramLanguageModel.LEARNING_DELTA)
                    if (cleanHistory.isNotEmpty()) {
                        dao.incrementNgram("${cleanHistory.last().lowercase()} $lower", "</s>", delta = NgramLanguageModel.LEARNING_DELTA)
                    }
                }
            } catch (e: Exception) {
                logWarn("Failed to persist committed word/ngram to Room", e)
            }
        }
    }

    fun saveToPinnedMemory(word: String, isIncognito: Boolean, isSensitiveField: Boolean): Job? {
        if (isIncognito || isSensitiveField) return null
        val clean = word.trim()
        if (clean.length < 2) return null
        val lower = clean.lowercase()
        blockedWords.remove(lower)
        val safePos = exactLowerMap[lower]?.posTag ?: inferSafePosTag(clean, isMidSentenceCapitalized = true)
        insertLexicalEntry(clean, frequency = 6500, posTag = safePos, isPinnedMemory = true, userBoostCount = 25, isBaseBundled = false)
        cacheClear()

        val dao = lexiconDao ?: return null
        return ioScope.launch {
            try {
                dao.incrementLearnedWord(
                    wordLower = lower,
                    displayWord = clean,
                    delta = 25,
                    posTag = safePos,
                    isPinnedMemory = true
                )
            } catch (e: Exception) {
                logWarn("Failed to persist pinned word to Room", e)
            }
        }
    }

    /**
     * P0-4: Privacy check runs FIRST before any in-memory or Room mutation.
     */
    fun blockSuggestion(word: String, isIncognito: Boolean, isSensitiveField: Boolean): Job? {
        if (isIncognito || isSensitiveField) return null
        val lower = word.trim().lowercase()
        if (lower.isEmpty()) return null
        blockedWords.add(lower)
        removeWordFromIndexes(lower)
        cacheClear()

        val dao = lexiconDao ?: return null
        return ioScope.launch {
            try {
                dao.upsertWord(
                    LearnedWordEntity(
                        wordLower = lower,
                        displayWord = word.trim(),
                        frequency = 0,
                        posTag = "UNK",
                        isPinnedMemory = false,
                        isBlocked = true
                    )
                )
            } catch (e: Exception) {
                logWarn("Failed to persist blocked word to Room", e)
            }
        }
    }

    fun recordCorrectionAccepted(typed: String, corrected: String, isIncognito: Boolean, isSensitiveField: Boolean): Job? {
        if (isIncognito || isSensitiveField) return null
        val pairKey = "${typed.lowercase()}->${corrected.lowercase()}"
        acceptedPairs.merge(pairKey, 1) { old, add -> (old + add).coerceAtMost(1000) }
        cacheClear()

        val dao = lexiconDao ?: return null
        return ioScope.launch {
            try {
                dao.incrementAcceptedFeedback(typed.lowercase(), corrected)
            } catch (e: Exception) {
                logWarn("Failed to persist accepted correction feedback", e)
            }
        }
    }

    /**
     * P0-4: Privacy check runs FIRST before any in-memory or Room mutation.
     */
    fun recordCorrectionRejected(typed: String, corrected: String, isIncognito: Boolean, isSensitiveField: Boolean): Job? {
        if (isIncognito || isSensitiveField) return null
        val pairKey = "${typed.lowercase()}->${corrected.lowercase()}"
        rejectedPairs.merge(pairKey, 1) { old, add -> (old + add).coerceAtMost(1000) }
        cacheClear()

        val dao = lexiconDao ?: return null
        return ioScope.launch {
            try {
                dao.incrementRejectedFeedback(typed.lowercase(), corrected)
            } catch (e: Exception) {
                logWarn("Failed to persist rejected correction feedback", e)
            }
        }
    }

    private fun clearInMemoryUserOverlayOnly() {
        ngramModel.clearUserLearnedTransitions()
        acceptedPairs.clear()
        rejectedPairs.clear()
        blockedWords.clear()
        lastAutoCorrection = null

        val nonBaseKeys = exactLowerMap.keys.filter { !baseEntriesSnapshot.containsKey(it) }.toList()
        for (k in nonBaseKeys) {
            removeWordFromIndexes(k)
        }
        for ((low, baseEntry) in baseEntriesSnapshot) {
            exactLowerMap[low] = baseEntry
            indexEntryIntoTrieAndBuckets(low, baseEntry)
        }
        ngramModel.removeUserUnigramsNotInBase(baseEntriesSnapshot.keys)
        cacheClear()
    }

    /**
     * P1-5: Complete clear of all user-learned vocabulary, user-added dictionary/Trie/bucket entries,
     * accepted/rejected feedback, blocked words, user N-grams, and caches, while keeping the
     * bundled base dictionary and base language model intact.
     */
    fun clearLearnedVocabulary() {
        clearInMemoryUserOverlayOnly()
    }

    fun clearRejectedWords() {
        blockedWords.clear()
        rejectedPairs.clear()
        for ((low, baseEntry) in baseEntriesSnapshot) {
            if (!exactLowerMap.containsKey(low)) {
                exactLowerMap[low] = baseEntry
                indexEntryIntoTrieAndBuckets(low, baseEntry)
            }
        }
        cacheClear()
    }

    private fun matchesLanguagePref(word: String, pref: LanguagePreference): Boolean {
        if (pref == LanguagePreference.ENGLISH_ONLY) {
            return !indianHinglishTokens.contains(word.lowercase())
        }
        return true
    }

    private fun preserveCapitalization(candidate: String, typed: String): String {
        if (typed.length >= 2 && typed.all { it.isLetter() && it.isUpperCase() }) {
            return candidate.uppercase()
        }
        if (candidate.firstOrNull()?.isUpperCase() == true) return candidate
        return if (typed.firstOrNull()?.isUpperCase() == true) {
            candidate.replaceFirstChar { it.uppercase() }
        } else candidate
    }

    private fun formatSentenceCase(word: String, capitalize: Boolean): String =
        if (capitalize && word.isNotEmpty()) word.replaceFirstChar { it.uppercase() } else word
}
