package com.devforgelabs.ghosttype.engine

import kotlin.math.hypot

/**
 * Models physical 2D QWERTY keycap geometry so adjacent fat-finger slips
 * (e.g., e<->r, t<->y, a<->s, n<->m, i<->o) incur lower substitution cost than distant keys.
 */
object KeyboardProximityMap {

    private data class KeyCoord(val row: Double, val col: Double)

    private val coords: Map<Char, KeyCoord> = buildMap {
        val row0 = "qwertyuiop"
        val row1 = "asdfghjkl"
        val row2 = "zxcvbnm"
        row0.forEachIndexed { idx, ch -> put(ch, KeyCoord(0.0, idx.toDouble())) }
        row1.forEachIndexed { idx, ch -> put(ch, KeyCoord(1.0, idx + 0.25)) }
        row2.forEachIndexed { idx, ch -> put(ch, KeyCoord(2.0, idx + 0.75)) }
    }

    fun substitutionCost(a: Char, b: Char): Double {
        val la = a.lowercaseChar()
        val lb = b.lowercaseChar()
        if (la == lb) return 0.0
        val ca = coords[la] ?: return 1.0
        val cb = coords[lb] ?: return 1.0
        val dist = hypot(ca.row - cb.row, ca.col - cb.col)
        return when {
            dist <= 1.15 -> 0.35 // Direct horizontal/vertical neighbor
            dist <= 1.50 -> 0.50 // Diagonal neighbor
            dist <= 2.20 -> 0.78
            else -> 1.0
        }
    }

    fun areNeighbors(a: Char, b: Char): Boolean = substitutionCost(a, b) <= 0.50
}
