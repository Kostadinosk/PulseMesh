// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.BuildConfig
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

enum class SettingsDestination(
    val keywords: String,
    val icon: ImageVector
) {
    PROFILE("profile callsign username qr nfc identity προφίλ διακριτικό όνομα ταυτότητα", Icons.Default.Badge),
    RADIOS("ble wifi hotspot lora meshtastic meshcore cot battery expedition power ραδιόφωνο μπαταρία ενέργεια αποστολή", Icons.Default.Radio),
    SECURITY("e2ee encryption safety number key pin lock decoy duress location privacy κρυπτογράφηση αριθμός ασφαλείας κλειδί κλείδωμα δόλωμα εξαναγκασμός θέση ιδιωτικότητα", Icons.Default.Security),
    SAFETY("sos emergency ice medical dead man geofence barometer weather checkin έκτακτη ανάγκη ιατρικά βαρόμετρο καιρός", Icons.Default.HealthAndSafety),
    APPEARANCE("theme preset dark light aero tactical messenger language greek english θέμα σκούρο φωτεινό γλώσσα ελληνικά αγγλικά", Icons.Default.Palette),
    RADIO_LAB("ble sniffer rssi chart link cost hardware codename battery bypass root ανιχνευτής διάγραμμα υλικό μπαταρία", Icons.Default.Science),
    UPDATES_DATA("update apk sha256 backup pmbackup export import archive ενημέρωση αντίγραφο εξαγωγή εισαγωγή", Icons.Default.SystemUpdate);

    fun title(lang: String): String = when (this) {
        PROFILE -> AppStrings.tr(lang, "Profile & @username", "Προφίλ & @username")
        RADIOS -> AppStrings.tr(lang, "Radios & Power Profiles", "Ράδιο & Ενέργεια")
        SECURITY -> AppStrings.tr(lang, "Security & Privacy", "Ασφάλεια & Ιδιωτικότητα")
        SAFETY -> AppStrings.tr(lang, "Safety, SOS & Weather", "Ασφάλεια Πεδίου & SOS")
        APPEARANCE -> AppStrings.tr(lang, "Appearance & Language", "Εμφάνιση & Γλώσσα")
        RADIO_LAB -> AppStrings.tr(lang, "Radio Lab & Diagnostics", "Εργαστήριο & Διαγνωστικά")
        UPDATES_DATA -> AppStrings.tr(lang, "Updates & Encrypted Backup", "Ενημερώσεις & Αντίγραφα")
    }
}

/**
 * PulseMesh v2.0 Grouped Settings Home with Live Search + Push-In Sub-Screen Shell.
 */
