// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.theme.raised
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.BuildConfig
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.em
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.ui.components.SosButton
import com.kostadinosk.pulsemesh.ui.theme.AvatarColors
import com.kostadinosk.pulsemesh.ui.theme.SettingsStyle
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sensors
import com.kostadinosk.pulsemesh.ui.components.LetterAvatar
import com.kostadinosk.pulsemesh.ui.components.PanelGap
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.components.RoundButton
import com.kostadinosk.pulsemesh.ui.components.ScreenHeader

enum class SettingsDestination(
    val keywords: String,
    val icon: ImageVector
) {
    PROFILE("profile callsign username qr nfc identity προφίλ διακριτικό όνομα ταυτότητα", Icons.Outlined.Badge),
    SECURITY("e2ee encryption safety number key pin lock duress location privacy κρυπτογράφηση αριθμός ασφαλείας κλειδί κλείδωμα εξαναγκασμός θέση ιδιωτικότητα", Icons.Outlined.Lock),
    RADIOS("ble wifi hotspot lora meshtastic meshcore cot battery expedition power ραδιόφωνο μπαταρία ενέργεια αποστολή", Icons.Outlined.Sensors),
    SAFETY("sos emergency ice medical dead man geofence barometer weather checkin έκτακτη ανάγκη ιατρικά βαρόμετρο καιρός", Icons.Outlined.GppMaybe),
    APPEARANCE("theme preset dark light aero tactical messenger language greek english θέμα σκούρο φωτεινό γλώσσα ελληνικά αγγλικά", Icons.Outlined.Contrast),
    RADIO_LAB("ble sniffer rssi chart link cost hardware codename battery bypass root ανιχνευτής διάγραμμα υλικό μπαταρία", Icons.Outlined.Science),
    UPDATES_DATA("update apk sha256 backup pmbackup export import archive ενημέρωση αντίγραφο εξαγωγή εισαγωγή", Icons.Outlined.FileDownload);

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
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RoundButton(
                    Icons.AutoMirrored.Filled.ArrowBack, AppStrings.tr(lang, "Back", "Πίσω"), { onNavigate(null) },
                    Modifier.testTag("settings_subscreen_back_btn")
                )
                Text(
                    text = activeDestination.title(lang),
                    color = look.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 21.sp,
                    lineHeight = 1.2.em,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
                if (onOpenSos != null) SosButton(state = state, onOpenSosDrawer = onOpenSos)
            }
            subScreenContent(activeDestination)
        }
    } else {
        var searchQuery by remember { mutableStateOf("") }
        val ctx = LocalContext.current
        val prefs = remember(ctx) { runCatching { DevicePreferences(ctx) }.getOrNull() }
        var advancedMode by remember { mutableStateOf(prefs?.advancedUiMode ?: false) }
        val q = searchQuery.trim().lowercase()
        // The radio lab shows with Advanced mode, or when searched for.
        val filtered = SettingsDestination.entries.filter { dest ->
            if (q.isBlank()) {
                false
            } else {
                listOf("en", "el").any { dest.title(it).lowercase().contains(q) || dest.description(it).lowercase().contains(q) } ||
                    dest.keywords.contains(q)
            }
        }

        Column(modifier = screen.testTag("modular_settings_home")) {
            ScreenHeader(AppStrings.tr(lang, "Settings", "Ρυθμίσεις"), state, onOpenSos)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = LocalBarInset.current)
                    .padding(vertical = 2.dp)
            ) {
                SearchField(lang, searchQuery) { searchQuery = it }

                if (q.isBlank()) {
                    ProfileCard(state, onNavigate, onOpenConnectHub)
                    SettingsGroup(lineStart = 59.dp) {
                        CategoryRow(SettingsDestination.RADIOS, state, onNavigate)
                        CategoryRow(SettingsDestination.SECURITY, state, onNavigate)
                        CategoryRow(SettingsDestination.SAFETY, state, onNavigate)
                    }
                    SettingsGroup(
                        lineStart = 59.dp,
                        note = AppStrings.tr(lang, "Advanced mode shows the radio lab and diagnostics.", "Η προχωρημένη λειτουργία εμφανίζει το εργαστήριο και τα διαγνωστικά.")
                    ) {
                        CategoryRow(SettingsDestination.APPEARANCE, state, onNavigate)
                        CategoryRow(SettingsDestination.UPDATES_DATA, state, onNavigate)
                        SettingsSwitchRow(
                            title = AppStrings.tr(lang, "Advanced mode", "Προχωρημένη λειτουργία"),
                            icon = Icons.Outlined.Build,
                            checked = advancedMode,
                            onToggle = {
                                advancedMode = !advancedMode
                                prefs?.advancedUiMode = advancedMode
                            },
                            modifier = Modifier.testTag("settings_advanced_mode_switch")
                        )
                        if (advancedMode) CategoryRow(SettingsDestination.RADIO_LAB, state, onNavigate)
                    }
                    PrivacySummary(state)
                } else if (filtered.isNotEmpty()) {
                    SettingsGroup(lineStart = 59.dp) {
                        filtered.forEach { CategoryRow(it, state, onNavigate, showDescription = true) }
                    }
                } else {
                    SettingsNote(AppStrings.tr(lang, "No setting matches.", "Καμία ρύθμιση δεν ταιριάζει."))
                }

                Text(
                    text = AppStrings.tr(
                        lang,
                        "PulseMesh v${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR_TIER}), free software, GPL-3.0",
                        "PulseMesh v${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR_TIER}), ελεύθερο λογισμικό, GPL-3.0"
                    ),
                    color = look.muted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)
                )
            }
        }
    }
}

