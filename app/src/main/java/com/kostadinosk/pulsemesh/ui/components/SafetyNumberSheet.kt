// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import com.kostadinosk.pulsemesh.util.AppStrings.tr
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.QrCodeGenerator
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset

@OptIn(ExperimentalMaterial3Api::class)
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
) {
    val tokens = LocalPulseTokens.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.palette.surface,
        shape = tokens.sheetShape
    ) {
        SafetyNumberSheetContent(
            localNodeId = localNodeId,
            peerNodeId = peerNodeId,
            peerCallsign = peerCallsign,
            safetyNumber = safetyNumber,
            isVerified = isVerified,
            appLanguage = appLanguage,
            onMarkVerified = onMarkVerified,
            onScanPeerQr = onScanPeerQr,
            onDismiss = onDismiss,
            isNewKey = isNewKey
        )
    }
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
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val qrBitmap: Bitmap? = remember(localNodeId, peerNodeId, safetyNumber) {
        safetyNumber?.let {
            val payload = SafetyNumberUtil.buildVerificationQrPayload(localNodeId, peerNodeId, it)
            runCatching { QrCodeGenerator.generateBitmap(payload, 320) }.getOrNull()
        }
    }
    val groups = safetyNumber?.split(" ").orEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp)
            .testTag("safety_number_sheet"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = tokens.statusOnline
                )
                Column {
                    Text(
                        text = AppStrings.tr(appLanguage, "Verify Safety Number", "Επαλήθευση Αριθμού Ασφαλείας"),
                        color = p.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "$peerCallsign ($peerNodeId)",
                        color = p.textSecondary,
                        fontSize = 11.sp
                    )
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = tr(appLanguage, "Close", "Κλείσιμο"), tint = p.textSecondary)
            }
        }

        if (qrBitmap != null) {
            Box(
                modifier = Modifier
                    .clip(tokens.cardShape)
                    .background(Color.White)
                    .padding(12.dp)
            ) {
                Image(
                    bitmap = qrBitmap.asImageBitmap(),
                    contentDescription = tr(appLanguage, "Safety Number QR", "QR Αριθμού Ασφαλείας"),
                    modifier = Modifier.size(164.dp)
                )
            }
        }

        if (safetyNumber == null) {
            Text(
                text = AppStrings.tr(
                    appLanguage,
                    "No safety number yet, because their key is not known here. Scan the code on their phone.",
                    "Δεν υπάρχει ακόμα αριθμός ασφαλείας, γιατί το κλειδί τους δεν είναι γνωστό εδώ. " +
                        "Σαρώστε τον κωδικό στο τηλέφωνό τους."
                ),
                color = p.textPrimary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("safety_number_missing")
            )
        }

        if (safetyNumber != null && isNewKey) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("safety_number_new_key")
            ) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = tokens.statusWarning)
                Text(
                    text = AppStrings.tr(
                        appLanguage,
                        "These digits are for a NEW security key of $peerCallsign. Compare them with your contact " +
                            "before you mark it verified.",
                        "Αυτά τα ψηφία είναι για ΝΕΟ κλειδί ασφαλείας ($peerCallsign). Συγκρίνετέ τα με την επαφή σας " +
                            "πριν το επαληθεύσετε."
                    ),
                    color = p.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
        }

        // 12 x 5-digit Signal-style safety number grid (3 rows x 4 columns)
        if (safetyNumber != null) Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(12.dp)
                .testTag("safety_number_digits"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            groups.chunked(4).forEach { rowGroups ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    rowGroups.forEach { block ->
                        Text(
                            text = block,
                            color = p.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = {
                    onDismiss()
                    onScanPeerQr()
                },
                shape = tokens.buttonShape,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(AppStrings.tr(appLanguage, "Scan QR", "Σάρωση QR"), fontSize = 12.sp)
            }
            if (safetyNumber != null) Button(
                onClick = {
                    onMarkVerified()
                    onDismiss()
                },
                shape = tokens.buttonShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.statusOnline,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("safety_number_mark_verified_btn")
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (isVerified) AppStrings.tr(appLanguage, "Verified", "Επαληθευμένο")
                    else AppStrings.tr(appLanguage, "Mark Verified", "Επαλήθευση"),
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Preview(name = "Safety Number Sheet", showBackground = true)
@Composable
fun PreviewSafetyNumberSheet() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.surface) {
            SafetyNumberSheetContent(
                localNodeId = "0xA1B2C3D4E5F60001",
                peerNodeId = "0xF0E1D2C3B4A50002",
                peerCallsign = "Bravo-02",
                safetyNumber = List(12) { "12345" }.joinToString(" "),
                isVerified = false,
                appLanguage = "en",
                onMarkVerified = {},
                onScanPeerQr = {},
                onDismiss = {}
            )
        }
    }
}

@Preview(name = "Safety Number Sheet, new key", showBackground = true)
@Composable
fun PreviewSafetyNumberSheetNewKey() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.surface) {
            SafetyNumberSheetContent(
                localNodeId = "0xA1B2C3D4E5F60001",
                peerNodeId = "0xF0E1D2C3B4A50002",
                peerCallsign = "Bravo-02",
                safetyNumber = List(12) { "12345" }.joinToString(" "),
                isVerified = false,
                appLanguage = "en",
                onMarkVerified = {},
                onScanPeerQr = {},
                onDismiss = {},
                isNewKey = true
            )
        }
    }
}

@Preview(name = "Safety Number Sheet, Greek", showBackground = true)
@Composable
fun PreviewSafetyNumberSheetGreek() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.surface) {
            SafetyNumberSheetContent(
                localNodeId = "0xA1B2C3D4E5F60001",
                peerNodeId = "0xF0E1D2C3B4A50002",
                peerCallsign = "Bravo-02",
                safetyNumber = List(12) { "12345" }.joinToString(" "),
                isVerified = false,
                appLanguage = "el",
                onMarkVerified = {},
                onScanPeerQr = {},
                onDismiss = {}
            )
        }
    }
}
