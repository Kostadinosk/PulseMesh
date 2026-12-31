// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.screens.chat.Delivery
import com.kostadinosk.pulsemesh.ui.screens.chat.deliveryOf
import com.kostadinosk.pulsemesh.ui.screens.chat.deliveryText
import com.kostadinosk.pulsemesh.ui.screens.chat.failure
import com.kostadinosk.pulsemesh.ui.screens.chat.warning
import com.kostadinosk.pulsemesh.viewmodel.waitsForKey
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.ChatConversation
import com.kostadinosk.pulsemesh.model.EVERYONE_EMPTY_PREVIEW
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.ui.theme.AvatarColors
import com.kostadinosk.pulsemesh.ui.theme.EveryoneAvatarColor
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.panelRow
import com.kostadinosk.pulsemesh.ui.theme.sheen
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.DevicePreferences
import java.text.SimpleDateFormat
import java.util.*

internal const val EVERYONE_THREAD = "channel_primary"

internal fun everyoneWarning(language: String) =
    AppStrings.tr(language, "Anyone with PulseMesh can read this", "Όποιος έχει το PulseMesh μπορεί να το διαβάσει")

/**
 * The name a chat is shown under. The node ID is left out, except when two chats would then have the same name:
 * that is how one tells them apart.
 */
internal fun chatName(conversation: ChatConversation, all: List<ChatConversation>, language: String): String {
    fun short(c: ChatConversation) = when {
        c.isGroup -> c.title.removeSuffix(" (${c.memberIds.size} nodes)")
        else -> c.title.removeSuffix(" (${c.peerNodeId})")
    }
    if (conversation.threadId == EVERYONE_THREAD) return AppStrings.tr(language, "Everyone", "Όλοι")
    val name = short(conversation)
    // Nobody but the public channel may be shown as "Everyone".
    val plain = java.text.Normalizer.normalize(name.trim(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase()
    if (plain == "everyone" || plain == "ολοι") {
        val id = conversation.peerNodeId?.takeIf { it.isNotBlank() } ?: conversation.threadId
        return if (conversation.title != name) conversation.title else "$name ($id)"
    }
    val taken = all.any { it.threadId != conversation.threadId && short(it).equals(name, ignoreCase = true) }
    return if (taken) conversation.title else name
}

@Composable
internal fun ChatAvatar(
    conversation: ChatConversation?,
    threadId: String,
    name: String,
    size: Dp,
    language: String,
    /** A phone radio has heard this person lately. */
    showOnline: Boolean = false
) {
    val look = chatLook()
    val color = if (threadId == EVERYONE_THREAD) EveryoneAvatarColor else AvatarColors[Math.floorMod(threadId.hashCode(), AvatarColors.size)]
    Box(modifier = Modifier.size(size)) {
        Box(
            modifier = Modifier.fillMaxSize().sheen(look, look.avatarShape).clip(look.avatarShape).background(color),
            contentAlignment = Alignment.Center
        ) {
            val icon = when {
                threadId == EVERYONE_THREAD -> Icons.Outlined.Group
                conversation?.isChannel == true -> Icons.Outlined.Lock
                conversation?.isGroup == true -> Icons.Outlined.Groups
                else -> null
            }
            if (icon != null) {
                val label = if (conversation?.isGroup == true && threadId != EVERYONE_THREAD) {
                    AppStrings.tr(language, "Group", "Ομάδα")
                } else null
                Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(size / 2))
            } else {
                Text(
                    text = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = with(LocalDensity.current) { (size * 0.39f).toSp() }
                )
            }
        }
        if (showOnline) {
            val dot = if (look.cut > 0.dp) RoundedCornerShape(2.dp) else CircleShape
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(1.dp, 1.dp)
                    .size(14.dp)
                    .clip(dot)
                    .background(look.ring)
                    .padding(2.5.dp)
                    .clip(dot)
                    .background(look.online)
                    .semantics { contentDescription = AppStrings.tr(language, "In reach", "Σε εμβέλεια") }
                    .testTag("in_reach_dot_$threadId")
            )
        }
    }
}

/** "10:42", "Yesterday", "Tue" or "3 Dec". */
private fun listTime(timestamp: Long, language: String): String {
    if (timestamp <= 0L) return ""
    val then = Calendar.getInstance().apply { timeInMillis = timestamp }
    val day = Calendar.getInstance()
    fun sameDay() = then.get(Calendar.YEAR) == day.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR)
    if (sameDay()) return SimpleDateFormat("HH:mm", Locale.US).format(Date(timestamp))
    day.add(Calendar.DAY_OF_YEAR, -1)
    if (sameDay()) return AppStrings.tr(language, "Yesterday", "Χθες")
    val locale = if (language == "el") Locale.forLanguageTag("el") else Locale.US
    repeat(5) {
        day.add(Calendar.DAY_OF_YEAR, -1)
        if (sameDay()) return SimpleDateFormat("EEE", locale).format(Date(timestamp))
    }
    return SimpleDateFormat("d MMM", locale).format(Date(timestamp))
}

