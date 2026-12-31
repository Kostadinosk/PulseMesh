// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.ui.theme.sheen
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.BuildConfig
import com.kostadinosk.pulsemesh.ui.components.PrivacyIndicatorPill
import com.kostadinosk.pulsemesh.ui.components.SosButton
import com.kostadinosk.pulsemesh.ui.theme.AvatarColors
import com.kostadinosk.pulsemesh.ui.theme.EveryoneAvatarColor
import com.kostadinosk.pulsemesh.ui.theme.SettingsAdvancedColor
import com.kostadinosk.pulsemesh.ui.theme.SettingsSafetyColor
import com.kostadinosk.pulsemesh.ui.theme.SettingsStyle
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

enum class SettingsDestination(
    val keywords: String,
    val icon: ImageVector
) {
    PROFILE("profile callsign username qr nfc identity προφίλ διακριτικό όνομα ταυτότητα", Icons.Default.Badge),
    SECURITY("e2ee encryption safety number key pin lock duress location privacy κρυπτογράφηση αριθμός ασφαλείας κλειδί κλείδωμα εξαναγκασμός θέση ιδιωτικότητα", Icons.Default.Security),
    RADIOS("ble wifi hotspot lora meshtastic meshcore cot battery expedition power ραδιόφωνο μπαταρία ενέργεια αποστολή", Icons.Default.Radio),
    SAFETY("sos emergency ice medical dead man geofence barometer weather checkin έκτακτη ανάγκη ιατρικά βαρόμετρο καιρός", Icons.Default.HealthAndSafety),
    APPEARANCE("theme preset dark light aero tactical messenger language greek english θέμα σκούρο φωτεινό γλώσσα ελληνικά αγγλικά", Icons.Default.Palette),
    RADIO_LAB("ble sniffer rssi chart link cost hardware codename battery bypass root ανιχνευτής διάγραμμα υλικό μπαταρία", Icons.Default.Science),
    UPDATES_DATA("update apk sha256 backup pmbackup export import archive ενημέρωση αντίγραφο εξαγωγή εισαγωγή", Icons.Default.SystemUpdate);

    fun title(lang: String): String = when (this) {
        PROFILE -> AppStrings.tr(lang, "Profile", "Προφίλ")
        RADIOS -> AppStrings.tr(lang, "Connections and battery", "Συνδέσεις και μπαταρία")
        SECURITY -> AppStrings.tr(lang, "Security and privacy", "Ασφάλεια και απόρρητο")
        SAFETY -> AppStrings.tr(lang, "Safety and SOS", "Προστασία και SOS")
        APPEARANCE -> AppStrings.tr(lang, "Appearance and language", "Εμφάνιση και γλώσσα")
        RADIO_LAB -> AppStrings.tr(lang, "Radio lab and diagnostics", "Εργαστήριο και διαγνωστικά")
        UPDATES_DATA -> AppStrings.tr(lang, "Updates and backup", "Ενημερώσεις και αντίγραφα")
    }

    fun description(lang: String): String = when (this) {
        PROFILE -> AppStrings.tr(lang, "Your name, @username and QR code", "Το όνομά σας, το @username και ο κωδικός QR")
        RADIOS -> AppStrings.tr(lang, "Bluetooth, Wi-Fi, internet", "Bluetooth, Wi-Fi, internet")
        SECURITY -> AppStrings.tr(lang, "App lock, keys, location sharing", "Κλείδωμα εφαρμογής, κλειδιά, κοινοποίηση θέσης")
        SAFETY -> AppStrings.tr(lang, "SOS kit, emergency card, check-ins", "Κιτ SOS, κάρτα έκτακτης ανάγκης, check-in")
        APPEARANCE -> AppStrings.tr(lang, "Style, dark mode, Greek", "Στυλ, σκούρο θέμα, Ελληνικά")
        RADIO_LAB -> AppStrings.tr(lang, "Radio tests and hardware report", "Δοκιμές ραδιοζεύξης και αναφορά υλικού")
        UPDATES_DATA -> AppStrings.tr(lang, "New versions, encrypted backup", "Νέες εκδόσεις, κρυπτογραφημένο αντίγραφο")
    }
}

/**
 * The Settings tab: title bar with SOS, search, the profile card and the categories as one list,
 * in the colours of the chosen app style. A category opens in place, in the same colours.
 */
