// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/** How this phone is connected right now, and the switches for it. */
@Composable
fun TelemetryStatusDrawer(
    state: MeshUiState,
    onDismiss: () -> Unit,
    onToggleInternetMode: () -> Unit,
    onToggleHotspot: () -> Unit,
    onOpenRadioLab: () -> Unit,
    onOpenConnectHub: () -> Unit,
    onToggleWifiDirect: () -> Unit = {},
    onToggleWifiAware: () -> Unit = {}
) = LookSheet(onDismiss) {
    TelemetryDrawerContent(
        state, onDismiss, onToggleInternetMode, onToggleHotspot, onOpenRadioLab, onOpenConnectHub, onToggleWifiDirect, onToggleWifiAware
    )
}

@Composable
fun TelemetryDrawerContent(
    state: MeshUiState,
    onDismiss: () -> Unit,
    onToggleInternetMode: () -> Unit,
    onToggleHotspot: () -> Unit,
    onOpenRadioLab: () -> Unit,
    onOpenConnectHub: () -> Unit,
    onToggleWifiDirect: () -> Unit = {},
    onToggleWifiAware: () -> Unit = {}
) {
    val lang = state.appLanguage
    val look = chatLook()
    val clock = rememberReachClock()
    val people = remember(state.nodes, clock) { peopleInReach(state, maxOf(clock, System.currentTimeMillis())).size }
    val aware = state.hardwareReport?.wifiAwareSupported ?: (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)

    SheetBody(
        tr(lang, "Connection", "Σύνδεση"), lang, onDismiss, Modifier.testTag("telemetry_status_drawer"),
        subtitle = if (people == 0) tr(lang, "Nobody in reach yet", "Κανείς σε εμβέλεια ακόμα") else tr(lang, "$people in reach", "$people σε εμβέλεια")
    ) {
        Panel {
            SheetSwitchRow(
                Icons.Outlined.Public, tr(lang, "Messages over the internet", "Μηνύματα μέσω internet"), state.isInternetEnabled, onToggleInternetMode,
                Modifier.testTag("drawer_toggle_internet"),
                note = when {
                    !state.isInternetEnabled -> tr(lang, "Off. Only from phone to phone", "Ανενεργό. Μόνο από κινητό σε κινητό")
                    state.usernameRelayUrl.isBlank() -> tr(lang, "On, but no server is set", "Ενεργό, αλλά δεν έχει οριστεί διακομιστής")
                    else -> tr(lang, "For friends who are far away", "Για φίλους που είναι μακριά")
                }
            )
            Hairline(58.dp)
            SheetSwitchRow(
                Icons.Outlined.WifiTethering, tr(lang, "Hotspot page", "Σελίδα hotspot"), state.webPortalStatus.isRunning, onToggleHotspot,
                Modifier.testTag("drawer_toggle_hotspot"),
                note = tr(lang, "For phones without the app", "Για κινητά χωρίς την εφαρμογή")
            )
            Hairline(58.dp)
            SheetSwitchRow(
                Icons.Outlined.Wifi, "Wi-Fi Direct", state.isWifiDirectOn, onToggleWifiDirect, Modifier.testTag("drawer_toggle_wifi_direct"),
                note = if (state.isWifiDirectOn) AppStrings.status(lang, state.hotspotButtonText.removePrefix("HOTSPOT: "))
                else tr(lang, "A faster link to a phone near you", "Πιο γρήγορη σύνδεση με κοντινό κινητό")
            )
            Hairline(58.dp)
            SheetSwitchRow(
                Icons.Outlined.WifiFind, "Wi-Fi Aware", aware && state.wifiAwareEnabled, onToggleWifiAware, Modifier.testTag("drawer_toggle_wifi_aware"),
                note = if (aware) tr(lang, "Finds phones over Wi-Fi by itself", "Βρίσκει κινητά μέσω Wi-Fi από μόνο του")
                else tr(lang, "This phone does not have it", "Δεν υπάρχει σε αυτό το κινητό"),
                enabled = aware
            )
        }
        Panel {
            SheetRow(
                Icons.Outlined.Bluetooth, "Bluetooth",
                note = if (state.bleTxState.isAdvertising) tr(lang, "Phones near you can find this one", "Σας βρίσκουν τα κοντινά κινητά") else tr(lang, "Not visible to others", "Δεν φαίνεται σε άλλους")
            )
            Hairline(58.dp)
            Fact(Icons.Outlined.Schedule, tr(lang, "Waiting to be sent", "Περιμένουν αποστολή"), "${state.pendingDtnCount}")
            Hairline(58.dp)
            Fact(
                Icons.Outlined.SwapVert, tr(lang, "Sent and received by radio", "Στάλθηκαν και ελήφθησαν"),
                tr(lang, "${state.txFramesCount} and ${state.rxFramesCount}", "${state.txFramesCount} και ${state.rxFramesCount}")
            )
            Hairline(58.dp)
            Fact(Icons.Outlined.BatteryStd, tr(lang, "Battery", "Μπαταρία"), "${state.realBatteryPercent}%", if (state.realBatteryPercent <= 20) look.amber else look.muted)
            if (state.loraBridgeState.isConnected) {
                Hairline(58.dp)
                Fact(Icons.Outlined.Router, tr(lang, "LoRa radio", "Συσκευή LoRa"), tr(lang, "Connected", "Συνδεδεμένη"))
            }
            if (state.isCotBridgeEnabled) {
                Hairline(58.dp)
                Fact(Icons.Outlined.Hub, tr(lang, "ATAK link", "Σύνδεση ATAK"), tr(lang, "On", "Ενεργή"))
            }
        }
        BigButton(
            tr(lang, "Connect and share", "Σύνδεση και κοινοποίηση"), { onDismiss(); onOpenConnectHub() }, Modifier.fillMaxWidth(), main = true, icon = Icons.Outlined.QrCode2
        )
        BigButton(tr(lang, "Radio details", "Στοιχεία ασυρμάτων"), { onDismiss(); onOpenRadioLab() }, Modifier.fillMaxWidth(), icon = Icons.Outlined.Cable)
    }
}

/** One fact with its value at the end. */
@Composable
private fun Fact(icon: ImageVector, title: String, value: String, color: Color = chatLook().muted) = SheetRow(icon, title) {
    Text(value, color = color, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 150.dp))
}

@Composable
private fun DrawerPreview(lang: String) = PulseMeshTheme {
    Column(Modifier.chatBackground(chatLook())) {
        TelemetryDrawerContent(
            MeshUiState(appLanguage = lang, txFramesCount = 24, rxFramesCount = 31, pendingDtnCount = 2, realBatteryPercent = 82), {}, {}, {}, {}, {}
        )
    }
}

@Preview(name = "Connection, English")
@Composable
private fun PreviewDrawer() = DrawerPreview("en")

@Preview(name = "Connection, Greek")
@Composable
private fun PreviewDrawerGreek() = DrawerPreview("el")
