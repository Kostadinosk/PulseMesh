// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatListFilter
import com.kostadinosk.pulsemesh.ui.screens.chat.InConversationSearchBar
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.ChatConversation
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationItemCard(
    conversation: ChatConversation,
    isSimpleMode: Boolean = false,
    onClick: () -> Unit,
    onDeleteClick: (() -> Unit)? = null
) {
    val p = LocalPulsePalette.current
    val cardShape = tacticalCardShape(isSimpleMode, p.isOriginal, p.isAero)
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val timeString = remember(conversation.lastTimestamp) {
        if (conversation.lastTimestamp > 0) timeFormat.format(Date(conversation.lastTimestamp)) else ""
    }

    Surface(
        color = if (p.isAero) Color.Transparent else p.card,
        shape = cardShape,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            when {
                conversation.isGroup -> p.cyan.copy(alpha = 0.6f)
                conversation.isPinned -> p.emerald.copy(alpha = 0.45f)
                else -> p.border
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .aeroGlassPanel(p, cornerRadius = 22.dp)
            .combinedClickable(
                onClick = { onClick() },
                onLongClick = { onDeleteClick?.invoke() }
            )
            .testTag("conversation_card_${conversation.threadId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Avatar Circle (glossy 3D orb badge in Frutiger Aero)
            Box(
                modifier = Modifier.size(44.dp),
                contentAlignment = Alignment.Center
            ) {
                if (p.isAero) {
                    val badgeIcon = when {
                        conversation.isGroup -> Icons.Default.Groups
                        conversation.isChannel -> if (conversation.isEncrypted) Icons.Default.Lock else Icons.Default.Public
                        else -> Icons.Default.Person
                    }
                    val badgeAccent = when {
                        conversation.isGroup -> p.cyan
                        conversation.isChannel -> if (conversation.isEncrypted) p.emerald else p.cyan
                        else -> p.emerald
                    }
                    AeroGlossBadgeIcon(
                        imageVector = badgeIcon,
                        accentColor = badgeAccent,
                        contentDescription = conversation.title,
                        badgeSize = 44.dp,
                        iconSize = 22.dp,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    conversation.isGroup -> p.cyanDim
                                    conversation.isChannel -> p.surfaceVariant
                                    else -> p.emeraldDim
                                }
                            )
                            .border(
                                1.dp,
                                when {
                                    conversation.isGroup -> p.cyan
                                    conversation.isEncrypted -> p.emerald
                                    else -> p.cyan
                                },
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            conversation.isGroup -> {
                                Icon(
                                    imageVector = Icons.Default.Groups,
                                    contentDescription = "Group Icon",
                                    tint = p.cyan,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            conversation.isChannel -> {
                                Icon(
                                    imageVector = if (conversation.isEncrypted) Icons.Default.Lock else Icons.Default.Public,
                                    contentDescription = "Channel Icon",
                                    tint = if (conversation.isEncrypted) p.emerald else p.cyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            else -> {
                                val initials = deriveAvatarInitials(conversation.title, conversation.peerNodeId)
                                Text(
                                    text = initials,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.SansSerif,
                                        color = p.emerald
                                    )
                                )
                            }
                        }
                    }
                }

                // Online status badge on avatar
                if (conversation.isOnline && !conversation.isChannel) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(p.emerald)
                            .border(1.dp, p.background, CircleShape)
                            .align(Alignment.BottomEnd)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Conversation Details
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = conversation.title,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = p.textPrimary
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (conversation.isEncrypted) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "E2EE",
                                tint = if (conversation.isGroup) p.cyan else p.emerald,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (conversation.unreadCount > 0) {
                            Surface(
                                color = p.emerald,
                                shape = CircleShape
                            ) {
                                Text(
                                    text = if (conversation.unreadCount > 99) "99+" else "${conversation.unreadCount}",
                                    color = if (p.isLight || p.isAero) Color.White else Color.Black,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(
                            text = timeString,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = p.textSecondary
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = conversation.lastMessageText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.textSecondary
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    if (conversation.isGroup) {
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            Text(
                                text = "${conversation.memberIds.size} NODES",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.cyan
                                ),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    } else if (!isSimpleMode && conversation.safetyFingerprint.isNotBlank()) {
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            Text(
                                text = conversation.safetyFingerprint,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.emerald
                                ),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    } else if (conversation.isEncrypted && !conversation.isPinned) {
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            Text(
                                text = "E2EE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.emerald
                                ),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    } else if (conversation.isPinned) {
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            Text(
                                text = if (conversation.isEncrypted) "AES-256" else "PUBLIC",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (conversation.isEncrypted) p.emerald else p.cyan
                                ),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
