// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.AppLockTimeout
import com.kostadinosk.pulsemesh.model.BatteryPowerProfile
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.ConnectionChecklist
import com.kostadinosk.pulsemesh.service.ConnectionDoctorSnapshot
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Settings screens and the dialogs reached from them follow the app's own language switch,
 * so every user-visible literal there goes through `AppStrings.tr(lang, English, Greek)`.
 */
class GreekTextsTest {

    private val ui = listOf("src/main/java", "app/src/main/java")
        .map { File(it, "com/kostadinosk/pulsemesh/ui") }
        .first { it.isDirectory }

    private fun inScope(): List<File> {
        val screens = File(ui, "screens").listFiles().orEmpty().filter { it.name.startsWith("Settings") && it.isFile }
        val subScreens = File(ui, "screens/settings").listFiles().orEmpty().toList()
        val others = listOf(
            "screens/ChangePasswordDialog.kt", "screens/InternetShareGuide.kt", "screens/RootBoosterScreen.kt",
            "screens/TacticalDeviceWizardScreen.kt", "components/ConnectShareSheet.kt", "components/EmergencySosSheet.kt",
            "components/InteractiveMapAreaSelectorDialog.kt", "components/LiveBleDiagnosticPanel.kt",
            "components/ProMeshRssiChart.kt", "onboarding/PulseOnboardingScreen.kt"
        ).map { File(ui, it) }
        val main = listOf(
            "screens/MeshChatScreen.kt", "screens/MessageBubble.kt", "screens/ConversationItemCard.kt",
            "screens/SimpleCallVoiceScreen.kt", "screens/chat/ChatSearchAndFilters.kt", "screens/chat/GroupManagementSheet.kt",
            "screens/chat/GroupRequestCard.kt", "screens/chat/VoiceNoteWaveformBubble.kt", "screens/chat/ChatParts.kt",
            "screens/chat/FirstRunGuide.kt", "screens/chat/QuickStatusDialog.kt", "screens/voice/ConferenceGridPanel.kt",
            "screens/voice/VoiceHubScreen.kt", "screens/voice/WalkieTalkieDeckPanel.kt", "screens/map/ExternalMapSourceCard.kt",
            "screens/map/TacticalMapBottomSheet.kt", "screens/map/MapScreen.kt", "components/AppLockOverlay.kt", "components/InformationArchitectureComponents.kt",
            "components/LockScreenCallCoverOverlay.kt", "components/PersistentMiniCallBar.kt", "components/PulseMeshTopBar.kt",
            "components/SafetyNumberSheet.kt", "components/KeyChangeNotice.kt", "components/TacticalMap.kt",
            "components/TelemetryHudCard.kt", "components/TelemetryStatusDrawer.kt"
        ).map { File(ui, it) }
        return screens + subScreens + others + main + File(ui.parentFile, "MainActivity.kt")
    }