@Composable
fun ModularSettingsHub(
    state: MeshUiState,
    activeDestination: SettingsDestination?,
    onNavigate: (SettingsDestination?) -> Unit,
    subScreenContent: @Composable (SettingsDestination) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSos: (() -> Unit)? = null,
    onOpenConnectHub: (() -> Unit)? = null,
    /** False where the caller already draws the background behind the bars. */
    drawBackground: Boolean = true
) = SettingsStyle {
    val look = chatLook()
    val lang = state.appLanguage
    val screen = modifier
        .fillMaxSize()
        .then(if (drawBackground) Modifier.chatBackground(look) else Modifier)
    val sos: @Composable () -> Unit = {
        if (onOpenSos != null) SosButton(state = state, onOpenSosDrawer = onOpenSos)
    }

    if (activeDestination != null) {
        Column(modifier = screen.testTag("settings_subscreen_${activeDestination.name.lowercase()}")) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onNavigate(null) },
                    modifier = Modifier.testTag("settings_subscreen_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = AppStrings.tr(lang, "Back", "Πίσω"),
                        tint = look.ink
                    )
                }
                Text(
                    text = activeDestination.title(lang),
                    color = look.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                )
                sos()
            }
            subScreenContent(activeDestination)
        }
    } else {
        var searchQuery by remember { mutableStateOf("") }
        var menuOpen by remember { mutableStateOf(false) }
        val ctx = LocalContext.current
        val prefs = remember(ctx) { runCatching { DevicePreferences(ctx) }.getOrNull() }
        var advancedMode by remember { mutableStateOf(prefs?.advancedUiMode ?: false) }
        val q = searchQuery.trim().lowercase()
        // The radio lab shows with Advanced mode, or when searched for.
        val filtered = SettingsDestination.entries.filter { dest ->
            if (q.isBlank()) {
                dest != SettingsDestination.RADIO_LAB
            } else {
                listOf("en", "el").any { dest.title(it).lowercase().contains(q) || dest.description(it).lowercase().contains(q) } ||
                    dest.keywords.contains(q)
            }
        }

        Column(modifier = screen.testTag("modular_settings_home")) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = AppStrings.tr(lang, "Settings", "Ρυθμίσεις"),
                    color = look.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (onOpenConnectHub != null) {
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("settings_menu_btn")) {
                            Icon(Icons.Default.MoreVert, contentDescription = AppStrings.tr(lang, "More options", "Περισσότερες επιλογές"), tint = look.ink)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(AppStrings.tr(lang, "Connect & Share", "Σύνδεση & Κοινοποίηση")) },
                                leadingIcon = { Icon(Icons.Default.QrCode2, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onOpenConnectHub()
                                },
                                modifier = Modifier.testTag("settings_menu_connect")
                            )
                        }
                    }
                }
                sos()
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                shape = look.shape,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = look.muted, modifier = Modifier.size(20.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = AppStrings.tr(lang, "Clear", "Διαγραφή"), tint = look.muted, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                placeholder = {
                    Text(AppStrings.tr(lang, "Search settings", "Αναζήτηση ρυθμίσεων"), color = look.muted, fontSize = 15.sp, maxLines = 1)
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedBorderColor = look.accent, unfocusedBorderColor = look.line
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .raised(look, border = null)
                    .testTag("settings_home_search_input")
            )
            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = LocalBarInset.current)
                    .padding(vertical = 4.dp)
            ) {
                if (q.isBlank()) {
                    val username = state.claimedUsername.trim().removePrefix("@")
                    val callsign = state.operatorCallsign.trim()
                    // A callsign that only repeats the @username is shown once.
                    val repeats = callsign.isBlank() || callsign == username || callsign.equals("@$username", ignoreCase = true)
                    val name = when {
                        username.isBlank() -> callsign.ifBlank { "PulseMesh" }
                        repeats -> "@$username"
                        else -> callsign
                    }
                    val handle = when {
                        username.isBlank() -> AppStrings.tr(lang, "No @username yet", "Χωρίς @username ακόμη")
                        repeats -> null
                        else -> "@$username"
                    }
                    SettingsListRow(
                        title = name,
                        subtitle = handle,
                        modifier = Modifier.testTag("settings_profile_card"),
                        onClick = { onNavigate(SettingsDestination.PROFILE) },
                        leading = {
                            Box(Modifier.size(48.dp).sheen(look, look.avatarShape).clip(look.avatarShape).background(AvatarColors[1]), contentAlignment = Alignment.Center) {
                                Text(
                                    name.removePrefix("@").take(1).uppercase(),
                                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp
                                )
                            }
                        },
                        trailing = { Chevron() }
                    )
                }

                filtered.forEach { dest -> CategoryRow(dest, state, onNavigate) }

                if (q.isBlank()) {
                    SettingsListRow(
                        title = AppStrings.tr(lang, "Advanced mode", "Προχωρημένη λειτουργία"),
                        subtitle = AppStrings.tr(lang, "Radio lab, LoRa and diagnostics", "Εργαστήριο, LoRa και διαγνωστικά"),
                        onClick = null,
                        leading = { IconTile(Icons.Default.Tune, SettingsAdvancedColor) },
                        trailing = {
                            Switch(
                                checked = advancedMode,
                                onCheckedChange = {
                                    advancedMode = it
                                    prefs?.advancedUiMode = it
                                },
                                modifier = Modifier.testTag("settings_advanced_mode_switch")
                            )
                        }
                    )
                    if (advancedMode) CategoryRow(SettingsDestination.RADIO_LAB, state, onNavigate)

                    PrivacyIndicatorPill(
                        locationShareMode = state.locationShareMode,
                        isInternetRelayActive = state.isInternetEnabled,
                        activeLinkLabel = if (state.isInternetEnabled) AppStrings.tr(lang, "Hybrid", "Υβριδικό") else AppStrings.tr(lang, "Off-Grid Mesh", "Mesh εκτός δικτύου"),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        lang = lang
                    )
                }

                Text(
                    text = "PulseMesh v${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR_TIER.uppercase()}) • 100% FOSS GPL-3.0",
                    color = look.muted,
                    fontFamily = look.metaFont,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun CategoryRow(dest: SettingsDestination, state: MeshUiState, onNavigate: (SettingsDestination?) -> Unit) {
    val lang = state.appLanguage
    val update = state.availableUpdate
    val color = when (dest) {
        SettingsDestination.PROFILE -> EveryoneAvatarColor
        SettingsDestination.SECURITY -> AvatarColors[1]
        SettingsDestination.RADIOS -> AvatarColors[0]
        SettingsDestination.SAFETY -> SettingsSafetyColor
        SettingsDestination.APPEARANCE -> AvatarColors[2]
        SettingsDestination.UPDATES_DATA -> AvatarColors[3]
        SettingsDestination.RADIO_LAB -> SettingsAdvancedColor
    }
    SettingsListRow(
        title = dest.title(lang),
        subtitle = if (dest == SettingsDestination.UPDATES_DATA && update != null) {
            AppStrings.tr(lang, "Update v${update.latestVersion} available!", "Διαθέσιμη ενημέρωση v${update.latestVersion}!")
        } else {
            dest.description(lang)
        },
        modifier = Modifier.testTag("settings_row_${dest.name.lowercase()}"),
        onClick = { onNavigate(dest) },
        leading = { IconTile(dest.icon, color) },
        trailing = { Chevron() }
    )
}

@Composable
private fun IconTile(icon: ImageVector, color: Color) {
    val look = chatLook()
    Box(Modifier.size(42.dp).sheen(look, look.avatarShape).clip(look.avatarShape).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun Chevron() {
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = chatLook().muted)
}

/** One line of the list, drawn like a row of the chat list. */
@Composable
private fun SettingsListRow(
    title: String,
    subtitle: String?,
    onClick: (() -> Unit)?,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val look = chatLook()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .raised(look)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 60.dp)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { leading() }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            if (subtitle != null) Text(subtitle, color = look.muted, fontFamily = look.metaFont, fontSize = 13.sp)
        }
        trailing()
    }
}

@Composable
private fun PreviewHub(lang: String, brightness: ThemeBrightness) {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = brightness) {
        ModularSettingsHub(
            state = MeshUiState(operatorCallsign = "Alpha-01", claimedUsername = "alpha01", appLanguage = lang),
            activeDestination = null,
            onNavigate = {},
            subScreenContent = {},
            onOpenSos = {},
            onOpenConnectHub = {}
        )
    }
}

@Preview(name = "Settings, English", showBackground = true)
@Composable
fun PreviewModularSettingsHome() = PreviewHub("en", ThemeBrightness.DARK)

@Preview(name = "Settings, Greek", showBackground = true)
@Composable
fun PreviewModularSettingsHomeGreek() = PreviewHub("el", ThemeBrightness.LIGHT)
