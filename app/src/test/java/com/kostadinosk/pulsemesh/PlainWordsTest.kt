// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The texts of the chat screens use plain words, in English and in Greek. */
class PlainWordsTest {
    private val root = listOf("src/main/java/com/kostadinosk/pulsemesh", "app/src/main/java/com/kostadinosk/pulsemesh")
        .map(::File).first { it.isDirectory }

    private val files = listOf(
        "ui/screens/MeshChatScreen.kt", "ui/screens/MessageBubble.kt", "ui/screens/ConversationItemCard.kt",
        "ui/components/SafetyNumberSheet.kt", "ui/components/KeyChangeNotice.kt", "ui/components/PulseMeshTopBar.kt",
        "viewmodel/VmChatSendOps.kt"
    ).map { File(root, it) } + File(root, "ui/screens/chat").listFiles()!!

    // tr("English", "Greek"), say(...) and AppStrings.tr(language, ...). Wire tags and badges are not texts.
    private val pair = Regex("""\b(?:tr|say)\(\s*(?:[\w.]+,\s*)?"((?:\\.|[^"\\])*)"\s*,\s*"((?:\\.|[^"\\])*)"""")
    private val technical = Regex("AES|PMDR|PM2|PM3|0xNodeId|E2EE|prekey")

    private val texts = files.flatMap { f -> pair.findAll(f.readText()).map { it.groupValues[1] to it.groupValues[2] }.toList() }

    @Test
    fun chatScreensUseNoTechnicalNames() {
        assertTrue(texts.size > 50)
        assertEquals(emptyList<Pair<String, String>>(), texts.filter { technical.containsMatchIn(it.first + " " + it.second) })
        // Texts written without a translation.
        val bare = Regex("""(?:contentDescription = |\?: )"[^"]*(?:AES|E2EE|PMDR)[^"]*"""")
        assertEquals(emptyList<String>(), files.flatMap { f -> bare.findAll(f.readText()).map { it.value }.toList() })
    }

    @Test
    fun theSafetyNumberIsChecked() {
        assertTrue(texts.any { it == "Check safety number" to "Έλεγχος αριθμού ασφαλείας" })
    }
}
