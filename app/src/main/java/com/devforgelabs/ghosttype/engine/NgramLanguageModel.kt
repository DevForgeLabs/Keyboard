package com.devforgelabs.ghosttype.engine

import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ln

/**
 * Statistical Unigram + Bigram + Trigram language model with:
 * - Exact 1:1 count parity with Room SQLite (`LEARNING_DELTA = 1`)
 * - Accurate sentence-boundary handling:
 *     * `previousSentenceEnded == true` or `precedingWords.isEmpty()` -> records `<s> -> committedWord`
 *     * `endsSentence == true` on `committedWord` (e.g. "I like pizza.") -> records `I -> like`, `like -> pizza`,
 *       `I like -> pizza`, and `pizza -> </s>`, WITHOUT falsely recording `<s> -> pizza`!
 * - Clean separation between bundled base N-grams and user-learned transitions so clearing learned data
 *   restores the exact base language model without wiping bundled knowledge.
 */
class NgramLanguageModel {

    companion object {
        const val LEARNING_DELTA = 1
    }

    private val baseUnigramCounts = ConcurrentHashMap<String, Int>()
    private val userUnigramCounts = ConcurrentHashMap<String, Int>()
    private val unigramDisplayMap = ConcurrentHashMap<String, String>()
    private val totalUnigramTokens = AtomicLong(100000L)

    @Volatile
    private var topUnigramFallback: List<String> = emptyList()

    // Base bundled transitions (preserved on clearUserLearning)
    private val baseBigramCounts = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    private val baseTrigramCounts = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    // User-learned & persisted transitions (1:1 parity with Room ngram_transitions)
    private val userBigramCounts = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    private val userTrigramCounts = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    private val backoffAlpha = 0.40
    private val laplaceDelta = 0.50

