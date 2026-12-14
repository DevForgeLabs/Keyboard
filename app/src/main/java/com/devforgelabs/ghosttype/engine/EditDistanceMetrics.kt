package com.devforgelabs.ghosttype.engine

import kotlin.math.max
import kotlin.math.min

object EditDistanceMetrics {

    fun levenshtein(a: String, b: String): Int {
        val la = a.length
        val lb = b.length
        val dp = IntArray(lb + 1) { it }
        for (i in 1..la) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..lb) {
                val tmp = dp[j]
                dp[j] = if (a[i - 1] == b[j - 1]) prev else 1 + min(prev, min(dp[j], dp[j - 1]))
                prev = tmp
            }
        }
        return dp[lb]
    }

    fun weightedDamerauLevenshtein(typed: String, candidate: String): Double {
        val a = typed.lowercase()
        val b = candidate.lowercase()
        if (a == b) return 0.0

        val la = a.length
        val lb = b.length
        val dp = Array(la + 1) { DoubleArray(lb + 1) }

        for (i in 0..la) dp[i][0] = i.toDouble()
        for (j in 0..lb) dp[0][j] = j.toDouble()

        for (i in 1..la) {
            for (j in 1..lb) {
                val subCost = KeyboardProximityMap.substitutionCost(a[i - 1], b[j - 1])
                val delCost = if (i > 1 && a[i - 1] == a[i - 2]) 0.30 else 0.85
                val insCost = if (j > 1 && b[j - 1] == b[j - 2]) 0.40 else 0.72

                var best = min(
                    min(dp[i - 1][j] + delCost, dp[i][j - 1] + insCost),
                    dp[i - 1][j - 1] + subCost
                )

                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, dp[i - 2][j - 2] + 0.42)
                }

                dp[i][j] = best
            }
        }
        return dp[la][lb]
    }

    fun normalizedEditSimilarity(typed: String, candidate: String): Double {
        val maxLen = max(typed.length, candidate.length).coerceAtLeast(1)
        val dist = weightedDamerauLevenshtein(typed, candidate)
        return (1.0 - (dist / maxLen.toDouble())).coerceIn(0.0, 1.0)
    }

    /**
     * Transposition-aware character structural similarity:
     * Accounts for exact positional matches AND adjacent character transpositions
     * (e.g., "teh" vs "the" matches 't' plus transposed 'eh'/'he').
     */
    fun characterSimilarity(typed: String, candidate: String): Double {
        val a = typed.lowercase()
        val b = candidate.lowercase()
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0

        val minLen = min(a.length, b.length)
        var alignedScore = 0.0
        var i = 0
        while (i < minLen) {
            if (a[i] == b[i]) {
                alignedScore += 1.0
                i++
            } else if (i + 1 < minLen && a[i] == b[i + 1] && a[i + 1] == b[i]) {
                alignedScore += 1.70
                i += 2
            } else {
                i++
            }
        }
        val firstMatch = if (a[0] == b[0]) 0.22 else 0.0
        val lastMatch = if (a.last() == b.last()) 0.14 else 0.0
        val positionalScore = (alignedScore / max(a.length, b.length)) * 0.64
        return (firstMatch + lastMatch + positionalScore).coerceIn(0.0, 1.0)
    }

    fun collapseRepeatedRuns(word: String): List<String> {
        val variants = LinkedHashSet<String>()
        val collapsedTriple = word.replace(Regex("""(.)\1{2,}"""), "$1$1")
        val collapsedDouble = word.replace(Regex("""(.)\1+"""), "$1")
        if (collapsedTriple != word) variants.add(collapsedTriple)
        if (collapsedDouble != word) variants.add(collapsedDouble)
        return variants.toList()
    }
}
