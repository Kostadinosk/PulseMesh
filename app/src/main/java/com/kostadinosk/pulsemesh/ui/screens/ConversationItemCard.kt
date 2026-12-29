// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import com.kostadinosk.pulsemesh.ui.theme.LocalPulsePalette
import com.kostadinosk.pulsemesh.ui.theme.UnverifiedOnLight
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.raised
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
                    fontSize = (size.value * 0.36f).sp
                )
            }
        }
        if (showOnline && conversation?.isOnline == true && !conversation.isChannel && !conversation.isGroup) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(look.online)
                    .border(2.dp, look.base.last(), CircleShape)
            )
        }
    }
}

/** "10:42", "Yesterday" or "3 Dec". */
private fun listTime(timestamp: Long, language: String): String {
    if (timestamp <= 0L) return ""
    val then = Calendar.getInstance().apply { timeInMillis = timestamp }
    val day = Calendar.getInstance()
    fun sameDay() = then.get(Calendar.YEAR) == day.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR)
    if (sameDay()) return SimpleDateFormat("HH:mm", Locale.US).format(Date(timestamp))
    day.add(Calendar.DAY_OF_YEAR, -1)
    if (sameDay()) return AppStrings.tr(language, "Yesterday", "Χθες")
    return SimpleDateFormat("d MMM", if (language == "el") Locale.forLanguageTag("el") else Locale.US).format(Date(timestamp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationItemCard(
    conversation: ChatConversation,
    name: String,
    language: String,
    onClick: () -> Unit,
    onDeleteClick: (() -> Unit)? = null
) {
    val look = chatLook()
    val p = LocalPulsePalette.current
    val context = LocalContext.current
    val everyone = conversation.threadId == EVERYONE_THREAD
    // The public warning stands in for the preview only while the channel is empty.
    val emptyEveryone = everyone &&
        (conversation.lastMessageText.isBlank() || conversation.lastMessageText == EVERYONE_EMPTY_PREVIEW)
    val verified = remember(conversation.peerNodeId, conversation.safetyFingerprint, conversation.keyNotice) {
        !conversation.peerNodeId.isNullOrBlank() && DevicePreferences(context).isContactVerified(conversation.peerNodeId)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("conversation_card_${conversation.threadId}")
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .raised(look)
            .combinedClickable(onClick = onClick, onLongClick = { onDeleteClick?.invoke() })
            .heightIn(min = 68.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ChatAvatar(conversation, conversation.threadId, name, 48.dp, language, showOnline = true)
        Column(modifier = Modifier.weight(1f)) {
            Text(name, color = look.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = if (emptyEveryone) everyoneWarning(language) else conversation.lastMessageText,
                color = look.muted,
                fontSize = 14.sp,
                maxLines = if (emptyEveryone) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val time = if (emptyEveryone) "" else listTime(conversation.lastTimestamp, language)
            if (time.isNotEmpty()) Text(time, color = look.muted, fontSize = 12.sp, fontFamily = look.metaFont)
            if (conversation.unreadCount > 0) {
                Box(
                    modifier = Modifier.defaultMinSize(22.dp, 22.dp).sheen(look, CircleShape).clip(CircleShape).background(look.badge).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (conversation.unreadCount > 99) "99+" else "${conversation.unreadCount}",
                        color = look.onBadge,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = look.metaFont
                    )
                }
            }
            val isDm = !conversation.isChannel && !conversation.isGroup && conversation.safetyFingerprint.isNotBlank()
            val changed = conversation.keyNotice != KeyNotice.NONE
            if (isDm && (!verified || changed)) {
                Text(
                    text = if (changed) AppStrings.tr(language, "Key changed", "Νέο κλειδί")
                    else AppStrings.tr(language, "Unverified", "Μη επαληθευμένη"),
                    color = if (changed) p.red else if (p.isLight) UnverifiedOnLight else p.amber,
                    fontSize = 11.sp
                )
            }
        }
    }
}
