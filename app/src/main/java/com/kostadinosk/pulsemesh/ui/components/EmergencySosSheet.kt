// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.MedicalInformation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.service.EmergencyToolkitState
import com.kostadinosk.pulsemesh.service.SosLocation
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.danger
import com.kostadinosk.pulsemesh.ui.theme.hollow
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/** The whole screen for an emergency. [onOpenCard] opens the settings where the emergency card is filled in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmergencySosSheet(
    state: MeshUiState,
    toolkitState: EmergencyToolkitState,
    onDismiss: () -> Unit,
    onToggleSosBeacon: () -> Unit,
    onSendImSafeCheckIn: () -> Unit,
    onToggleTorchMorse: () -> Unit,
    onToggleSiren: () -> Unit,
    onEndPortalSos: () -> Unit = {},
    onOpenCard: (() -> Unit)? = null
) {
    val look = chatLook()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = look.base.last(),
        shape = look.sheetShape,
        dragHandle = null
    ) {
        EmergencySosSheetContent(
            state, toolkitState, onDismiss, onToggleSosBeacon, onSendImSafeCheckIn, onToggleTorchMorse, onToggleSiren, onEndPortalSos, onOpenCard
        )
    }
}

/** What an SOS would tell, or "Not set yet". */
private fun cardSummary(state: MeshUiState, lang: String): String = listOfNotNull(
    state.iceBloodType.trim().ifBlank { null },
    tr(lang, "1 contact", "1 επαφή").takeIf { state.iceEmergencyContact.isNotBlank() },
    tr(lang, "notes", "σημειώσεις").takeIf { state.iceAllergies.isNotBlank() || state.iceNotes.isNotBlank() }
).joinToString(", ").ifEmpty { tr(lang, "Not set yet", "Δεν έχει οριστεί") }

