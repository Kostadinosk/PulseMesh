// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

/** Username rules and suggestions, kept pure so they can be tested without a network or Android. */
object UsernameRules {
    const val MIN_LENGTH = 3
    const val MAX_LENGTH = 24

    enum class Problem { EMPTY, TOO_SHORT, ONLY_SEPARATORS }

    /** Same normalisation the account system uses: lower case, letters, digits, underscore, hyphen. */
    fun normalize(raw: String): String =
        raw.trim().removePrefix("@").lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }.take(MAX_LENGTH)

    fun problem(raw: String): Problem? {
        val n = normalize(raw)
        return when {
            n.isEmpty() -> Problem.EMPTY
            n.all { it == '_' || it == '-' } -> Problem.ONLY_SEPARATORS
            n.length < MIN_LENGTH -> Problem.TOO_SHORT
            else -> null
        }
    }

    /**
     * Up to [count] alternatives for a taken name, in a stable order so the same input gives the same
     * suggestions: a number suffix, an underscore suffix, and a short word suffix. Every result is valid.
     */
    fun suggestions(taken: String, count: Int = 3): List<String> {
        val base = normalize(taken).trim('_', '-')
        if (base.length < MIN_LENGTH) return emptyList()
        val roomed = base.take(MAX_LENGTH - 3)
        val candidates = listOf(
            "${roomed}${(base.sumOf { it.code } % 90) + 10}",
            "${base.take(MAX_LENGTH - 1)}_",
            "${roomed}_x",
            "the_${base.take(MAX_LENGTH - 4)}",
            "${roomed}${(base.length * 7) % 900 + 100}"
        )
        return candidates.map { normalize(it) }
            .filter { it != base && problem(it) == null }
            .distinct()
            .take(count)
    }
}
