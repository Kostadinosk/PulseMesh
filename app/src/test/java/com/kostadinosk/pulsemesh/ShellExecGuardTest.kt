// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ShellExecGuardTest {

    @Test
    fun `only root detection and the fixed radio command may start a process`() {
        val pattern = Regex("""Runtime\.getRuntime\(\)\.exec|ProcessBuilder\(""")
        val users = File("src/main/java").walkTopDown()
            .filter { it.extension == "kt" && pattern.containsMatchIn(it.readText()) }
            .map { it.name }.toSet()
        assertEquals(setOf("RootDetector.kt", "MeshViewModel.kt"), users)
    }
}