@Composable
fun EmergencySosSheetContent(
    state: MeshUiState,
    toolkitState: EmergencyToolkitState,
    onDismiss: () -> Unit,
    onToggleSosBeacon: () -> Unit,
    onSendImSafeCheckIn: () -> Unit,
    onToggleTorchMorse: () -> Unit,
    onToggleSiren: () -> Unit,
    onEndPortalSos: () -> Unit = {},
    onOpenCard: (() -> Unit)? = null
) = ChatTypography {
    val look = chatLook()
    val lang = state.appLanguage
    val isOn = state.isSosActive
    val lat = state.userLatitude
    val lng = state.userLongitude
    val place = if (lat != null && lng != null && (lat != 0.0 || lng != 0.0)) SosLocation.label(lat, lng) else null
    val clock = rememberReachClock()
    val isAnyoneInReach = remember(state.nodes, clock) { peopleInReach(state, maxOf(clock, System.currentTimeMillis())).isNotEmpty() }
    val tellSafe = {
        onSendImSafeCheckIn()
        onDismiss()
    }

    var confirmEndPortal by remember { mutableStateOf(false) }
    if (confirmEndPortal && state.portalSosCount > 0) {
        EndPortalDialog(state.portalSosCount, lang, onKeep = { confirmEndPortal = false }) {
            confirmEndPortal = false
            onEndPortalSos()
        }
    }

    val words: @Composable () -> Unit = {
        val title = when {
            isOn -> tr(lang, "Your phone is asking for help", "Το κινητό σας ζητά βοήθεια")
            isAnyoneInReach -> tr(lang, "Everyone in reach will be alerted", "Θα ειδοποιηθούν όλοι όσοι είναι σε εμβέλεια")
            else -> tr(lang, "Nobody in reach yet", "Κανείς σε εμβέλεια ακόμα")
        }
        val detail = when {
            isOn -> tr(lang, "It sends again every 30 seconds until you stop it.", "Στέλνει ξανά κάθε 30 δευτερόλεπτα μέχρι να το σταματήσετε.")
            isAnyoneInReach -> tr(lang, "Sends your location, battery and emergency card. Anyone with PulseMesh can read it.", "Στέλνει τοποθεσία, μπαταρία και κάρτα έκτακτης ανάγκης. Το διαβάζει όποιος έχει PulseMesh.")
            else -> tr(lang, "Start it anyway: it is sent again and again, for phones that come near later.", "Ξεκινήστε το έτσι κι αλλιώς: στέλνεται ξανά και ξανά, για κινητά που θα πλησιάσουν.")
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, color = look.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(detail, color = look.muted, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        }
    }

    val more: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = PanelMargin), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(
                text = if (toolkitState.isTorchMorseActive) tr(lang, "Stop light", "Στοπ φως") else tr(lang, "Flash light", "Φως SOS"),
                onClick = onToggleTorchMorse, main = toolkitState.isTorchMorseActive, icon = Icons.Outlined.FlashlightOn,
                enabled = toolkitState.torchAvailable || toolkitState.isTorchMorseActive,
                modifier = Modifier.weight(1f).testTag("sos_kit_torch_btn")
            )
            BigButton(
                text = if (toolkitState.isSirenActive) tr(lang, "Stop siren", "Στοπ σειρήνα") else tr(lang, "Loud siren", "Σειρήνα"),
                onClick = onToggleSiren, main = toolkitState.isSirenActive, icon = Icons.AutoMirrored.Outlined.VolumeUp,
                modifier = Modifier.weight(1f).testTag("sos_kit_siren_btn")
            )
        }
        if (state.portalSosCount > 0) {
            BigButton(
                text = tr(lang, "End SOS from the hotspot page (${state.portalSosCount})", "Τερματισμός SOS από τη σελίδα hotspot (${state.portalSosCount})"),
                onClick = { confirmEndPortal = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = PanelMargin).testTag("sos_kit_end_portal_btn")
            )
        }
        Panel(Modifier.padding(horizontal = PanelMargin)) {
            FactRow(Icons.Outlined.MedicalInformation, tr(lang, "Emergency card", "Κάρτα έκτακτης ανάγκης"), cardSummary(state, lang), onOpenCard)
            Hairline(59.dp)
            FactRow(Icons.Outlined.Place, tr(lang, "Your location", "Η τοποθεσία σας"), place ?: tr(lang, "Not known yet", "Άγνωστη ακόμα"))
            Hairline(59.dp)
            FactRow(Icons.Outlined.BatteryStd, tr(lang, "Battery", "Μπαταρία"), "${state.realBatteryPercent}%")
        }
        if (isOn) BigButton(
            tr(lang, "Tell people I'm safe", "Πείτε ότι είμαι ασφαλής"), tellSafe,
            Modifier.fillMaxWidth().padding(horizontal = PanelMargin).testTag("sos_kit_safe_checkin_btn")
        )
    }

    // Always on screen, whatever scrolls.
    val last: @Composable () -> Unit = {
        val fixed = Modifier.fillMaxWidth().padding(start = PanelMargin, end = PanelMargin, top = 10.dp, bottom = 16.dp)
        if (isOn) BigButton(tr(lang, "Stop SOS", "Διακοπή SOS"), onToggleSosBeacon, fixed.testTag("sos_kit_stop_btn"))
        else BigButton(tr(lang, "Tell people I'm safe", "Πείτε ότι είμαι ασφαλής"), tellSafe, fixed.testTag("sos_kit_safe_checkin_btn"))
    }

    BoxWithConstraints(Modifier.fillMaxSize().chatBackground(look, calm = true).testTag("emergency_sos_sheet")) {
        val isWide = maxWidth > maxHeight
        val well = minOf(if (isWide) maxHeight - 96.dp else maxHeight * 0.36f, maxWidth * (if (isWide) 0.42f else 0.8f), 284.dp).coerceAtLeast(120.dp)
        val sos: @Composable () -> Unit = { SosCircle(well, isOn, place != null, lang, onToggleSosBeacon) }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    tr(lang, "Emergency", "Έκτακτη ανάγκη"), color = look.ink, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
                RoundButton(Icons.Outlined.Close, tr(lang, "Close", "Κλείσιμο"), onDismiss)
            }
            if (isWide) {
                Row(Modifier.weight(1f)) {
                    Box(Modifier.weight(0.45f).fillMaxHeight(), contentAlignment = Alignment.Center) { sos() }
                    Column(Modifier.weight(0.55f)) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(PanelGap)) {
                            words()
                            more()
                        }
                        last()
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) { sos() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(PanelGap)) {
                    words()
                    more()
                }
                last()
            }
        }
    }
}

