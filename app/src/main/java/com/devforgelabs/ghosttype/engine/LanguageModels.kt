package com.devforgelabs.ghosttype.engine

enum class EngineReadiness {
    UNINITIALIZED,
    LOADING_ASSETS,
    READY,
    DEGRADED_RECOVERY
}

enum class AutocorrectAggressiveness(val label: String, val confidenceThreshold: Double) {
    OFF("Off", 1.01),
    CONSERVATIVE("Conservative", 0.62),
    BALANCED("Balanced", 0.52),
    AGGRESSIVE("Aggressive", 0.42)
}

enum class LanguagePreference(val label: String) {
    MIXED("English + Indian English"),
    ENGLISH_ONLY("Standard English"),
    HINGLISH_PRIORITY("Indian English / Hinglish")
}

data class ScoringWeights(
    val editDistanceWeight: Double = 0.30,
    val wordFrequencyWeight: Double = 0.22,
    val contextProbabilityWeight: Double = 0.22,
    val characterSimilarityWeight: Double = 0.10,
    val phoneticSimilarityWeight: Double = 0.10,
    val userPreferenceWeight: Double = 0.06
)

data class LexicalEntry(
    val displayWord: String,
    val frequency: Int,
    val posTag: String = "UNK",
    val phoneticKey: String = "",
    val isProperNoun: Boolean = false,
    val isPinnedMemory: Boolean = false,
    val userBoostCount: Int = 0
)

data class ScoredCandidate(
    val word: String,
    val totalScore: Double,
    val confidence: Double,
    val editSimilarity: Double,
    val frequencyScore: Double,
    val contextScore: Double,
    val phoneticScore: Double,
    val userScore: Double,
    val isCompletion: Boolean,
    val acceptedCount: Int = 0,
    val rejectedCount: Int = 0
)

data class SuggestionResult(
    val typedLiteral: String,
    val candidates: List<ScoredCandidate>,
    val isComposingWord: Boolean
)

data class PendingAutoCorrection(
    val originalTyped: String,
    val correctedTo: String,
    val trailingSuffix: String = " "
)
