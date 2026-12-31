// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import android.graphics.Bitmap
import android.nfc.NfcAdapter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.service.LoraProtocol
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.util.QrCodeGenerator
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/** Meeting someone: my code, scanning theirs, giving them the app without internet, and LoRa radios. */
@Composable
fun ConnectShareSheet(
    state: MeshUiState,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    onLaunchQrScanner: () -> Unit,
    onToggleHotspotPortal: () -> Unit,
    onToggleLoraBridge: () -> Unit,
    onSelectLoraProtocol: (LoraProtocol) -> Unit,
    onScanLoraDevices: () -> Unit,
    onToggleAcousticModem: () -> Unit = {},
    onSendAcousticMessage: (String) -> Unit = {}
) = LookSheet(onDismiss) {
    ConnectShareSheetContent(
        state, initialTab, onDismiss, onLaunchQrScanner, onToggleHotspotPortal, onToggleLoraBridge, onSelectLoraProtocol, onScanLoraDevices,
        onToggleAcousticModem, onSendAcousticMessage
    )
}

@Composable
fun ConnectShareSheetContent(
    state: MeshUiState,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    onLaunchQrScanner: () -> Unit,
    onToggleHotspotPortal: () -> Unit,
    onToggleLoraBridge: () -> Unit,
    onSelectLoraProtocol: (LoraProtocol) -> Unit,
    onScanLoraDevices: () -> Unit,
    onToggleAcousticModem: () -> Unit = {},
    onSendAcousticMessage: (String) -> Unit = {}
) {
    val look = chatLook()
    val lang = state.appLanguage
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val hasNfc = remember { runCatching { NfcAdapter.getDefaultAdapter(context)?.isEnabled }.getOrNull() == true }

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var copied by remember { mutableStateOf(false) }

    val inviteUri = remember(
        state.localNodeId,
        state.operatorCallsign,
        state.claimedUsername,
        state.ecPublicKey,
        state.signedPreKeyId,
        state.signedPreKeyPublicKey,
        state.signedPreKeySignature,
        state.localPairLinkSecret,
        state.webPortalStatus.tlsCertFingerprintSha256
    ) {
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
        val userPart = if (state.claimedUsername.isNotBlank()) "&user=${enc(state.claimedUsername)}" else ""
        val keyPart = if (state.ecPublicKey.isNotBlank()) "&pub=${enc(state.ecPublicKey)}" else ""
        val spkPart = if (state.signedPreKeyId.isNotBlank() && state.signedPreKeyPublicKey.isNotBlank() && state.signedPreKeySignature.isNotBlank()) {
            "&spkid=${enc(state.signedPreKeyId)}&spk=${enc(state.signedPreKeyPublicKey)}&spksig=${enc(state.signedPreKeySignature)}"
        } else {
            ""
        }
        val wsPart = if (state.localPairLinkSecret.isNotBlank()) "&ws=${enc(state.localPairLinkSecret)}" else ""
        val fpPart = if (state.webPortalStatus.tlsCertFingerprintSha256.isNotBlank()) {
            "&tlsfp=${enc(state.webPortalStatus.tlsCertFingerprintSha256)}"
        } else {
            ""
        }
        "pulsemesh://join?id=${enc(state.localNodeId)}&name=${enc(state.operatorCallsign)}$userPart$keyPart$spkPart$wsPart$fpPart"
    }
    val inviteQrBitmap: Bitmap? = remember(inviteUri) {
        runCatching { QrCodeGenerator.generateBitmap(inviteUri, 380) }.getOrNull()
    }

    val portalBaseUrl = state.webPortalStatus.httpsPortalUrl.ifBlank {
        state.webPortalStatus.portalUrl.ifBlank { "http://192.168.43.1:8080" }
    }
    val portalQrUrl = state.webPortalStatus.portalAccessUrl.ifBlank { portalBaseUrl }
    val apkDownloadUrl = "${state.webPortalStatus.portalUrl.ifBlank { "http://192.168.43.1:8080" }}/download/pulsemesh.apk"
    val leafTlsFpShort = state.webPortalStatus.tlsCertFingerprintSha256.take(23)
    // The page has no address while it is off, so there is nothing to scan yet.
    val portalQrBitmap: Bitmap? = remember(portalQrUrl, state.webPortalStatus.isRunning) {
        if (state.webPortalStatus.isRunning) runCatching { QrCodeGenerator.generateBitmap(portalQrUrl, 340) }.getOrNull() else null
    }

    SheetBody(tr(lang, "Connect and share", "Σύνδεση και κοινοποίηση"), lang, onDismiss, Modifier.testTag("connect_share_sheet")) {
        SegmentedControl(
            listOf(tr(lang, "My code", "Κωδικός"), tr(lang, "Share app", "Εφαρμογή"), "LoRa"), selectedTab, { selectedTab = it },
            segmentTag = { "connect_hub_tab_$it" }
        )
        when (selectedTab) {
            0 -> {
                if (inviteQrBitmap != null) {
                    QrPicture(inviteQrBitmap, tr(lang, "PulseMesh Identity QR", "QR ταυτότητας PulseMesh"), 206.dp, Modifier.align(Alignment.CenterHorizontally))
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        state.operatorCallsign + if (state.claimedUsername.isNotBlank()) " (@${state.claimedUsername})" else "",
                        color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, textAlign = TextAlign.Center
                    )
                    Text(state.localNodeId, color = look.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                }
                SheetNote(
                    tr(lang, "Let a friend scan this code in PulseMesh and you can write to each other.", "Αφήστε έναν φίλο να σαρώσει τον κωδικό στο PulseMesh και μπορείτε να γράφετε ο ένας στον άλλον."),
                    centered = true
                )
                if (state.lastQrPairingStatus.isNotBlank()) {
                    Text(state.lastQrPairingStatus, color = look.online, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
                BigButton(
                    tr(lang, "Scan a friend's code", "Σάρωση κωδικού φίλου"), { onDismiss(); onLaunchQrScanner() },
                    Modifier.fillMaxWidth().testTag("connect_hub_scan_btn"), main = true, icon = Icons.Default.QrCodeScanner
                )
                BigButton(
                    if (copied) tr(lang, "Link copied", "Ο σύνδεσμος αντιγράφηκε") else tr(lang, "Copy invite link", "Αντιγραφή συνδέσμου"),
                    { clipboard.setText(AnnotatedString(inviteUri)); copied = true }, Modifier.fillMaxWidth(), icon = Icons.Default.ContentCopy
                )
                if (hasNfc) Panel {
                    SheetRow(Icons.Outlined.Nfc, tr(lang, "Or hold the phones together", "Ή ακουμπήστε τα κινητά"), note = tr(lang, "Back to back, with NFC on", "Πλάτη με πλάτη, με ενεργό NFC"))
                }
            }

            1 -> {
                val isOn = state.webPortalStatus.isRunning
                Panel {
                    SheetSwitchRow(
                        Icons.Outlined.WifiTethering, tr(lang, "Hotspot", "Hotspot"), isOn, onToggleHotspotPortal, Modifier.testTag("connect_hub_hotspot"),
                        note = if (isOn) tr(lang, "On, with a page to chat on", "Ενεργό, με σελίδα για μηνύματα") else tr(lang, "Off", "Ανενεργό")
                    )
                }
                if (isOn) JoinByCamera(state, lang, portalQrBitmap, portalBaseUrl)
                else SheetNote(
                    tr(lang, "For iPhones, and for Android phones without the app. Turn it on and they scan two codes with the camera. No internet needed.",
                        "Για iPhone και για Android χωρίς την εφαρμογή. Ενεργοποιήστε το και σαρώνουν δύο κωδικούς με την κάμερα. Χωρίς internet."
                    )
                )
                if (isOn) {
                    SheetNote(tr(lang, "The app for Android: $apkDownloadUrl", "Η εφαρμογή για Android: $apkDownloadUrl"))
                    if (leafTlsFpShort.isNotBlank()) {
                        SheetNote(tr(lang, "Certificate of the page (SHA-256): $leafTlsFpShort...", "Πιστοποιητικό της σελίδας (SHA-256): $leafTlsFpShort..."))
                    }
                }
            }

            else -> {
                Panel {
                    SheetSwitchRow(
                        Icons.Outlined.Router, tr(lang, "LoRa radio", "Συσκευή LoRa"), state.loraBridgeState.isConnected, onToggleLoraBridge,
                        note = AppStrings.status(lang, state.loraBridgeState.statusText).ifBlank {
                            tr(lang, "Meshtastic or MeshCore, by USB or Bluetooth", "Meshtastic ή MeshCore, με USB ή Bluetooth")
                        }
                    )
                }
                SheetNote(tr(lang, "A small extra radio that reaches several kilometres.", "Μια μικρή συσκευή ραδιοκυμάτων που φτάνει αρκετά χιλιόμετρα."))
                SegmentedControl(
                    LoraProtocol.entries.map { if (it == LoraProtocol.AUTO) tr(lang, "Auto", "Αυτόματα") else if (it == LoraProtocol.MESHCORE) "MeshCore" else "Meshtastic" },
                    LoraProtocol.entries.indexOf(state.loraBridgeState.protocol), { onSelectLoraProtocol(LoraProtocol.entries[it]) },
                    segmentTag = { "connect_hub_lora_$it" }
                )
                BigButton(tr(lang, "Look for radios", "Αναζήτηση συσκευών"), onScanLoraDevices, Modifier.fillMaxWidth(), main = true)
            }
        }
    }
}

/** First the Wi-Fi, then the page: an iPhone has to be in the Wi-Fi of this phone before the page opens. */
@Composable
private fun JoinByCamera(state: MeshUiState, lang: String, pageQr: Bitmap?, pageUrl: String) {
    val look = chatLook()
    val hotspot = state.hotspotState
    val wifiQr = remember(hotspot.wifiQr) { hotspot.wifiQr.ifBlank { null }?.let { runCatching { QrCodeGenerator.generateBitmap(it, 380) }.getOrNull() } }
    var step by remember { mutableIntStateOf(0) }
    SegmentedControl(
        listOf(tr(lang, "1. Join Wi-Fi", "1. Σύνδεση Wi-Fi"), tr(lang, "2. Open page", "2. Άνοιγμα σελίδας")), step, { step = it },
        segmentTag = { "connect_hub_step_$it" }
    )
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (step == 0 && wifiQr != null) QrPicture(wifiQr, tr(lang, "Code to join the Wi-Fi", "Κωδικός για σύνδεση στο Wi-Fi"), 206.dp, Modifier.testTag("connect_hub_wifi_qr"))
        if (step == 1 && pageQr != null) QrPicture(pageQr, tr(lang, "Code to open the page", "Κωδικός για άνοιγμα της σελίδας"), 206.dp, Modifier.testTag("connect_hub_page_qr"))
    }
    if (step == 0 && wifiQr != null) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(hotspot.ssid, color = look.ink, fontSize = 19.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            Text(tr(lang, "Password: ${hotspot.passphrase}", "Κωδικός: ${hotspot.passphrase}"), color = look.muted, fontSize = 15.sp, textAlign = TextAlign.Center)
        }
        SheetNote(
            tr(lang, "On the iPhone, open the Camera, point it here and tap Join. If it says there is no internet, stay connected.",
                "Στο iPhone ανοίξτε την Κάμερα, στρέψτε την εδώ και πατήστε Σύνδεση. Αν γράψει ότι δεν υπάρχει internet, μείνετε συνδεδεμένοι."
            )
        )
    } else if (step == 0) SheetNote(
        if (hotspot.isActive) tr(
            lang, "The hotspot of this phone is already on, and only Android knows its password. Open Android's hotspot settings and show the code there. If the other phone is in the same Wi-Fi, go to step 2.",
            "Το hotspot του κινητού είναι ήδη ενεργό και μόνο το Android ξέρει τον κωδικό του. Ανοίξτε τις ρυθμίσεις hotspot του Android και δείξτε τον κωδικό από εκεί. Αν το άλλο κινητό είναι στο ίδιο Wi-Fi, πηγαίνετε στο βήμα 2."
        ) else tr(
            lang, "The Wi-Fi of this phone has not started. Check that Wi-Fi is on and that PulseMesh may use location and nearby devices, then turn the hotspot off and on. If both phones are in the same Wi-Fi already, go to step 2.",
            "Το Wi-Fi αυτού του κινητού δεν έχει ξεκινήσει. Ελέγξτε ότι το Wi-Fi είναι ανοιχτό και ότι το PulseMesh έχει άδεια για τοποθεσία και κοντινές συσκευές, και ανοιγοκλείστε το hotspot. Αν τα δύο κινητά είναι ήδη στο ίδιο Wi-Fi, πηγαίνετε στο βήμα 2."
        ), Modifier.testTag("connect_hub_no_wifi")
    ) else SheetNote(
        tr(lang, "Point the Camera here and open the link in Safari ($pageUrl). Safari warns that the connection is not private, because this phone made the certificate itself. Tap Show Details, then visit this website.",
            "Στρέψτε την Κάμερα εδώ και ανοίξτε τον σύνδεσμο στο Safari ($pageUrl). Το Safari προειδοποιεί ότι η σύνδεση δεν είναι ιδιωτική, επειδή το πιστοποιητικό το έφτιαξε αυτό το κινητό. Πατήστε Εμφάνιση λεπτομερειών και μετά επίσκεψη στον ιστότοπο."
        )
    )
}

@Composable
private fun SharePreview(lang: String, tab: Int) = PulseMeshTheme {
    Column(Modifier.chatBackground(chatLook())) {
        ConnectShareSheetContent(MeshUiState(operatorCallsign = "Alpha-01", claimedUsername = "alpha01", appLanguage = lang), tab, {}, {}, {}, {}, {}, {})
    }
}

@Preview(name = "Connect and share")
@Composable
private fun PreviewConnectShare() = SharePreview("en", 0)

@Preview(name = "Connect and share, app, Greek")
@Composable
private fun PreviewConnectShareGreek() = SharePreview("el", 1)