/** Starts the SOS at the first tap. While it is on this only says so: "Stop SOS" is a button of its own. */
@Composable
private fun SosCircle(well: Dp, isOn: Boolean, hasPlace: Boolean, lang: String, onStart: () -> Unit) {
    val look = chatLook()
    // Sized by the circle, not by the text size of the phone: this must always fit.
    @Composable
    fun part(share: Float) = with(LocalDensity.current) { (well * share).toSp() }
    val small = when {
        !isOn -> tr(lang, "Send for help", "Ζητήστε βοήθεια")
        hasPlace -> tr(lang, "Sending your location", "Στέλνει την τοποθεσία")
        else -> tr(lang, "Location not known yet", "Άγνωστη τοποθεσία")
    }
    Box(
        Modifier
            .size(well)
            .then(if (isOn) Modifier.border(6.dp, look.redEdge.takeIf { it.alpha == 1f } ?: look.red.at(1f), CircleShape) else Modifier.hollow(look, CircleShape)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .size(well * 0.83f)
                .danger(look, CircleShape)
                .then(if (isOn) Modifier.semantics(mergeDescendants = true) {} else Modifier.clickable(role = Role.Button, onClick = onStart))
                .testTag("sos_kit_broadcast_btn"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            val big = part(if (isOn) 0.125f else 0.185f)
            Text(
                if (isOn) tr(lang, "SOS is on", "SOS ενεργό") else "SOS", color = Color.White, fontSize = big,
                lineHeight = big, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center
            )
            Text(small, color = Color.White, fontSize = part(0.058f), lineHeight = part(0.08f), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun FactRow(icon: ImageVector, title: String, value: String, onClick: (() -> Unit)? = null) {
    val look = chatLook()
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .heightIn(min = 54.dp)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = look.accent, modifier = Modifier.size(23.dp))
        Text(title, color = look.ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text(value, color = look.muted, fontSize = 15.sp, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 170.dp))
        if (onClick != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = look.muted, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun EndPortalDialog(count: Int, lang: String, onKeep: () -> Unit, onEnd: () -> Unit) {
    val look = chatLook()
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(tr(lang, "End hotspot page SOS?", "Τερματισμός SOS της σελίδας hotspot;")) },
        text = {
            Text(
                tr(
                    lang,
                    "This ends every SOS raised on your hotspot page ($count). Do it only if those people are safe.",
                    "Τερματίζει κάθε SOS από τη σελίδα hotspot ($count). Κάντε το μόνο αν αυτοί οι άνθρωποι είναι ασφαλείς."
                )
            )
        },
        confirmButton = {
            TextButton(onClick = onEnd, modifier = Modifier.testTag("sos_kit_end_portal_confirm_btn")) {
                Text(tr(lang, "End SOS", "Τερματισμός SOS"), color = LocalPulseTokens.current.palette.red)
            }
        },
        dismissButton = { TextButton(onClick = onKeep) { Text(tr(lang, "Keep", "Διατήρηση")) } }
    )
}

@Composable
private fun SosPreview(state: MeshUiState) = PulseMeshTheme {
    EmergencySosSheetContent(state, EmergencyToolkitState(torchAvailable = true), {}, {}, {}, {}, {}, {}, {})
}

@Preview(name = "SOS off", showBackground = true)
@Composable
private fun PreviewSosOff() = SosPreview(MeshUiState(iceBloodType = "O+", iceEmergencyContact = "Maria"))

@Preview(name = "SOS on, Greek", showBackground = true)
@Composable
private fun PreviewSosOn() = SosPreview(MeshUiState(appLanguage = "el", isSosActive = true, userLatitude = 37.9838, userLongitude = 23.7275, portalSosCount = 1))