    fun loadNgramsFromStream(inputStream: InputStream) {
        inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { line ->
                val parts = line.split('	')
                if (parts.size >= 4) {
                    val order = parts[0].toIntOrNull() ?: return@forEach
                    val ctx = parts[1].trim().lowercase()
                    val next = parts[2].trim()
                    val count = parts[3].trim().toIntOrNull() ?: 1
                    when (order) {
                        2 -> recordBaseBigram(ctx, next, count)
                        3 -> recordBaseTrigram(ctx, next, count)
                    }
                }
            }
        }
        rebuildUnigramFallbackIndex()
    }

    fun recordBaseUnigram(wordLower: String, count: Int, displayWord: String = wordLower) {
        baseUnigramCounts.merge(wordLower, count) { old, add -> (old + add).coerceAtMost(250000) }
        unigramDisplayMap.putIfAbsent(wordLower, displayWord)
        totalUnigramTokens.addAndGet(count.toLong())
    }

    fun recordUserUnigram(wordLower: String, count: Int, displayWord: String = wordLower) {
        userUnigramCounts.merge(wordLower, count) { old, add -> (old + add).coerceAtMost(50000) }
        unigramDisplayMap.putIfAbsent(wordLower, displayWord)
        totalUnigramTokens.addAndGet(count.toLong())
    }

    fun removeUserUnigramsNotInBase(baseVocabLower: Set<String>) {
        userUnigramCounts.clear()
        val iter = baseUnigramCounts.keys.iterator()
        while (iter.hasNext()) {
            val k = iter.next()
            if (k !in baseVocabLower) iter.remove()
        }
        rebuildUnigramFallbackIndex()
    }

    fun rebuildUnigramFallbackIndex(maxEntries: Int = 64) {
        val combined = HashMap<String, Int>(baseUnigramCounts.size + userUnigramCounts.size)
        baseUnigramCounts.forEach { (k, v) -> combined[k] = v }
        userUnigramCounts.forEach { (k, v) -> combined[k] = (combined[k] ?: 0) + v }

        topUnigramFallback = combined.entries
            .asSequence()
            .filter { (low, _) -> low.length >= 2 || low == "i" || low == "a" }
            .sortedByDescending { it.value }
            .take(maxEntries)
            .map { (low, _) -> unigramDisplayMap[low] ?: low }
            .toList()
    }

    fun recordBaseBigram(w1Lower: String, nextWord: String, count: Int = 1) {
        val bucket = baseBigramCounts.computeIfAbsent(w1Lower) { ConcurrentHashMap() }
        bucket.merge(nextWord, count) { old, add -> (old + add).coerceAtMost(50000) }
    }

    fun recordBaseTrigram(w1w2Lower: String, nextWord: String, count: Int = 1) {
        val bucket = baseTrigramCounts.computeIfAbsent(w1w2Lower) { ConcurrentHashMap() }
        bucket.merge(nextWord, count) { old, add -> (old + add).coerceAtMost(50000) }
    }

    /**
     * Records a user-learned bigram transition using exact delta (default = 1) matching Room SQLite.
     */
    fun recordUserBigram(w1Lower: String, nextWord: String, count: Int = LEARNING_DELTA) {
        val bucket = userBigramCounts.computeIfAbsent(w1Lower.lowercase()) { ConcurrentHashMap() }
        bucket.merge(nextWord, count) { old, add -> (old + add).coerceAtMost(5000) }
    }

    /**
     * Records a user-learned trigram transition using exact delta (default = 1) matching Room SQLite.
     */
    fun recordUserTrigram(w1w2Lower: String, nextWord: String, count: Int = LEARNING_DELTA) {
        val bucket = userTrigramCounts.computeIfAbsent(w1w2Lower.lowercase()) { ConcurrentHashMap() }
        bucket.merge(nextWord, count) { old, add -> (old + add).coerceAtMost(5000) }
    }

    fun getUserBigramCount(w1Lower: String, nextWord: String): Int {
        val bucket = userBigramCounts[w1Lower.lowercase()] ?: return 0
        return bucket.entries.firstOrNull { it.key.equals(nextWord, ignoreCase = true) }?.value ?: 0
    }

    fun getUserTrigramCount(w1w2Lower: String, nextWord: String): Int {
        val bucket = userTrigramCounts[w1w2Lower.lowercase()] ?: return 0
        return bucket.entries.firstOrNull { it.key.equals(nextWord, ignoreCase = true) }?.value ?: 0
    }

    fun getCombinedBigramCount(w1Lower: String, nextWord: String): Int {
        val key = w1Lower.lowercase()
        val base = baseBigramCounts[key]?.entries?.firstOrNull { it.key.equals(nextWord, ignoreCase = true) }?.value ?: 0
        val user = userBigramCounts[key]?.entries?.firstOrNull { it.key.equals(nextWord, ignoreCase = true) }?.value ?: 0
        return base + user
    }

    fun getCombinedTrigramCount(w1w2Lower: String, nextWord: String): Int {
        val key = w1w2Lower.lowercase()
        val base = baseTrigramCounts[key]?.entries?.firstOrNull { it.key.equals(nextWord, ignoreCase = true) }?.value ?: 0
        val user = userTrigramCounts[key]?.entries?.firstOrNull { it.key.equals(nextWord, ignoreCase = true) }?.value ?: 0
        return base + user
    }

    /**
     * Accurately observes sentence transitions:
     * - `precedingWordsInSentence`: words before `committedWord` within the CURRENT sentence.
     * - `startsNewSentence`: true when `committedWord` is the first word of a sentence
     *    (e.g., empty editor, after `.`, `!`, `?`, or newline).
     * - `endsCurrentSentence`: true when `committedWord` terminates the sentence (e.g., `"pizza."`).
     *
     * Example: `"I like pizza."`
     *   1. `"I"` (preceding=[], startsNewSentence=true, endsCurrentSentence=false)
     *      -> records bigram `<s> -> I`
     *   2. `"like"` (preceding=["I"], startsNewSentence=false, endsCurrentSentence=false)
     *      -> records bigram `i -> like` and trigram `<s> i -> like`
     *   3. `"pizza."` (preceding=["I", "like"], startsNewSentence=false, endsCurrentSentence=true)
     *      -> records bigram `like -> pizza`, trigram `i like -> pizza`,
     *         and end-of-sentence markers `pizza -> </s>` and `i like -> </s>` (when followed by boundary).
     *      -> NEVER records `<s> -> pizza`!
     */
    fun observeSentenceTransition(
        precedingWordsInSentence: List<String>,
        committedWord: String,
        startsNewSentence: Boolean,
        endsCurrentSentence: Boolean
    ) {
        val lowWord = committedWord.lowercase()
        recordUserUnigram(lowWord, LEARNING_DELTA, committedWord)

        val cleanPrev = precedingWordsInSentence.map { it.lowercase() }.filter { it.isNotEmpty() }
        if (startsNewSentence || cleanPrev.isEmpty()) {
            recordUserBigram("<s>", committedWord, LEARNING_DELTA)
        } else {
            val w1 = cleanPrev.last()
            recordUserBigram(w1, committedWord, LEARNING_DELTA)
            if (cleanPrev.size >= 2) {
                val w2w1 = "${cleanPrev[cleanPrev.size - 2]} $w1"
                recordUserTrigram(w2w1, committedWord, LEARNING_DELTA)
            } else {
                recordUserTrigram("<s> $w1", committedWord, LEARNING_DELTA)
            }
        }

        if (endsCurrentSentence) {
            recordUserBigram(lowWord, "</s>", LEARNING_DELTA)
            if (cleanPrev.isNotEmpty()) {
                recordUserTrigram("${cleanPrev.last()} $lowWord", "</s>", LEARNING_DELTA)
            }
        }
    }

    fun clearUserLearnedTransitions() {
        userBigramCounts.clear()
        userTrigramCounts.clear()
        userUnigramCounts.clear()
        rebuildUnigramFallbackIndex()
    }

    fun unigramScore(wordLower: String, rawLexiconFreq: Int): Double {
        val combinedUni = (baseUnigramCounts[wordLower] ?: 0) + (userUnigramCounts[wordLower] ?: 0)
        val effectiveCount = maxOf(combinedUni, rawLexiconFreq).coerceAtLeast(1)
        val logRatio = ln(effectiveCount.toDouble() + 1.0) / ln(80000.0)
        return logRatio.coerceIn(0.05, 1.0)
    }

    fun contextualProbability(
        candidate: String,
        candidatePos: String,
        precedingWords: List<String>,
        precedingPosTags: List<String>,
        sentenceEnded: Boolean
    ): Double {
        val cLow = candidate.lowercase()
        val vocabSize = (baseUnigramCounts.size + userUnigramCounts.size).coerceAtLeast(10000).toDouble()
        val uniFreq = (baseUnigramCounts[cLow] ?: 0) + (userUnigramCounts[cLow] ?: 0)
        val pUni = (uniFreq + laplaceDelta) / (totalUnigramTokens.get().toDouble() + laplaceDelta * vocabSize)

        val cleanPrev = precedingWords.map { it.lowercase() }.filter { it.isNotEmpty() }
        val effectivePrev = if (sentenceEnded || cleanPrev.isEmpty()) listOf("<s>") else cleanPrev

        val w1 = effectivePrev.last()
        val biTotal = (sumContextTotals(baseBigramCounts[w1]) + sumContextTotals(userBigramCounts[w1])).toDouble()
        val biMatchCount = getCombinedBigramCount(w1, candidate)

        val pBi = if (biMatchCount > 0 && biTotal > 0.0) {
            (biMatchCount + laplaceDelta) / (biTotal + laplaceDelta * 250.0)
        } else {
            backoffAlpha * pUni
        }

        val pTri = if (effectivePrev.size >= 2) {
            val w2w1 = "${effectivePrev[effectivePrev.size - 2]} $w1"
            val triTotal = (sumContextTotals(baseTrigramCounts[w2w1]) + sumContextTotals(userTrigramCounts[w2w1])).toDouble()
            val triMatchCount = getCombinedTrigramCount(w2w1, candidate)
            if (triMatchCount > 0 && triTotal > 0.0) {
                (triMatchCount + laplaceDelta) / (triTotal + laplaceDelta * 120.0)
            } else {
                backoffAlpha * pBi
            }
        } else if (w1 == "<s>") {
            pBi
        } else {
            val sW1 = "<s> $w1"
            val triTotal = (sumContextTotals(baseTrigramCounts[sW1]) + sumContextTotals(userTrigramCounts[sW1])).toDouble()
            val triMatchCount = getCombinedTrigramCount(sW1, candidate)
            if (triMatchCount > 0 && triTotal > 0.0) {
                (triMatchCount + laplaceDelta) / (triTotal + laplaceDelta * 120.0)
            } else {
                backoffAlpha * pBi
            }
        }

        val rawInterp = (0.55 * pTri) + (0.30 * pBi) + (0.15 * pUni)
        val scaledProb = (ln(rawInterp * 100000.0 + 1.0) / ln(25000.0)).coerceIn(0.0, 0.85)
        val posBoost = computePosTransitionBoost(precedingPosTags.lastOrNull(), w1, candidatePos)
        return (scaledProb + posBoost).coerceIn(0.0, 1.0)
    }

    fun predictNextWordsFromDistribution(
        precedingWords: List<String>,
        sentenceEnded: Boolean,
        limit: Int = 12
    ): List<String> {
        val cleanPrev = precedingWords.map { it.lowercase() }.filter { it.isNotEmpty() }
        val effectivePrev = if (sentenceEnded || cleanPrev.isEmpty()) listOf("<s>") else cleanPrev
        val w1 = effectivePrev.last()

        val candidatePool = LinkedHashSet<String>()

        // Tier 1: Trigram context (user + base merged)
        val triKey = if (effectivePrev.size >= 2) "${effectivePrev[effectivePrev.size - 2]} $w1" else if (w1 != "<s>") "<s> $w1" else null
        if (triKey != null) {
            mergedTopEntries(baseTrigramCounts[triKey], userTrigramCounts[triKey], limit)
                .filter { it != "</s>" }
                .forEach { candidatePool.add(it) }
        }

        // Tier 2: Bigram context (user + base merged)
        mergedTopEntries(baseBigramCounts[w1], userBigramCounts[w1], limit)
            .filter { it != "</s>" }
            .forEach { candidatePool.add(it) }

        // Tier 3: Unigram frequency fallback when higher-order contexts are sparse or unseen
        if (candidatePool.size < limit) {
            if (topUnigramFallback.isEmpty() && (baseUnigramCounts.isNotEmpty() || userUnigramCounts.isNotEmpty())) {
                rebuildUnigramFallbackIndex()
            }
            for (uniWord in topUnigramFallback) {
                if (candidatePool.size >= limit) break
                if (!uniWord.equals(w1, ignoreCase = true) && uniWord != "</s>") {
                    candidatePool.add(uniWord)
                }
            }
        }

        return candidatePool.toList()
    }

    private fun sumContextTotals(bucket: ConcurrentHashMap<String, Int>?): Int {
        if (bucket == null) return 0
        var sum = 0
        for (v in bucket.values) sum += v
        return sum
    }

    private fun mergedTopEntries(
        base: ConcurrentHashMap<String, Int>?,
        user: ConcurrentHashMap<String, Int>?,
        limit: Int
    ): List<String> {
        if (base == null && user == null) return emptyList()
        val combined = HashMap<String, Int>()
        base?.forEach { (k, v) -> combined[k] = v }
        user?.forEach { (k, v) -> combined[k] = (combined[k] ?: 0) + v * 12 }
        return combined.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    private fun computePosTransitionBoost(prevPos: String?, prevWordLower: String, candPos: String): Double {
        if (candPos == "UNK" || candPos.isEmpty()) return 0.0
        if (prevWordLower == "to" && candPos == "VB") return 0.16
        if (prevPos == "TO" && candPos == "VB") return 0.16
        if (prevWordLower in setOf("am", "is", "are", "was", "were") && candPos == "VBG") return 0.16
        if (prevPos != null && prevPos != "UNK" && prevPos in setOf("DT", "PRP$") && candPos.startsWith("NN")) return 0.12
        if (prevPos == "MD" && candPos == "VB") return 0.14
        return 0.0
    }
}
