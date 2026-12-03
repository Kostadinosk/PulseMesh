// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app must never point at public volunteer or proprietary tile servers (docs/OFFLINE_MAPS.md). */
class TileServerPolicyTest {
    private val banned = listOf("tile.openstreetmap.org/{", "opentopomap.org/{", "arcgisonline.com/ArcGIS/rest/services/World_Imagery")

    @Test fun noHardCodedPublicTileServerTemplates() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "app/src/main").isDirectory }
        val offenders = File(root, "app/src").walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "js") && !it.path.contains("/test/") }
            .filter { f -> val t = f.readText(); banned.any { t.contains(it) } }
            .map { it.path }.toList()
        assertTrue("Public tile server URLs found: $offenders", offenders.isEmpty())
    }
}
