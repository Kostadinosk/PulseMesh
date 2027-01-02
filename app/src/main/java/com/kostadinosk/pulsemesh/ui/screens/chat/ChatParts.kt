// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.FailureOnLight
import com.kostadinosk.pulsemesh.ui.theme.FailureOnDark
import com.kostadinosk.pulsemesh.mesh.PeerProximity
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.ui.theme.ChatLook
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.UnverifiedOnLight
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.danger
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.ui.theme.pressable
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/** Text of a warning, readable on light and dark surfaces. */
internal val ChatLook.warning: Color get() = if (isDark) amber else UnverifiedOnLight

/** Text of something that failed or deletes. The fill of a red button is too dark for text on a dark surface. */
internal val ChatLook.failure: Color get() = if (isDark) FailureOnDark else FailureOnLight

/** How far a message of this phone got. The chat list and the open chat use the same words. */
internal enum class Delivery { NOT_SENT, WAITING, SENT, ON_ITS_WAY, RECEIVED, READ }

internal fun deliveryOf(packet: MeshPacket): Delivery {
    val status = packet.deliveryStatus.trim().uppercase()
    return when {
        isKeyPending(packet) || status == "NOT_SENT" || status == "FAILED" -> Delivery.NOT_SENT
        status == "READ" -> Delivery.READ
        packet.isDelivered || status == "RECEIVED" || status == "DELIVERED" -> Delivery.RECEIVED
        // No route yet: the message is kept on this phone.
        status == "QUEUED" -> Delivery.WAITING
        // The relay or the phone of someone else holds it for the recipient.
        status == "RELAYED" -> Delivery.ON_ITS_WAY
        else -> Delivery.SENT
    }
}

internal fun isKeyPending(packet: MeshPacket): Boolean =
    packet.transport == "ECDH KEY PENDING" || packet.rawHexBadge.contains("KEY EXCHANGE PENDING")

internal fun deliveryText(delivery: Delivery, lang: String): String = when (delivery) {
    Delivery.NOT_SENT -> tr(lang, "not sent", "δεν στάλθηκε")
    Delivery.WAITING -> tr(lang, "waiting", "σε αναμονή")
    Delivery.SENT -> tr(lang, "sent", "στάλθηκε")
    Delivery.ON_ITS_WAY -> tr(lang, "on its way", "καθ' οδόν")
    Delivery.RECEIVED -> tr(lang, "received", "παραδόθηκε")
    Delivery.READ -> tr(lang, "read", "διαβάστηκε")
}

internal fun throughPhones(count: Int, lang: String): String =
    if (count == 1) tr(lang, "through 1 phone", "μέσω 1 κινητού") else tr(lang, "through $count phones", "μέσω $count κινητών")

/** "In reach, Bluetooth". [node] is null for someone no radio of this phone has heard lately. */
internal fun reachLine(node: MeshNode?, lang: String): String {
    if (node == null) return tr(lang, "Not in reach", "Εκτός εμβέλειας")
    val wifi = PeerProximity.hasWifiLink(node.transports)
    val bluetooth = node.transports.any { "BLE" in it.uppercase() || "L2CAP" in it.uppercase() || "GATT" in it.uppercase() }
    val inReach = tr(lang, "In reach", "Σε εμβέλεια")
    return when {
        node.hopCount > 1 -> "$inReach, ${throughPhones(node.hopCount - 1, lang)}"
        wifi && bluetooth -> tr(lang, "$inReach, Bluetooth and Wi-Fi", "$inReach, Bluetooth και Wi-Fi")
        wifi -> tr(lang, "$inReach, Wi-Fi", "$inReach, Wi-Fi")
        bluetooth -> tr(lang, "$inReach, Bluetooth", "$inReach, Bluetooth")
        else -> inReach
    }
}

internal enum class ButtonKind { MAIN, PLAIN, RED }

/** A wide button of the chosen style, 50 dp high or as high as its text needs. */
@Composable
internal fun WideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.MAIN,
    enabled: Boolean = true,
    icon: ImageVector? = null
) {
    val look = chatLook()
    val color = when (kind) {
        ButtonKind.MAIN -> look.onFill
        ButtonKind.PLAIN -> look.ink
        ButtonKind.RED -> Color.White
    }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.5f)
            .then(
                when (kind) {
                    ButtonKind.MAIN -> Modifier.glossy(look)
                    ButtonKind.PLAIN -> Modifier.pressable(look, look.shape)
                    ButtonKind.RED -> Modifier.danger(look, look.shape)
                }
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Text(text, color = color, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

/** A dialog in the chosen style. The buttons are under each other when the text is large, so none is cut off. */
@Composable
internal fun ChatDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissText: String,
    confirm: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val look = chatLook()
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        containerColor = look.nav.compositeOver(look.base.last()),
        titleContentColor = look.ink,
        textContentColor = look.muted,
        shape = look.panelShape,
        title = {
            ChatTypography { Text(title, color = look.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }) }
        },
        text = {
            ChatTypography {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )
            }
        },
        confirmButton = {
            ChatTypography {
                if (confirm != null) confirm() else WideButton(dismissText, onDismiss, kind = ButtonKind.PLAIN)
            }
        },
        dismissButton = if (confirm == null) null else {
            { ChatTypography { WideButton(dismissText, onDismiss, kind = ButtonKind.PLAIN) } }
        }
    )
}

@Composable
internal fun DialogText(text: String, color: Color = chatLook().muted) = Text(text, color = color, fontSize = 15.sp, lineHeight = 21.sp)

/** A text field inside a dialog or panel. */
@Composable
internal fun ChatField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    prefix: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default
) {
    val look = chatLook()
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 14.sp) },
        placeholder = placeholder?.let { { Text(it, color = look.muted, fontSize = 15.sp) } },
        prefix = prefix?.let { { Text(it, color = look.accent, fontWeight = FontWeight.Bold) } },
        singleLine = true,
        keyboardOptions = keyboardOptions,
        shape = look.shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = look.accent, unfocusedBorderColor = look.muted.copy(alpha = 0.6f),
            focusedLabelColor = look.accent, unfocusedLabelColor = look.muted, cursorColor = look.accent,
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedTextColor = look.ink, unfocusedTextColor = look.ink
        ),
        modifier = modifier.fillMaxWidth()
    )
}

/** One line above the message field or under the header: what is being answered, edited, pinned or sent. */
@Composable
internal fun ChatStrip(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = chatLook().accent,
    maxLines: Int = 1,
    closeLabel: String? = null,
    onClose: () -> Unit = {}
) {
    val look = chatLook()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .raised(look)
            .heightIn(min = 44.dp)
            .padding(start = 14.dp, end = if (closeLabel == null) 14.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            text, color = look.ink, fontSize = 14.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp)
        )
        if (closeLabel != null) IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, contentDescription = closeLabel, tint = look.muted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun PartsPreview(lang: String) = PulseMeshTheme {
    ChatTypography {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ChatStrip(Icons.Outlined.PushPin, tr(lang, "Meet at the bridge", "Συνάντηση στη γέφυρα"))
            WideButton(tr(lang, "Add a person", "Προσθήκη ατόμου"), {})
            WideButton(tr(lang, "Got it", "Εντάξει"), {}, kind = ButtonKind.PLAIN)
            Box { WideButton(tr(lang, "Delete", "Διαγραφή"), {}, kind = ButtonKind.RED) }
        }
    }
}

@Preview(name = "Chat parts, English")
@Composable
private fun PreviewChatParts() = PartsPreview("en")

@Preview(name = "Chat parts, Greek")
@Composable
private fun PreviewChatPartsGreek() = PartsPreview("el")