/** Where things stand, in plain words. A tap says what it means and where to change it. */
@Composable
private fun PrivacySummary(state: MeshUiState) {
    val lang = state.appLanguage
    var open by remember { mutableStateOf(false) }
    val location = when (state.locationShareMode) {
        LocationShareMode.OFF -> AppStrings.tr(lang, "Location not shared.", "Η θέση δεν κοινοποιείται.")
        LocationShareMode.COARSE -> AppStrings.tr(lang, "Approximate location shared.", "Κοινοποιείται η θέση κατά προσέγγιση.")
        LocationShareMode.EXACT -> AppStrings.tr(lang, "Exact location shared.", "Κοινοποιείται η ακριβής θέση.")
    }
    val internet = when {
        state.hybridAutoOffGrid -> AppStrings.tr(lang, "No internet right now.", "Δεν υπάρχει internet τώρα.")
        !state.isInternetEnabled -> AppStrings.tr(lang, "Internet relay off.", "Ο αναμεταδότης internet είναι κλειστός.")
        state.usernameRelayUrl.isBlank() -> AppStrings.tr(lang, "Internet relay not set up.", "Ο αναμεταδότης internet δεν έχει ρυθμιστεί.")
        else -> AppStrings.tr(lang, "Internet relay on.", "Ο αναμεταδότης internet είναι ανοιχτός.")
    }
    Text(
        text = "$location $internet",
        color = chatLook().muted,
        fontSize = 13.sp,
        lineHeight = 1.4.em,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { open = true }
            .heightIn(min = 48.dp)
            .padding(horizontal = 32.dp, vertical = 12.dp)
            .testTag("privacy_indicator_pill")
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(AppStrings.tr(lang, "Privacy", "Απόρρητο")) },
            text = {
                Text(
                    "$location $internet\n\n" + AppStrings.tr(
                        lang,
                        "Location sharing is under Security and privacy. The internet relay is under Connections and battery, Advanced radios.",
                        "Η κοινοποίηση θέσης είναι στο Ασφάλεια και απόρρητο. Ο αναμεταδότης internet είναι στο Συνδέσεις και μπαταρία, Προηγμένα ραδιόφωνα."
                    )
                )
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(AppStrings.tr(lang, "Close", "Κλείσιμο")) } }
        )
    }
}

@Composable
private fun SearchField(lang: String, query: String, onChange: (String) -> Unit) {
    val look = chatLook()
    val hint = AppStrings.tr(lang, "Search settings", "Αναζήτηση ρυθμίσεων")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap)
            .raised(look, look.barShape)
            .heightIn(min = 48.dp)
            .padding(start = 15.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = look.muted, modifier = Modifier.size(20.dp))
        BasicTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(color = look.ink, fontSize = 15.5.sp),
            cursorBrush = SolidColor(look.accent),
            modifier = Modifier.weight(1f).padding(vertical = 12.dp).testTag("settings_home_search_input"),
            decorationBox = { field ->
                Box {
                    if (query.isEmpty()) Text(hint, color = look.muted, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            }
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onChange("") }) {
                Icon(Icons.Default.Close, contentDescription = AppStrings.tr(lang, "Clear", "Διαγραφή"), tint = look.muted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Who you are here, with the QR code to share it. */
@Composable
private fun ProfileCard(state: MeshUiState, onNavigate: (SettingsDestination?) -> Unit, onOpenConnectHub: (() -> Unit)?) {
    val look = chatLook()
    val lang = state.appLanguage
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
    SettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_profile_card")
                .clickable(role = Role.Button) { onNavigate(SettingsDestination.PROFILE) }
                .heightIn(min = 104.dp)
                .padding(start = 17.dp, end = 13.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(15.dp)
        ) {
            LetterAvatar(name, AvatarColors[5], 70.dp)
            Column(Modifier.weight(1f)) {
                Text(name, color = look.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                if (handle != null) Text(handle, color = look.muted, fontSize = 15.sp, modifier = Modifier.padding(top = 3.dp))
            }
            if (onOpenConnectHub != null) {
                RoundButton(
                    Icons.Default.QrCode2, AppStrings.tr(lang, "Connect and share", "Σύνδεση και κοινοποίηση"), onOpenConnectHub,
                    Modifier.testTag("settings_menu_connect"), tint = look.accent
                )
            }
        }
    }
}

@Composable
private fun CategoryRow(dest: SettingsDestination, state: MeshUiState, onNavigate: (SettingsDestination?) -> Unit, showDescription: Boolean = false) {
    val lang = state.appLanguage
    val update = state.availableUpdate
    // Only what the app knows is shown on the right.
    val value = when (dest) {
        SettingsDestination.RADIOS -> if (state.isInternetEnabled) AppStrings.tr(lang, "Internet on", "Internet ενεργό") else null
        SettingsDestination.APPEARANCE -> when (state.themePreset) {
            ThemePreset.LIQUID_GLASS -> "Glass"
            ThemePreset.PRACTICAL_TACTICAL -> "Tactical"
            ThemePreset.CLEAN_MESSENGER -> "Clean"
            ThemePreset.FIELD_OPS_HUD -> "Field Ops"
            ThemePreset.FRUTIGER_AERO -> "Aero"
        }
        SettingsDestination.UPDATES_DATA ->
            if (update != null) AppStrings.tr(lang, "New: ${update.latestVersion}", "Νέα: ${update.latestVersion}") else BuildConfig.VERSION_NAME
        else -> null
    }
    SettingsRow(
        title = dest.title(lang),
        subtitle = if (showDescription) dest.description(lang) else null,
        icon = dest.icon,
        value = value,
        valueColor = if (dest == SettingsDestination.UPDATES_DATA && update != null) chatLook().accent else chatLook().muted,
        chevron = true,
        onClick = { onNavigate(dest) },
        modifier = Modifier.testTag("settings_row_${dest.name.lowercase()}")
    )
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
