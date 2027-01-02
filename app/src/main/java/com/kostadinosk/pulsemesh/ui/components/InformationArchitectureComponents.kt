// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import com.kostadinosk.pulsemesh.util.AppStrings.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens

/**
 * Persistent, tappable privacy indicator bar (Task 6):
 * Shows location sharing state, internet relay state, and active link with a 1-tap detail dialog.
 */
@Composable
fun PrivacyIndicatorPill(
    locationShareMode: LocationShareMode,
    isInternetRelayActive: Boolean,
    activeLinkLabel: String,
    modifier: Modifier = Modifier,
    lang: String = "en"
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    var showDetails by remember { mutableStateOf(false) }

    val locText = when (locationShareMode) {
        LocationShareMode.OFF -> tr(lang, "Location: Off", "Τοποθεσία: Κλειστή")
        LocationShareMode.COARSE -> tr(lang, "Location: Coarse", "Τοποθεσία: Κατά προσέγγιση")
        LocationShareMode.EXACT -> tr(lang, "Location: Exact", "Τοποθεσία: Ακριβής")
    }
    val relayText = if (isInternetRelayActive) tr(lang, "Relay: On", "Relay: Ενεργό") else tr(lang, "Off-Grid", "Εκτός δικτύου")
    val summary = "$locText • $relayText • $activeLinkLabel"

    Surface(
        color = p.surfaceVariant,
        shape = tokens.pillShape,
        border = BorderStroke(1.dp, p.border),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(tokens.pillShape)
            .clickable(role = Role.Button) { showDetails = true }
            .semantics { contentDescription = tr(lang, "Privacy status: $summary. Tap for details.", "Κατάσταση απορρήτου: $summary. Πατήστε για λεπτομέρειες.") }
            .testTag("privacy_indicator_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (locationShareMode == LocationShareMode.OFF) Icons.Default.LocationOff else Icons.Default.LocationOn,
                contentDescription = null,
                tint = if (locationShareMode == LocationShareMode.OFF) tokens.statusOnline else tokens.statusWarning,
                modifier = Modifier.size(16.dp)
            )
            Icon(
                imageVector = if (isInternetRelayActive) Icons.Default.Public else Icons.Default.PublicOff,
                contentDescription = null,
                tint = if (isInternetRelayActive) tokens.statusMesh else tokens.statusOnline,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = summary,
                color = p.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (showDetails) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            containerColor = p.card,
            title = { Text(tr(lang, "Privacy & Active Link", "Απόρρητο & ενεργή σύνδεση"), color = p.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("$locText: ${if (locationShareMode == LocationShareMode.OFF) tr(lang, "GPS coordinates are never broadcast.", "Οι συντεταγμένες GPS δεν εκπέμπονται ποτέ.") else tr(lang, "Location is shared with nearby mesh peers.", "Η τοποθεσία κοινοποιείται σε κοντινούς κόμβους mesh.")}", color = p.textPrimary, fontSize = 13.sp)
                    Text("$relayText: ${if (isInternetRelayActive) tr(lang, "Encrypted traffic uses your configured relay.", "Η κρυπτογραφημένη κίνηση περνά από τον αναμεταδότη που ορίσατε.") else tr(lang, "All internet sockets are hard-blocked.", "Όλες οι συνδέσεις internet είναι αποκλεισμένες.")}", color = p.textPrimary, fontSize = 13.sp)
                    Text(tr(lang, "Active link: $activeLinkLabel", "Ενεργή σύνδεση: $activeLinkLabel"), color = p.textSecondary, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetails = false }) {
                    Text(tr(lang, "Close", "Κλείσιμο"), color = tokens.accentPrimary)
                }
            }
        )
    }
}

/**
 * Contact verification badge (Task 6): clear "Verified" vs "Unverified" state opening Safety Number + QR compare.
 */
@Composable
fun ContactVerificationBadge(
    isVerified: Boolean,
    onClickCompareSafetyNumber: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val accent = if (isVerified) tokens.statusOnline else tokens.statusWarning
    if (isVerified) return
    val label = "Unknown"

    Surface(
        color = accent.copy(alpha = 0.16f),
        shape = tokens.pillShape,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(tokens.pillShape)
            .clickable(role = Role.Button, onClick = onClickCompareSafetyNumber)
            .semantics { contentDescription = "Contact verification: $label. Tap to compare Safety Number." }
            .testTag(if (isVerified) "contact_verified_badge" else "contact_unverified_badge")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isVerified) Icons.Default.VerifiedUser else Icons.Default.Warning,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = p.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}

data class QuickStatusPreset(
    val id: String,
    val label: String,
    val message: String
)

val DEFAULT_GLOVE_QUICK_STATUSES = listOf(
    QuickStatusPreset("ok", "OK / Safe", "STATUS: OK / Safe at current position."),
    QuickStatusPreset("moving", "Moving", "STATUS: On the move to next checkpoint."),
    QuickStatusPreset("hold", "Hold Position", "STATUS: Holding current position."),
    QuickStatusPreset("assist", "Need Assist", "STATUS: Non-urgent assistance requested.")
)

/**
 * Glove-friendly labeled Quick Status grid (Task 6): large >= 52dp tap targets with plain labels.
 */
@Composable
fun GloveQuickStatusBar(
    onSendStatus: (QuickStatusPreset) -> Unit,
    presets: List<QuickStatusPreset> = DEFAULT_GLOVE_QUICK_STATUSES,
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("glove_quick_status_bar"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        presets.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { preset ->
                    Surface(
                        color = p.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, p.borderBright),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) { onSendStatus(preset) }
                            .testTag("quick_status_${preset.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = tokens.accentPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = preset.label,
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