/** What the list says about the newest message: [text], which may be cut short, and [state], which may not. */
internal data class LastMessage(val text: String, val state: String = "")

internal fun lastMessage(conversation: ChatConversation, name: String, language: String): LastMessage {
    fun tr(en: String, el: String) = AppStrings.tr(language, en, el)
    val packet = conversation.lastPacket
    if (packet == null) return LastMessage(
        when {
            !conversation.isEmpty || conversation.isChannel -> conversation.lastMessageText
            conversation.isGroup || conversation.safetyFingerprint.isNotBlank() -> tr("No messages yet", "Κανένα μήνυμα ακόμα")
            else -> tr("Their encryption key has not arrived yet", "Το κλειδί κρυπτογράφησής τους δεν έφτασε ακόμα")
        }
    )
    val what = packetPreview(packet, language)
    if (isCallEvent(packet)) return LastMessage(what)
    if (packet.isIncoming) {
        val several = conversation.isGroup || conversation.isChannel
        return LastMessage(if (several) "${packet.sourceCallsign}: $what" else what)
    }
    val delivery = deliveryOf(packet)
    val oneToOne = !conversation.isGroup && !conversation.isChannel
    return when {
        packet.isUnsent -> LastMessage(what)
        delivery == Delivery.NOT_SENT -> LastMessage(tr("Not sent: $what", "Δεν στάλθηκε: $what"))
        delivery == Delivery.WAITING && packet.waitsForKey() -> LastMessage(tr("Waiting for the encryption key", "Αναμονή για το κλειδί κρυπτογράφησης"))
        delivery == Delivery.WAITING && oneToOne -> LastMessage(tr("Waiting until $name can be reached", "Σε αναμονή μέχρι να βρεθεί: $name"))
        else -> LastMessage(tr("You: $what", "Εσείς: $what"), deliveryText(delivery, language).replaceFirstChar { it.uppercase() })
    }
}

internal fun isCallEvent(packet: MeshPacket): Boolean =
    packet.attachmentMime.equals("pulsemesh/call-event", ignoreCase = true) || packet.transport.equals("VOICE CALL", ignoreCase = true)

internal fun isVoiceMessage(packet: MeshPacket): Boolean =
    listOf("[[PM_VOICENOTE]]:", "[[PM_VOICEDROP]]:", "[[PM_AUDIO]]:").any { packet.content.startsWith(it) } ||
        packet.attachmentMime.startsWith("audio/pulsemesh", ignoreCase = true) || packet.attachmentName.startsWith("voice_note_", ignoreCase = true)

/** A message in one line of words. */
internal fun packetPreview(packet: MeshPacket, language: String): String {
    fun tr(en: String, el: String) = AppStrings.tr(language, en, el)
    val content = packet.content
    return when {
        packet.isUnsent -> tr("Message unsent", "Το μήνυμα αναιρέθηκε")
        isCallEvent(packet) -> content
        content.startsWith("[[PM_IMAGE]]:") || content.startsWith("[[PM_IMG]]:") -> {
            val caption = content.substringAfter("||", "").trim()
            if (caption.isBlank()) tr("Photo", "Φωτογραφία") else tr("Photo: $caption", "Φωτογραφία: $caption")
        }
        isVoiceMessage(packet) -> {
            val ms = packet.voiceDurationMs.takeIf { it > 0 }
                ?: content.takeIf { it.startsWith("[[PM_VOICENOTE]]:") }?.split(":", limit = 4)?.getOrNull(2)?.toLongOrNull()
            val length = ms?.let { ", %d:%02d".format(it / 60_000, it / 1000 % 60) }.orEmpty()
            tr("Voice message", "Φωνητικό μήνυμα") + length
        }
        content.startsWith("[[PM_FILE]]:") -> {
            val file = packet.attachmentName.ifBlank { content.removePrefix("[[PM_FILE]]:").substringBeforeLast(" (") }
            tr("File: $file", "Αρχείο: $file")
        }
        else -> content
    }
}