    /** Product names, protocol names, units and data that read the same in both languages. */
    private val sameInBoth = setOf(
        // Names of styles and radios, addresses, and the examples of previews.
        "Glass", "Tactical", "Clean", "Field Ops", "Aero", "Wi-Fi Direct", "Wi-Fi Aware", "wss://",
        "wss://relay.example.org", "wss://relay.example.net", "wss://relay.example.com/inbox", "0xA1B2C3D4E5F60001", "0xF0E1D2C3B4A50002",
        // Names, and in the setup the keys of the permission groups.
        "PIN", "Meshtastic", "MeshCore", "radios", "location", "microphone", "notifications", "package",
        "PulseMesh", "Hotspot", "GPS", "English", "EN", "Ελληνικά", "ΕΛ", "SoC", "BLE/Wi-Fi/LoRa", "application/gpx+xml", "FRUTIGER AERO", "Frutiger Aero", "Wi-Fi Aware (NAN)",
        "Wi-Fi Aware (NAN) P2P", "Wi-Fi Direct (P2P)", "BLE L2CAP", "BLE 1M", "SOC / GPU:", "TX / RX", "ECDH P-256",
        "ECDH P-256 E2EE + TOFU", "~3.5 MB", "~110 MB", "PBKDF2 600,000 + AES-256-GCM • 100% Offline",
        "Double Ratchet (PMDR3 Signed Prekeys) + ECDH P-256 + AES-256-GCM", "@username",
        "L1 BLE 1M • L2 BLE Coded LR • L3 BLE 2M • L4 Wi-Fi P2P DNS-SD • L5 NAN • L6 IPv6/mDNS • L7 USB/Eth • L8 eSIM Hybrid",
        // Stored default callsign and offline area, not labels; stored data stays English.
        "Operator", "Selected Area (%.2f, %.2f)", "Custom user-selected offline area",
        // Keys of the chart's data and other values that never reach the screen.
        "UTF-8", "wt", "UNUSED_VARIABLE", "LOCAL_RF", "SetJavaScriptEnabled", "robolectric", "isLight", "bg", "grid",
        "text", "label", "id", "name", "color", "rssi", "snr", "hops", "values", "series",
        // Names of radios, protocols, flavors and formats on the main screens.
        "iPhone / Web", "Walkie-Talkie PTT", "Ping GPS", "SOS", "ACK ✓", "BLE 0xCAFF MESH", "BLE 0xCAFF", "• BLE 0xCAFF",
        "• UDP HD", "• L2CAP", "8kHz HD UDP", "L2CAP (\${state.activeL2capChannelsCount})", "DSP: \${voiceClarityPreset.shortBadge}",
        "HOTSPOT: ", "E2EE", "E2EE • \${node.safetyFingerprint}", "BLE", "LoRa", "CoT", "Opus", "Internet", "Lite", "Full", "OK", "Bluetooth",
        "• HDG \${deviceHeadingDeg.toInt()}° \$cardinal \$altText • Z\${zoomLevel.toInt()}", "↑ \${deviceHeadingDeg.toInt()}° HDG",
        " • %.1fkm", "%.1fkm", "• \${it.toInt()}m ASL", "GPS: %.4f, %.4f", "HH:mm", "d MMM", "EEE", "\\\\p{Mn}+",
        // Compared by code or stored: transports, packet markers, states, channel names.
        "WEB PORTAL", "HYBRID", "INTERNET", "NTFY", "INBOX", "HOTSPOT", "WIFI", "WI-FI", "NAN", "MDNS", "LORA", "GATT", "L2CAP",
        "[[PM_IMAGE]]:", "[[PM_IMG]]:", "[[PM_VOICENOTE]]:", "[[PM_VOICEDROP]]:", "[[PM_AUDIO]]:", "[[PM_FILE]]:",
        "VOICE CALL", " (Self)", "READ", "NOT_SENT", "KEY EXCHANGE PENDING", "SECURE SESSION COULD NOT BE ESTABLISHED",
        "KEY EXCHANGE PENDING]", " | LEGACY_NO_FS]", " | PMDR2_NO_PREKEY]", "ALL", "BROADCAST", "ENC_TACNET",
        " (\${c.memberIds.size} nodes)", "#tactical", "#ops", "#medic", "LINKED", "HOSTING", "TAKEN", "CONFIRMED",
        "USERNAME ON HOLD", "DEVICE MIGRATION COMPLETE", "USERNAME RESERVED!", "USERNAME ALREADY TAKEN", "USERNAME CONFIRMED!",
        // Quick replies are sent to others in the sender's language.
        "Όλα καλά", "Έρχομαι", "Ελήφθη", "Αναμονή", "All OK", "On my way", "Copy", "Standby",
        // Chip labels and the English half of pairs that are passed to AppStrings.tr later.
        "All", "Όλα", "Unread", "Μη αναγνωσμένα", "In reach", "Σε εμβέλεια", "Groups", "Ομάδες",
        // Annotations, file and folder names, preview-only helpers and their sample data.
        "UnusedBoxWithConstraintsScope", "UNUSED_PARAMETER", "Destructure", "DEPRECATION", "image/*", "SelfTrack", "exports",
        "Alpha", "Everyone", "Maria (0x1111)", "Maria", "See you at the north gate", "ID ", "GRP-1234", "Hiking weekend",
        "0xA1B2", "0xC3D4", "0xE5F6", "00112233AABBCCDD",
        "Unknown", "Contact verification: \$label. Tap to compare Safety Number.", "ok", "OK / Safe", "STATUS: OK / Safe at current position.", "moving", "Moving", "STATUS: On the move to next checkpoint.",
        "hold", "Hold Position", "STATUS: Holding current position.", "assist", "Need Assist", "STATUS: Non-urgent assistance requested."
    )

    /** Templates whose own words are only names, units and numbers. */
    private val technicalWords = setOf(
        "dBm", "dB", "km", "hPa", "SNR", "RSSI", "TX", "RX", "UDP", "TCP", "DTN", "SSL", "HTTPS", "HTTP", "SHA",
        "SSID", "WS", "WEB", "PSM", "Android", "API", "PulseMesh", "MB", "FOSS", "GPL", "GNU", "Konstantinos", "Kourtis"
    )

    private class Literal(val body: String, val start: Int)

    /** All string literals of a Kotlin source, also those nested in `${}` templates; comments are skipped. */
    private fun literals(src: String): List<Literal> {
        val out = ArrayList<Literal>()
        fun code(from: Int, closing: Boolean): Int {
            var i = from
            var depth = 0
            while (i < src.length) {
                val c = src[i]
                when {
                    src.startsWith("//", i) -> i = src.indexOf('\n', i).let { if (it < 0) src.length else it }
                    src.startsWith("/*", i) -> i = src.indexOf("*/", i) + 2
                    c == '\'' -> i = src.indexOf('\'', i + if (src[i + 1] == '\\') 3 else 2) + 1
                    src.startsWith("\"\"\"", i) -> i = src.indexOf("\"\"\"", i + 3) + 3 // embedded HTML
                    c == '"' -> {
                        var j = i + 1
                        while (src[j] != '"') {
                            j = when {
                                src[j] == '\\' -> j + 2
                                src.startsWith("\${", j) -> code(j + 2, true)
                                else -> j + 1
                            }
                        }
                        out.add(Literal(src.substring(i + 1, j), i))
                        i = j + 1
                    }
                    c == '}' && closing && depth == 0 -> return i + 1
                    else -> {
                        if (c == '{') depth++ else if (c == '}') depth--
                        i++
                    }
                }
            }
            return i
        }
        code(0, false)
        return out
    }

