// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.util.QrCodeGenerator

/** Comparing the safety number of a chat with the other person, so nobody in between can pretend to be them. */
@Composable
fun SafetyNumberSheet(
    localNodeId: String,
    peerNodeId: String,
    peerCallsign: String,
    safetyNumber: String?,
    isVerified: Boolean,
    appLanguage: String,
    onMarkVerified: () -> Unit,
    onScanPeerQr: () -> Unit,
    onDismiss: () -> Unit,
    isNewKey: Boolean = false
) = LookSheet(onDismiss) {
    SafetyNumberSheetContent(
        localNodeId, peerNodeId, peerCallsign, safetyNumber, isVerified, appLanguage, onMarkVerified, onScanPeerQr, onDismiss, isNewKey
    )
}

/** [safetyNumber] is null while the contact's key is not known: then only their code can be scanned. */
@Composable
fun SafetyNumberSheetContent(
    localNodeId: String,
    peerNodeId: String,
    peerCallsign: String,
    safetyNumber: String?,
    isVerified: Boolean,
    appLanguage: String,
    onMarkVerified: () -> Unit,
    onScanPeerQr: () -> Unit,
    onDismiss: () -> Unit,
    isNewKey: Boolean = false
) {
    val look = chatLook()
    val qrBitmap: Bitmap? = remember(localNodeId, peerNodeId, safetyNumber) {
        safetyNumber?.let {
            val payload = SafetyNumberUtil.buildVerificationQrPayload(localNodeId, peerNodeId, it)
            runCatching { QrCodeGenerator.generateBitmap(payload, 320) }.getOrNull()
        }
    }

    SheetBody(
        tr(appLanguage, "Check safety number", "Έλεγχος αριθμού ασφαλείας"), appLanguage, onDismiss, Modifier.testTag("safety_number_sheet"),
        subtitle = "$peerCallsign, $peerNodeId"
    ) {
        if (safetyNumber == null) {
            SheetNote(
                tr(appLanguage, "No safety number yet, because their key is not known here. Scan the code on their phone.",
                    "Δεν υπάρχει ακόμα αριθμός ασφαλείας, γιατί το κλειδί τους δεν είναι γνωστό εδώ. " +
                        "Σαρώστε τον κωδικό στο τηλέφωνό τους."
                ), Modifier.testTag("safety_number_missing")
            )
        } else {
            if (isNewKey) Panel {
                SheetRow(
                    Icons.Default.Warning, tr(appLanguage, "New security key", "Νέο κλειδί ασφαλείας"), Modifier.testTag("safety_number_new_key"),
                    tr(appLanguage, "These digits are for a NEW security key of $peerCallsign. Compare them with your contact " +
                            "before you mark it verified.",
                        "Αυτά τα ψηφία είναι για ΝΕΟ κλειδί ασφαλείας ($peerCallsign). Συγκρίνετέ τα με την επαφή σας " +
                            "πριν το επαληθεύσετε."
                    ), tint = look.amber
                )
            }
            SheetNote(
                tr(appLanguage, "Open this page on both phones. If the numbers are the same, nobody can read or change what you send each other.",
                    "Ανοίξτε αυτή τη σελίδα και στα δύο κινητά. Αν οι αριθμοί είναι ίδιοι, κανείς άλλος δεν διαβάζει ούτε αλλάζει όσα στέλνετε."
                )
            )
            if (qrBitmap != null) QrPicture(qrBitmap, tr(appLanguage, "Safety Number QR", "QR Αριθμού Ασφαλείας"), 164.dp, Modifier.align(Alignment.CenterHorizontally))
            Panel(Modifier.testTag("safety_number_digits")) {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp)) {
                    // Four groups of five digits always fit in a line, also with very large text.
                    val largest = with(LocalDensity.current) { (maxWidth / 14.5f).toSp() }
                    val size = if (largest.value < 19f) largest else 19.sp
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        safetyNumber.split(" ").chunked(4).forEach { groups ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                groups.forEach {
                                    Text(it, color = look.ink, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = size, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }
        }
        // Scanning compares the numbers by itself, so it is the main way.
        BigButton(
            tr(appLanguage, "Scan their code", "Σάρωση του κωδικού τους"), { onDismiss(); onScanPeerQr() }, Modifier.fillMaxWidth(), main = true, icon = Icons.Default.QrCodeScanner
        )
        if (safetyNumber != null) BigButton(
            if (isVerified) tr(appLanguage, "Verified", "Επαληθευμένο") else tr(appLanguage, "The numbers are the same", "Οι αριθμοί είναι ίδιοι"),
            { onMarkVerified(); onDismiss() },
            Modifier.fillMaxWidth().testTag("safety_number_mark_verified_btn"), icon = Icons.Default.VerifiedUser
        )
    }
}

@Composable
private fun SafetyPreview(lang: String, newKey: Boolean) = PulseMeshTheme {
    Column(Modifier.chatBackground(chatLook())) {
        SafetyNumberSheetContent(
            "0xA1B2C3D4E5F60001", "0xF0E1D2C3B4A50002", "Alpha-01", List(12) { "12345" }.joinToString(" "), false, lang, {}, {}, {}, newKey
        )
    }
}

@Preview(name = "Safety number")
@Composable
private fun PreviewSafetyNumber() = SafetyPreview("en", false)

@Preview(name = "Safety number, new key, Greek")
@Composable
private fun PreviewSafetyNumberNewKey() = SafetyPreview("el", true)
