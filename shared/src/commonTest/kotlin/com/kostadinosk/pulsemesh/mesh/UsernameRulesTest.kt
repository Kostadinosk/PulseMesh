// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UsernameRulesTest {
    @Test fun normalizeMatchesAccountRules() {
        assertEquals("kosta_1", UsernameRules.normalize("  @Kosta_1! "))
        assertEquals(24, UsernameRules.normalize("a".repeat(40)).length)
    }
    @Test fun problems() {
        assertEquals(UsernameRules.Problem.EMPTY, UsernameRules.problem("  "))
        assertEquals(UsernameRules.Problem.TOO_SHORT, UsernameRules.problem("ab"))
        assertEquals(UsernameRules.Problem.ONLY_SEPARATORS, UsernameRules.problem("___"))
        assertNull(UsernameRules.problem("abc"))
    }
    @Test fun suggestionsAreValidDistinctAndStable() {
        val s = UsernameRules.suggestions("kostas")
        assertEquals(3, s.size)
        assertEquals(s.distinct(), s)
        assertTrue(s.none { it == "kostas" })
        assertTrue(s.all { UsernameRules.problem(it) == null })
        assertEquals(s, UsernameRules.suggestions("kostas"))
    }
    @Test fun longNamesStayWithinTheLimit() {
        assertTrue(UsernameRules.suggestions("a".repeat(24)).all { it.length <= UsernameRules.MAX_LENGTH })
    }
    @Test fun tooShortGivesNothing() = assertTrue(UsernameRules.suggestions("ab").isEmpty())
}