    /** The end of the bracket opened just before [from], ignoring brackets inside strings. */
    private fun closingOf(src: String, from: Int, open: Char, close: Char, strings: Map<Int, Int>): Int {
        var i = from
        var depth = 1
        while (depth > 0 && i < src.length) {
            strings[i]?.let { i = it; continue }
            if (src[i] == open) depth++ else if (src[i] == close) depth--
            i++
        }
        return i
    }

    private fun hardCoded(file: File): List<String> {
        val src = file.readText()
        val all = literals(src)
        val strings = all.associate { it.start to it.start + it.body.length + 2 }
        val skipped = ArrayList<IntRange>()
        Regex("(AppStrings\\.(tr|option)|\\btr)\\(").findAll(src).forEach {
            skipped.add(it.range.first until closingOf(src, it.range.last + 1, '(', ')', strings))
        }
        // @Preview functions hold made-up sample data that only the IDE shows.
        Regex("@[\\w.]*Preview\\(").findAll(src).forEach {
            val fn = src.indexOf("fun ", it.range.last)
            val body = src.indexOf('{', fn)
            skipped.add(it.range.first until closingOf(src, body + 1, '{', '}', strings))
        }
        val notVisible = Regex("(testTag\\(|contains\\(|equals\\(|startsWith\\(|[=!]=\\s*|getSystemService\\(|Intent\\(|ComponentName\\(|SettingsLaneSpec\\(|mutableStateOf\\()$")
        return all.filter { literal ->
            val body = literal.body
            val words = body.replace(Regex("\\$\\{(?:[^{}]|\\{[^}]*})*}|\\$\\w+|\\\\."), " ")
            val before = src.substring(maxOf(0, literal.start - 40), literal.start)
            skipped.none { literal.start in it } &&
                Regex("\\p{L}{2}").containsMatchIn(words) &&
                !notVisible.containsMatchIn(before) &&
                body !in sameInBoth &&
                // identifiers, tags, file names, MIME types, URLs
                !Regex("[a-z0-9]+([_.\\-/][a-zA-Z0-9]*|\\$\\{[^}]*}|\\$\\w+)+").matches(body) &&
                !Regex("(https?://|pulsemesh://|pulsemesh-|&\\w+=|#[0-9A-F]{6}$|if \\(window|com\\.|\\$\\{[^\"]*}/).*").containsMatchIn(body) &&
                body !in setOf("el", "en", "lite", "full", "PMRK-", "Alpha-01", "alpha01") &&
                // Search keywords: English and Greek words in one string.
                !(Regex("[a-z0-9 α-ωάέήίόύώϊϋ]+").matches(body) && body.any { it in 'α'..'ω' } && body.any { it in 'a'..'z' }) &&
                !Regex("\\p{L}{2,}").findAll(words).all { it.value in technicalWords }
        }.map { "${file.name}:${src.substring(0, it.start).count { c -> c == '\n' } + 1} \"${it.body}\"" }
    }

    @Test
    fun `screens have no text outside AppStrings`() {
        val found = inScope().flatMap(::hardCoded)
        assertTrue("Hard-coded texts:\n" + found.joinToString("\n"), found.isEmpty())
    }

    @Test
    fun `username popup titles have Greek`() {
        listOf("", "USERNAME ON HOLD", "DEVICE MIGRATION COMPLETE", "USERNAME RESERVED!", "USERNAME ALREADY TAKEN", "USERNAME CONFIRMED!")
            .forEach { assertNotEquals(usernamePopupTitleText("en", it), usernamePopupTitleText("el", it)) }
    }

    @Test
    fun `option labels and the connection check have Greek`() {
        val labels = BatteryPowerProfile.entries.flatMap { listOfNotNull(it.label.takeIf { l -> l != "Turbo" }, it.description) } +
            AppLockTimeout.entries.map { it.label } + ThemeBrightness.entries.map { it.displayName } +
            LocationShareMode.entries.map { it.label } + ThemePreset.entries.map { it.subtitle }
        labels.forEach {
            assertNotEquals(it, AppStrings.option("el", it))
            assertEquals(it, AppStrings.option("en", it))
        }
        val snapshot = ConnectionDoctorSnapshot(blacklistedMacs = 1)
        ConnectionChecklist.build(snapshot, "el").zip(ConnectionChecklist.build(snapshot)).forEach { (el, en) ->
            assertEquals(en.status, el.status)
            if (en.label != "Wi-Fi Aware") assertNotEquals(en.label, el.label)
            if (en.hint.isNotBlank()) assertNotEquals(en.hint, el.hint)
        }
    }
}