@Composable
fun ModularSettingsHub(
    state: MeshUiState,
    activeDestination: SettingsDestination?,
    onNavigate: (SettingsDestination?) -> Unit,
    subScreenContent: @Composable (SettingsDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val lang = state.appLanguage

    if (activeDestination != null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .testTag("settings_subscreen_${activeDestination.name.lowercase()}")
        ) {
            Surface(
                color = p.surface,
                border = BorderStroke(tokens.borderWidth, p.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { onNavigate(null) },
                        modifier = Modifier.testTag("settings_subscreen_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = AppStrings.tr(lang, "Back", "Πίσω"),
                            tint = p.textPrimary
                        )
                    }
                    Text(
                        text = activeDestination.title(lang),
                        color = p.textPrimary,
                        fontFamily = tokens.labelFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }
            subScreenContent(activeDestination)
        }
        return
    }

    var searchQuery by remember { mutableStateOf("") }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(ctx) { runCatching { com.kostadinosk.pulsemesh.util.DevicePreferences(ctx) }.getOrNull() }
    var advancedMode by remember { mutableStateOf(prefs?.advancedUiMode ?: false) }
    val filtered = remember(searchQuery, advancedMode) {
        val q = searchQuery.trim().lowercase()
        val baseList = if (advancedMode || q.isNotBlank()) {
            SettingsDestination.entries
        } else {
            SettingsDestination.entries.filterNot {
                it == SettingsDestination.RADIOS || it == SettingsDestination.RADIO_LAB
            }
        }
        if (q.isBlank()) baseList
        else baseList.filter {
            it.title("en").lowercase().contains(q) ||
                it.title("el").lowercase().contains(q) ||
                it.keywords.contains(q)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("modular_settings_home"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Profile summary banner (deduplicate callsign when it matches @username)
        val rawCallsign = state.operatorCallsign.trim()
        val rawUsername = state.claimedUsername.trim().removePrefix("@")
        val identityTitle = when {
            rawUsername.isBlank() -> rawCallsign.ifBlank { "PulseMesh" }
            rawCallsign.isBlank() || rawCallsign.removePrefix("@").equals(rawUsername, ignoreCase = true) -> "@$rawUsername"
            else -> "$rawCallsign (@$rawUsername)"
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard(accentBorder = tokens.accentPrimary.copy(alpha = 0.45f))
                .clickable { onNavigate(SettingsDestination.PROFILE) }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = identityTitle,
                    color = p.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1
                )
                Text(
                    text = "${state.localNodeId} • ${state.themePreset.displayName} • ${AppStrings.option(lang, state.batteryPowerProfile.label)}",
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = p.textSecondary)
        }

        // Instant Search Bar (single-line hint, never wraps to two lines)
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            shape = tokens.pillShape,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (searchQuery.isNotBlank()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = AppStrings.tr(lang, "Clear", "Διαγραφή"), tint = p.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            },
            placeholder = {
                Text(
                    AppStrings.tr(lang, "Search settings...", "Αναζήτηση ρυθμίσεων..."),
                    fontSize = 13.sp,
                    maxLines = 1
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_home_search_input")
        )

        // Persistent Privacy Indicator + Simple / Advanced Mode Toggle (Task 6)
        com.kostadinosk.pulsemesh.ui.components.PrivacyIndicatorPill(
            locationShareMode = state.locationShareMode,
            isInternetRelayActive = state.isInternetEnabled,
            activeLinkLabel = if (state.isInternetEnabled) AppStrings.tr(lang, "Hybrid", "Υβριδικό") else AppStrings.tr(lang, "Off-Grid Mesh", "Mesh εκτός δικτύου"),
            modifier = Modifier.fillMaxWidth(),
            lang = state.appLanguage
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (advancedMode) AppStrings.tr(lang, "Mode: Advanced", "Λειτουργία: προχωρημένη") else AppStrings.tr(lang, "Mode: Simple", "Λειτουργία: απλή"),
                    color = p.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                Text(
                    text = if (advancedMode) AppStrings.tr(lang, "Showing Radios, Radio Lab, DTN, LoRa & experimental transports", "Εμφανίζονται ραδιόφωνα, εργαστήριο, DTN, LoRa και πειραματικές μεταφορές") else AppStrings.tr(lang, "Focused everyday view; enable Advanced for Radio Lab & LoRa", "Εστιασμένη καθημερινή προβολή· ενεργοποιήστε την προχωρημένη για εργαστήριο και LoRa"),
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2
                )
            }
            androidx.compose.material3.Switch(
                checked = advancedMode,
                onCheckedChange = {
                    advancedMode = it
                    prefs?.advancedUiMode = it
                },
                modifier = Modifier.testTag("settings_advanced_mode_switch")
            )
        }

        // Grouped Destination Cards
        filtered.forEach { dest ->
            val subtitle = when (dest) {
                SettingsDestination.PROFILE -> if (state.claimedUsername.isNotBlank()) AppStrings.tr(lang, "@${state.claimedUsername} • QR & NFC", "@${state.claimedUsername} • QR & NFC") else AppStrings.tr(lang, "Callsign, optional @username & QR", "Διακριτικό, προαιρετικό @username και QR")
                SettingsDestination.RADIOS -> "${AppStrings.option(lang, state.batteryPowerProfile.label)} • ${if (state.loraBridgeState.isConnected) AppStrings.tr(lang, "LoRa ON", "LoRa ενεργό") else "BLE/Wi-Fi/LoRa"}"
                SettingsDestination.SECURITY -> AppStrings.tr(lang, "Double Ratchet E2EE • Safety Numbers • ${AppStrings.option(lang, state.locationShareMode.name)}", "Double Ratchet E2EE • Αριθμοί ασφαλείας • ${AppStrings.option(lang, state.locationShareMode.name)}")
                SettingsDestination.SAFETY -> AppStrings.tr(lang, "SOS Kit, ICE Card, Dead-Man & Geofence", "Κιτ SOS, κάρτα ICE, Dead-Man και Geofence")
                SettingsDestination.APPEARANCE -> "${state.themePreset.displayName} (${AppStrings.option(lang, state.themeBrightness.displayName)}) • ${lang.uppercase()}"
                SettingsDestination.RADIO_LAB -> state.hardwareReport?.resolvedMarketingName ?: AppStrings.tr(lang, "BLE Sniffer, RSSI & Hardware Matrix", "Ανιχνευτής BLE, RSSI και πίνακας υλικού")
                SettingsDestination.UPDATES_DATA -> if (state.availableUpdate != null) AppStrings.tr(lang, "Update v${state.availableUpdate.latestVersion} available!", "Διαθέσιμη ενημέρωση v${state.availableUpdate.latestVersion}!") else AppStrings.tr(lang, "Verified Updater & Encrypted .pmbackup", "Επαληθευμένη ενημέρωση και κρυπτογραφημένο .pmbackup")
            }
            val accent: Color = when (dest) {
                SettingsDestination.PROFILE -> tokens.accentPrimary
                SettingsDestination.RADIOS -> tokens.accentSecondary
                SettingsDestination.SECURITY -> tokens.statusOnline
                SettingsDestination.SAFETY -> tokens.statusDanger
                SettingsDestination.APPEARANCE -> tokens.accentSecondary
                SettingsDestination.RADIO_LAB -> tokens.statusWarning
                SettingsDestination.UPDATES_DATA -> tokens.accentPrimary
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pulseSurfaceCard()
                    .clickable { onNavigate(dest) }
                    .padding(horizontal = 16.dp, vertical = 13.dp)
                    .testTag("settings_row_${dest.name.lowercase()}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(dest.icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = dest.title(lang),
                        color = p.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = subtitle,
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 2
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = p.textMuted)
            }
        }

        Spacer(Modifier.size(6.dp))
        Text(
            text = "PulseMesh v${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR_TIER.uppercase()}) • 100% FOSS GPL-3.0",
            color = p.textMuted,
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

@Preview(name = "Modular Settings Home", showBackground = true)
@Composable
fun PreviewModularSettingsHome() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            ModularSettingsHub(
                state = MeshUiState(operatorCallsign = "Alpha-01", claimedUsername = "alpha01"),
                activeDestination = null,
                onNavigate = {},
                subScreenContent = {}
            )
        }
    }
}