/** One chat: a row of the panel that holds all chats. [first] and [last] are its place in the panel. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ConversationItemCard(
    conversation: ChatConversation,
    name: String,
    language: String,
    onClick: () -> Unit,
    onDeleteClick: (() -> Unit)? = null,
    first: Boolean = true,
    last: Boolean = true,
    inReach: Boolean = false
) {
    val look = chatLook()
    val context = LocalContext.current
    val everyone = conversation.threadId == EVERYONE_THREAD
    // The public warning stands in for the preview only while the channel is empty.
    val emptyEveryone = everyone && conversation.lastPacket == null &&
        (conversation.lastMessageText.isBlank() || conversation.lastMessageText == EVERYONE_EMPTY_PREVIEW)
    val verified = remember(conversation.peerNodeId, conversation.safetyFingerprint, conversation.keyNotice) {
        !conversation.peerNodeId.isNullOrBlank() && DevicePreferences(context).isContactVerified(conversation.peerNodeId)
    }
    val message = remember(conversation, name, language) {
        if (emptyEveryone) LastMessage(everyoneWarning(language)) else lastMessage(conversation, name, language)
    }
    val unread = conversation.unreadCount > 0

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PanelMargin)
            .panelRow(look, first, last)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("conversation_card_${conversation.threadId}")
                .combinedClickable(
                    onClick = onClick,
                    onLongClickLabel = AppStrings.tr(language, "delete options", "επιλογές διαγραφής"),
                    onLongClick = { onDeleteClick?.invoke() }
                )
                .heightIn(min = 73.dp)
                .padding(horizontal = 15.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            ChatAvatar(conversation, conversation.threadId, name, 48.dp, language, showOnline = inReach)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        name, color = look.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline()
                    )
                    val isDm = !conversation.isChannel && !conversation.isGroup && conversation.safetyFingerprint.isNotBlank()
                    val changed = conversation.keyNotice != KeyNotice.NONE
                    if (isDm && (!verified || changed)) {
                        Text(
                            text = if (changed) AppStrings.tr(language, "Key changed", "Νέο κλειδί")
                            else AppStrings.tr(language, "Unverified", "Μη επαληθευμένη"),
                            color = if (changed) look.failure else look.warning,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.alignByBaseline()
                        )
                    }
                }
                Row {
                    val color = if (unread) look.ink else look.muted
                    val weight = if (unread) FontWeight.SemiBold else FontWeight.Normal
                    Text(
                        text = message.text.replace('\n', ' ') + if (message.state.isNotEmpty() && message.text.lastOrNull()?.isLetterOrDigit() == true) "." else "",
                        color = color, fontSize = 14.5.sp, fontWeight = weight,
                        maxLines = if (emptyEveryone) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (message.state.isNotEmpty()) Text(
                        message.state, color = color, fontSize = 14.5.sp, fontWeight = weight, maxLines = 1,
                        modifier = Modifier.padding(start = 4.dp).testTag("conversation_state_${conversation.threadId}")
                    )
                }
            }
            val time = if (emptyEveryone || conversation.isEmpty) "" else listTime(conversation.lastTimestamp, language)
            if (time.isNotEmpty() || unread) Column(
                modifier = Modifier.align(Alignment.Top).padding(top = 8.dp),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (time.isNotEmpty()) Text(time, color = if (unread) look.accent else look.muted, fontSize = 12.5.sp, lineHeight = 15.sp, fontFamily = look.metaFont)
                if (unread) {
                    val count = if (conversation.unreadCount > 99) "99+" else "${conversation.unreadCount}"
                    val label = AppStrings.tr(language, "$count unread", "$count μη αναγνωσμένα")
                    Box(
                        modifier = Modifier.defaultMinSize(21.dp, 21.dp).clip(CircleShape).background(look.badge).padding(horizontal = 6.dp)
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(count, color = look.onBadge, fontSize = 12.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics {})
                    }
                }
            }
        }
        if (!first) Hairline(77.dp)
    }
}

@Composable
private fun RowsPreview(lang: String) = PulseMeshTheme {
    val rows = listOf(
        ChatConversation(threadId = EVERYONE_THREAD, title = "Everyone", isChannel = true, isEncrypted = false, isEmpty = true),
        ChatConversation("dm_1", "Maria (0x1111)", isChannel = false, isEncrypted = true, peerNodeId = "0x1111", lastMessageText = "See you at the north gate", unreadCount = 2)
    )
    Column { rows.forEachIndexed { i, c -> ConversationItemCard(c, chatName(c, rows, lang), lang, {}, first = i == 0, last = i == rows.lastIndex, inReach = i == 1) } }
}

@Preview(name = "Chat rows, English")
@Composable
private fun PreviewChatRows() = RowsPreview("en")

@Preview(name = "Chat rows, Greek")
@Composable
private fun PreviewChatRowsGreek() = RowsPreview("el")
