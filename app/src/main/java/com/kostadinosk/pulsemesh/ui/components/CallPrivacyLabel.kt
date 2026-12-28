// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.CallPrivacy
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme

/** Says who can listen. The closed lock and the green are only for a call that is encrypted now. */
@Composable
fun CallPrivacyLabel(privacy: CallPrivacy, lang: String, modifier: Modifier = Modifier) {
    if (privacy == CallPrivacy.NONE) return
    val tokens = LocalPulseTokens.current
    val isEncrypted = privacy == CallPrivacy.ENCRYPTED
    Row(
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("call_privacy_label"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (isEncrypted) Icons.Default.Lock else Icons.Default.LockOpen,
            contentDescription = null,
            tint = if (isEncrypted) tokens.statusOnline else tokens.palette.textSecondary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = CallTexts.of(privacy, lang),
            color = tokens.palette.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Preview(name = "Call privacy, English", showBackground = true)
@Composable
fun PreviewCallPrivacyLabel() = PreviewLabels("en")

@Preview(name = "Call privacy, Greek", showBackground = true, widthDp = 320)
@Composable
fun PreviewCallPrivacyLabelGreek() = PreviewLabels("el")

@Composable
private fun PreviewLabels(lang: String) = PulseMeshTheme {
    Surface(color = LocalPulseTokens.current.palette.background) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CallPrivacy.values().forEach { CallPrivacyLabel(it, lang) }
        }
    }
}
