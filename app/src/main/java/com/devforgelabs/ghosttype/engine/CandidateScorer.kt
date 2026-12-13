package com.devforgelabs.ghosttype.engine

import kotlin.math.abs
import kotlin.math.ln

class CandidateScorer(
    var weights: ScoringWeights = ScoringWeights()
) {
    fun scoreComposingCandidate(
        typed: String,
        entry: LexicalEntry,
        ngramModel: NgramLanguageModel,
        precedingWords: List<String>,
        precedingPosTags: List<String>,
        sentenceEnded: Boolean,
        isCompletion: Boolean,
        pairAcceptedCount: Int = 0,
        pairRejectedCount: Int = 0
    ): ScoredCandidate {
        val candidate = entry.displayWord
        val rawEditSim = if (isCompletion && candidate.lowercase().startsWith(typed.lowercase())) {
            val completionRatio = typed.length.toDouble() / candidate.length.coerceAtLeast(1)
            (0.76 + 0.24 * completionRatio).coerceIn(0.0, 1.0)
        } else {
            EditDistanceMetrics.normalizedEditSimilarity(typed, candidate)
        }

        val freqScore = ngramModel.unigramScore(candidate.lowercase(), entry.frequency)
        val ctxScore = ngramModel.contextualProbability(
            candidate = candidate,
            candidatePos = entry.posTag,
            precedingWords = precedingWords,
            precedingPosTags = precedingPosTags,
            sentenceEnded = sentenceEnded
        )
        val charSim = EditDistanceMetrics.characterSimilarity(typed, candidate)
        val phonSim = if (isCompletion) {
            maxOf(PhoneticEncoder.similarity(typed, candidate.take(typed.length + 2)), 0.65)
        } else {
            PhoneticEncoder.similarity(typed, candidate)
        }

        // Exact phonetic skeleton equivalence boost for high-frequency words ("fone" -> "phone")
        val phoneticExactBoost = if (!isCompletion && phonSim >= 0.99 && abs(typed.length - candidate.length) <= 1 && entry.frequency >= 1000) {
            0.12
        } else 0.0
        val editSim = (rawEditSim + phoneticExactBoost).coerceIn(0.0, 1.0)

        val baseUserScore = when {
            entry.isPinnedMemory -> 0.85
            entry.userBoostCount > 0 -> (ln(1.0 + entry.userBoostCount.coerceAtMost(50)) / ln(51.0)) * 0.75
            else -> 0.0
        }
        val acceptedPairBoost = if (pairAcceptedCount > 0) {
            (0.08 * ln(1.0 + pairAcceptedCount.coerceAtMost(25))).coerceAtMost(0.22)
        } else 0.0
        val userScore = (baseUserScore + acceptedPairBoost).coerceIn(0.0, 1.0)

        val rejectionPenalty = if (pairRejectedCount > 0) (0.35 * pairRejectedCount.coerceAtMost(4)) else 0.0

        val total = ((weights.editDistanceWeight * editSim) +
                (weights.wordFrequencyWeight * freqScore) +
                (weights.contextProbabilityWeight * ctxScore) +
                (weights.characterSimilarityWeight * charSim) +
                (weights.phoneticSimilarityWeight * phonSim) +
                (weights.userPreferenceWeight * userScore) +
                (acceptedPairBoost * 0.65) -
                rejectionPenalty).coerceAtLeast(0.0)

        val contextualBonus = if (ctxScore >= 0.45 && editSim >= 0.60) 0.07 else 0.0
        val confidence = ((0.44 * editSim) + (0.24 * phonSim) + (0.18 * freqScore) + (0.14 * ctxScore) + contextualBonus - (rejectionPenalty * 0.85))
            .coerceIn(0.0, 1.0)

        return ScoredCandidate(
            word = candidate,
            totalScore = total,
            confidence = confidence,
            editSimilarity = editSim,
            frequencyScore = freqScore,
            contextScore = ctxScore,
            phoneticScore = phonSim,
            userScore = userScore,
            isCompletion = isCompletion,
            acceptedCount = pairAcceptedCount,
            rejectedCount = pairRejectedCount
        )
    }

    fun scoreNextWordCandidate(
        entry: LexicalEntry,
        ngramModel: NgramLanguageModel,
        precedingWords: List<String>,
        precedingPosTags: List<String>,
        sentenceEnded: Boolean
    ): ScoredCandidate {
        val candidate = entry.displayWord
        val freqScore = ngramModel.unigramScore(candidate.lowercase(), entry.frequency)
        val ctxScore = ngramModel.contextualProbability(
            candidate = candidate,
            candidatePos = entry.posTag,
            precedingWords = precedingWords,
            precedingPosTags = precedingPosTags,
            sentenceEnded = sentenceEnded
        )
        val userScore = when {
            entry.isPinnedMemory -> 1.0
            entry.userBoostCount > 0 -> (ln(1.0 + entry.userBoostCount.coerceAtMost(50)) / ln(51.0)) * 0.85
            else -> 0.0
        }

        val total = (0.64 * ctxScore) + (0.26 * freqScore) + (0.10 * userScore)
        return ScoredCandidate(
            word = candidate,
            totalScore = total,
            confidence = ctxScore,
            editSimilarity = 1.0,
            frequencyScore = freqScore,
            contextScore = ctxScore,
            phoneticScore = 1.0,
            userScore = userScore,
            isCompletion = false
        )
    }
}
