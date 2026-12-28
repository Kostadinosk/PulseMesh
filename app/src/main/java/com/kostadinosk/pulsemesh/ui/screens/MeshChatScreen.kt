// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.util.AppStrings.tr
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
import androidx.compose.material.icons.outlined.Call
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
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.ui.components.KeyChangeNotice
import com.kostadinosk.pulsemesh.viewmodel.unknownContactText
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.kostadinosk.pulsemesh.model.GroupRequest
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

/** The badge of a file that went without encryption (see MessageBubble). */
private val PLAIN_FILE_BADGE = Regex(""" \| (NOT ENCRYPTED \| )?FILE [^|]*]$""")

internal fun deriveAvatarInitials(displayName: String, fallbackNodeId: String?): String =
    com.kostadinosk.pulsemesh.ui.screens.chat.ChatAvatarHelper.deriveInitials(displayName, fallbackNodeId)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeshChatScreen(
    state: MeshUiState,
    onSendMessage: (String) -> Unit,
    onBroadcastGpsPin: () -> Unit,
    onSelectThread: (String) -> Unit = {},
    onBackToList: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit = {},
    onStartCall: (com.kostadinosk.pulsemesh.model.MeshNode) -> Unit = {},
    onRotateKeys: () -> Unit = {},
    onCreateGroup: (String, List<String>) -> Unit = { _, _ -> },
    onVerifyFingerprint: (String) -> Unit = {},
    onPlayVoiceClip: (String) -> Unit = {},
    onSendPhoto: (Bitmap, String) -> Unit = { _, _ -> },
    onSendTacticalSnap: () -> Unit = {},
    onRetrySendPacket: (MeshPacket) -> Unit = {},
    onConnectByUsername: (String, (Boolean, String) -> Unit) -> Unit = { _, _ -> },
    onSendQuickStatus: (com.kostadinosk.pulsemesh.model.QuickStatusCode) -> Unit = {},
    onToggleQuickStatusVoice: () -> Unit = {},
    onSendReaction: (String, String) -> Unit = { _, _ -> },
    onTogglePinMessage: (String, String) -> Unit = { _, _ -> },
    onSetThreadBurnTtl: (String, Int) -> Unit = { _, _ -> },
    onOpenWebPortal: () -> Unit = {},
    onStartReply: (MeshPacket) -> Unit = {},
    onClearReply: () -> Unit = {},
    onStartEdit: (MeshPacket) -> Unit = {},
    onClearEdit: () -> Unit = {},
    onCommitEdit: (String, String, String) -> Unit = { _, _, _ -> },
    onUnsendMessage: (String) -> Unit = {},
    onTypingChanged: (Boolean) -> Unit = {},
    onSearchActiveThread: (String) -> Unit = {},
    onSendFileBytes: (String, String, ByteArray) -> Unit = { _, _, _ -> },
    onPauseFileTransfer: (String) -> Unit = {},
    onResumeFileTransfer: (String) -> Unit = {},
    onAddGroupMember: (String, String) -> Unit = { _, _ -> },
    onRemoveGroupMember: (String, String) -> Unit = { _, _ -> },
    onToggleGroupAdmin: (String, String) -> Unit = { _, _ -> },
    onRotateGroupKey: (String) -> Unit = {},
    onBuildGroupInviteQr: (String) -> String = { "" },
    onSendVoiceNoteClip: (ByteArray, Long) -> Unit = { _, _ -> },
    onStartVoiceNoteRecording: () -> Unit = {},
    onLockVoiceNoteRecording: () -> Unit = {},
    onCancelVoiceNoteRecording: () -> Unit = {},
    onFinishVoiceNoteRecording: () -> Unit = {},
    onTogglePlayVoiceNote: (packetId: String, content: String, speed: Float) -> Unit = { _, content, _ -> onPlayVoiceClip(content) },
    onSeekVoiceNote: (packetId: String, fraction: Float) -> Unit = { _, _ -> },
    onLoadOlder: () -> Unit = {},
    onSetVoiceNoteSpeed: (Float) -> Unit = {},
    onOpenSafetyNumber: (String, String) -> Unit = { _, _ -> },
    onConnectPeerViaWifi: (String) -> Unit = {},
    onDeleteThread: (String) -> Unit = {},
    onLeaveAndDeleteGroup: (String) -> Unit = {},
    onDismissFirstRunGuide: () -> Unit = {},
    onDeleteMessageForMe: (String) -> Unit = {},
    onAcceptGroupRequest: (GroupRequest) -> Unit = {},
    onDeclineGroupRequest: (GroupRequest, Boolean) -> Unit = { _, _ -> },
    onKeepGroupMember: (String, String) -> Unit = { _, _ -> },
    onGroupCodeShown: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    /** SOS in the header of an open chat; null where the chat list with its SOS is also on screen. */
    onOpenSos: (() -> Unit)? = null,
    onOpenConnectHub: (() -> Unit)? = null,
    /** False when the caller has already painted the chat background behind the bars too. */
    drawBackground: Boolean = true
) = ChatTypography {
    if (state.selectedThreadId == null) {
        ConversationListView(
            state = state,
            onSelectThread = onSelectThread,
            onBroadcastGpsPin = onBroadcastGpsPin,
            onSearchQueryChange = onSearchQueryChange,
            onCreateGroup = onCreateGroup,
            onConnectByUsername = onConnectByUsername,
            onSendQuickStatus = onSendQuickStatus,
            onToggleQuickStatusVoice = onToggleQuickStatusVoice,
            onOpenWebPortal = onOpenWebPortal,
            onDeleteThread = onDeleteThread,
            onLeaveAndDeleteGroup = onLeaveAndDeleteGroup,
            onDismissFirstRunGuide = onDismissFirstRunGuide,
            onAcceptGroupRequest = onAcceptGroupRequest,
            onDeclineGroupRequest = onDeclineGroupRequest,
            onRemoveGroupMember = onRemoveGroupMember,
            onKeepGroupMember = onKeepGroupMember,
            onOpenConnectHub = onOpenConnectHub,
            drawBackground = drawBackground,
            modifier = modifier
        )
    } else {
        ConversationThreadView(
            state = state,
            threadId = state.selectedThreadId,
            onBackToList = onBackToList,
            onSendMessage = onSendMessage,
            onBroadcastGpsPin = onBroadcastGpsPin,
            onStartCall = onStartCall,
            onRotateKeys = onRotateKeys,
            onVerifyFingerprint = onVerifyFingerprint,
            onPlayVoiceClip = onPlayVoiceClip,
            onSendPhoto = onSendPhoto,
            onSendTacticalSnap = onSendTacticalSnap,
            onRetrySendPacket = onRetrySendPacket,
            onSendReaction = onSendReaction,
            onTogglePinMessage = onTogglePinMessage,
            onSetThreadBurnTtl = onSetThreadBurnTtl,
            onStartReply = onStartReply,
            onClearReply = onClearReply,
            onStartEdit = onStartEdit,
            onClearEdit = onClearEdit,
            onCommitEdit = onCommitEdit,
            onUnsendMessage = onUnsendMessage,
            onTypingChanged = onTypingChanged,
            onSearchActiveThread = onSearchActiveThread,
            onSendFileBytes = onSendFileBytes,
            onPauseFileTransfer = onPauseFileTransfer,
            onResumeFileTransfer = onResumeFileTransfer,
            onAddGroupMember = onAddGroupMember,
            onRemoveGroupMember = onRemoveGroupMember,
            onToggleGroupAdmin = onToggleGroupAdmin,
            onRotateGroupKey = onRotateGroupKey,
            onBuildGroupInviteQr = onBuildGroupInviteQr,
            onGroupCodeShown = onGroupCodeShown,
            onSendVoiceNoteClip = onSendVoiceNoteClip,
            onStartVoiceNoteRecording = onStartVoiceNoteRecording,
            onLockVoiceNoteRecording = onLockVoiceNoteRecording,
            onCancelVoiceNoteRecording = onCancelVoiceNoteRecording,
            onFinishVoiceNoteRecording = onFinishVoiceNoteRecording,
            onTogglePlayVoiceNote = onTogglePlayVoiceNote,
            onSeekVoiceNote = onSeekVoiceNote,
            onLoadOlder = onLoadOlder,
            onSetVoiceNoteSpeed = onSetVoiceNoteSpeed,
            onOpenSafetyNumber = onOpenSafetyNumber,
            onConnectPeerViaWifi = onConnectPeerViaWifi,
            onDeleteThread = onDeleteThread,
            onLeaveAndDeleteGroup = onLeaveAndDeleteGroup,
            onDeleteMessageForMe = onDeleteMessageForMe,
            onOpenSos = onOpenSos,
            drawBackground = drawBackground,
            modifier = modifier
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ConversationListView(
    state: MeshUiState,
    onSelectThread: (String) -> Unit,
    onBroadcastGpsPin: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCreateGroup: (String, List<String>) -> Unit,
    onConnectByUsername: (String, (Boolean, String) -> Unit) -> Unit = { _, _ -> },
    onSendQuickStatus: (com.kostadinosk.pulsemesh.model.QuickStatusCode) -> Unit = {},
    onToggleQuickStatusVoice: () -> Unit = {},
    onOpenWebPortal: () -> Unit = {},
    onDeleteThread: (String) -> Unit = {},
    onLeaveAndDeleteGroup: (String) -> Unit = {},
    onDismissFirstRunGuide: () -> Unit = {},
    onAcceptGroupRequest: (GroupRequest) -> Unit = {},
    onDeclineGroupRequest: (GroupRequest, Boolean) -> Unit = { _, _ -> },
    onRemoveGroupMember: (String, String) -> Unit = { _, _ -> },
    onKeepGroupMember: (String, String) -> Unit = { _, _ -> },
    onOpenConnectHub: (() -> Unit)? = null,
    drawBackground: Boolean = true,
    modifier: Modifier = Modifier
) {
    val p = LocalPulsePalette.current
    val look = chatLook()
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)

    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }
    var manualMemberNodeId by remember { mutableStateOf("") }
    val selectedMemberIds = remember { mutableStateMapOf<String, Boolean>() }

    var showConnectUsernameDialog by remember { mutableStateOf(false) }
    var connectUsernameInput by remember { mutableStateOf("") }
    var connectFeedbackText by remember { mutableStateOf("") }
    var connectFeedbackSuccess by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var showNewChatMenu by remember { mutableStateOf(false) }
    var isQuickStatusExpanded by remember { mutableStateOf(false) }
    var pendingDeleteConversation by remember { mutableStateOf<ChatConversation?>(null) }

    val discoveredPeers = remember(state.nodes) {
        state.nodes.filter { !it.isSelf }
    }

    var selectedFilter by remember { mutableStateOf(ChatListFilter.ALL) }
    val nearbyNodeIds = remember(state.nodes) {
        state.nodes.filter { !it.isSelf }.map { it.id }.toSet()
    }
    val matchingMessageThreadIds = remember(state.packets, state.searchQuery) {
        val q = state.searchQuery.trim().lowercase()
        if (q.isBlank()) emptySet<String>()
        else state.packets.filter { pkt ->
            pkt.content.lowercase().contains(q) || pkt.sourceCallsign.lowercase().contains(q)
        }.flatMap { pkt ->
            listOf("channel_primary", "dm_${pkt.sourceId}", "dm_${pkt.destId}", pkt.destId)
        }.toSet()
    }
    val filteredConversations = remember(state.conversations, state.searchQuery, selectedFilter, nearbyNodeIds, matchingMessageThreadIds) {
        val queryFiltered = if (state.searchQuery.isBlank()) {
            state.conversations
        } else {
            val q = state.searchQuery.trim().lowercase()
            state.conversations.filter {
                it.title.lowercase().contains(q) ||
                    it.lastMessageText.lowercase().contains(q) ||
                    (it.peerNodeId?.lowercase()?.contains(q) == true) ||
                    (it.groupId?.lowercase()?.contains(q) == true) ||
                    matchingMessageThreadIds.contains(it.threadId)
            }
        }
        when (selectedFilter) {
            ChatListFilter.ALL -> queryFiltered
            ChatListFilter.UNREAD -> queryFiltered.filter { it.unreadCount > 0 }
            ChatListFilter.NEARBY_MESH -> queryFiltered.filter { it.isPinned || (it.peerNodeId != null && nearbyNodeIds.contains(it.peerNodeId)) }
            ChatListFilter.GROUPS -> queryFiltered.filter { it.isGroup }
        }
    }

    val pinnedChannels = filteredConversations.filter { it.isPinned && !it.isGroup }
    val groupConversations = filteredConversations.filter { it.isGroup }
    val directMessages = filteredConversations.filter { !it.isPinned && !it.isGroup }
    val showSearchControls = showFilters || selectedFilter != ChatListFilter.ALL
    val everyoneFirst = filteredConversations.sortedByDescending { it.threadId == EVERYONE_THREAD }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (drawBackground) Modifier.chatBackground(look) else Modifier)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .navigationBarsPadding()
            .testTag("conversation_list_view")
    ) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = {
                    Text(
                        com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Search chats and people", "Αναζήτηση συνομιλιών και ατόμων"),
                        color = look.muted,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = look.muted) },
                trailingIcon = {
                    Row {
                        if (state.searchQuery.isNotBlank()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = tr(state.appLanguage, "Clear Search", "Καθαρισμός αναζήτησης"), tint = look.muted)
                            }
                        }
                        IconButton(
                            onClick = {
                                if (showSearchControls) {
                                    showFilters = false
                                    selectedFilter = ChatListFilter.ALL
                                } else {
                                    showFilters = true
                                }
                            },
                            modifier = Modifier.testTag("chat_search_toggle_button")
                        ) {
                            Icon(
                                Icons.Default.FilterList,
                                contentDescription = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Filter chats", "Φίλτρα συνομιλιών"),
                                tint = if (showSearchControls) look.accent else look.muted
                            )
                        }
                    }
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = look.accent,
                    unfocusedBorderColor = look.line,
                    focusedContainerColor = look.panel,
                    unfocusedContainerColor = look.panel,
                    focusedTextColor = look.ink,
                    unfocusedTextColor = look.ink
                ),
                shape = look.shape,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_search_bar")
            )

            if (showSearchControls) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val unreadTotal = state.conversations.count { it.unreadCount > 0 }
                    val nearbyTotal = state.conversations.count { it.isPinned || (it.peerNodeId != null && nearbyNodeIds.contains(it.peerNodeId)) }
                    ChatListFilter.entries.forEach { filter ->
                        val isSel = selectedFilter == filter
                        val suffix = when (filter) {
                            ChatListFilter.UNREAD -> if (unreadTotal > 0) " ($unreadTotal)" else ""
                            ChatListFilter.NEARBY_MESH -> if (nearbyTotal > 0) " ($nearbyTotal)" else ""
                            else -> ""
                        }
                        Surface(
                            color = if (isSel) p.emerald.copy(alpha = 0.18f) else p.surfaceVariant,
                            shape = RoundedCornerShape(50),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) p.emerald else p.border),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { selectedFilter = filter }
                                .testTag("chat_filter_${filter.name.lowercase()}")
                        ) {
                            Text(
                                text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, filter.labelEn, filter.labelEl) + suffix,
                                color = if (isSel) p.emerald else p.textSecondary,
                                fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .clip(look.sheetShape)
                .background(look.panel)
                .border(look.borderWidth, if (look.borderWidth > 0.dp) look.line else Color.Transparent, look.sheetShape)
                .testTag("conversation_list_lazy"),
            contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)
        ) {
            items(state.groupRequests, key = { "request_${it.group.groupId}_${it.senderId}" }) { request ->
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    com.kostadinosk.pulsemesh.ui.screens.chat.GroupRequestCard(
                        request = request,
                        language = state.appLanguage,
                        onAccept = { onAcceptGroupRequest(request) },
                        onDecline = { ignore -> onDeclineGroupRequest(request, ignore) }
                    )
                }
            }
            val gone = state.meshGroups.flatMap { group -> group.log.seemsGone.map { group to it } }
            items(gone, key = { "left_${it.first.groupId}_${it.second}" }) { (group, member) ->
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    com.kostadinosk.pulsemesh.ui.screens.chat.GroupLeaveCard(
                        groupName = group.groupName,
                        memberId = member,
                        language = state.appLanguage,
                        onRemove = { onRemoveGroupMember(group.groupId, member) },
                        onKeep = { onKeepGroupMember(group.groupId, member) }
                    )
                }
            }

            items(everyoneFirst, key = { it.threadId }) { convo ->
                ConversationItemCard(
                    conversation = convo,
                    name = chatName(convo, state.conversations, state.appLanguage),
                    language = state.appLanguage,
                    onClick = { onSelectThread(convo.threadId) },
                    onDeleteClick = { pendingDeleteConversation = convo }
                )
            }

            if (state.showFirstRunGuide && state.searchQuery.isBlank()) {
                item(key = "first_run_guide") {
                    val hasSentMessage = state.packets.any { !it.isIncoming && it.type == com.kostadinosk.pulsemesh.model.PacketType.TEXT }
                    val hasContact = directMessages.isNotEmpty() || groupConversations.isNotEmpty()
                    Box(modifier = Modifier.padding(horizontal = 12.dp)) { FirstRunGuideCard(
                        language = state.appLanguage,
                        callsign = state.operatorCallsign,
                        hasContact = hasContact,
                        hasSentMessage = hasSentMessage,
                        onAddContact = { showConnectUsernameDialog = true },
                        onDismiss = onDismissFirstRunGuide
                    ) }
                }
            }

            // Single concise empty-state hint when no direct/group chats exist yet
            if (directMessages.isEmpty() && groupConversations.isEmpty() && state.searchQuery.isBlank()) {
                item(key = "empty_peer_quick_connect") {
                    Surface(
                        color = p.card,
                        shape = cardShape,
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .testTag("chat_zero_peer_connect_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = com.kostadinosk.pulsemesh.util.AppStrings.tr(
                                    state.appLanguage,
                                    "No direct chats yet",
                                    "Δεν υπάρχουν ιδιωτικές συνομιλίες ακόμα"
                                ),
                                color = p.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = com.kostadinosk.pulsemesh.util.AppStrings.tr(
                                    state.appLanguage,
                                    "Nearby phones appear automatically over Bluetooth & Wi-Fi. Tap New chat to message a friend anywhere.",
                                    "Κοντινά τηλέφωνα εμφανίζονται αυτόματα μέσω Bluetooth & Wi-Fi. Πατήστε Νέα συνομιλία για φίλους σε απόσταση."
                                ),
                                color = p.textSecondary,
                                fontSize = 12.sp
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onBroadcastGpsPin,
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("ping_mesh_now_button")
                                ) {
                                    Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Scan Nearby", "Σάρωση"),
                                        fontSize = 12.sp
                                    )
                                }
                                OutlinedButton(
                                    onClick = onOpenWebPortal,
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "iPhone / Web",
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Collapsible Quick Status (kept 1 tap away without cluttering the chat list)
            item(key = "quick_status_strip") {
                val isGreek = state.appLanguage == "el"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = { isQuickStatusExpanded = !isQuickStatusExpanded },
                        color = p.surfaceVariant,
                        shape = RoundedCornerShape(20.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                        modifier = Modifier.testTag("quick_status_expand_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (isQuickStatusExpanded) Icons.Default.ExpandLess else Icons.Default.Bolt,
                                contentDescription = null,
                                tint = p.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = tr(state.appLanguage, "Quick Status", "Ταχεία Κατάσταση"),
                                color = p.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (isQuickStatusExpanded) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                onClick = onToggleQuickStatusVoice,
                                color = if (state.quickStatusVoiceEnabled) p.emeraldDim else p.surfaceVariant,
                                shape = RoundedCornerShape(16.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (state.quickStatusVoiceEnabled) p.emerald else p.border
                                ),
                                modifier = Modifier.testTag("quick_status_voice_toggle")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (state.quickStatusVoiceEnabled) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                                        contentDescription = tr(state.appLanguage, "Voice Status Announcement", "Εκφώνηση κατάστασης"),
                                        tint = if (state.quickStatusVoiceEnabled) p.emerald else p.textMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (state.quickStatusVoiceEnabled) tr(state.appLanguage, "Voice On", "Φωνή ON") else tr(state.appLanguage, "Voice", "Φωνή"),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (state.quickStatusVoiceEnabled) p.emerald else p.textSecondary
                                    )
                                }
                            }

                            for (statusCode in com.kostadinosk.pulsemesh.model.QuickStatusCode.entries) {
                                val isActive = state.lastQuickStatusCode == statusCode.name
                                val accent = when (statusCode) {
                                    com.kostadinosk.pulsemesh.model.QuickStatusCode.ALL_OK -> p.emerald
                                    com.kostadinosk.pulsemesh.model.QuickStatusCode.NEED_HELP -> p.red
                                    com.kostadinosk.pulsemesh.model.QuickStatusCode.LOW_BATTERY,
                                    com.kostadinosk.pulsemesh.model.QuickStatusCode.NEED_WATER -> p.amber
                                    else -> p.cyan
                                }
                                Surface(
                                    onClick = { onSendQuickStatus(statusCode) },
                                    color = if (isActive) accent.copy(alpha = 0.2f) else p.surfaceVariant,
                                    shape = RoundedCornerShape(16.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, if (isActive) accent else p.border),
                                    modifier = Modifier.testTag("quick_status_${statusCode.name}")
                                ) {
                                    Text(
                                        text = if (isGreek) statusCode.labelEl else statusCode.labelEn,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = accent,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

        Box(modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            val fabShape = look.shape
            Row(
                modifier = Modifier
                    .testTag("chat_new_button")
                    .clip(fabShape)
                    .background(look.fill, fabShape)
                    .border(look.borderWidth, if (look.borderWidth > 0.dp) look.line else Color.Transparent, fabShape)
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) { showNewChatMenu = true }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = look.onFill)
                Text(
                    text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "New chat", "Νέα συνομιλία"),
                    color = look.onFill,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
            DropdownMenu(expanded = showNewChatMenu, onDismissRequest = { showNewChatMenu = false }) {
                DropdownMenuItem(
                    text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Message by @username", "Μήνυμα με @username")) },
                    leadingIcon = { Icon(Icons.Default.AlternateEmail, contentDescription = null) },
                    modifier = Modifier.testTag("chat_connect_username_button"),
                    onClick = {
                        showNewChatMenu = false
                        connectUsernameInput = ""
                        connectFeedbackText = ""
                        showConnectUsernameDialog = true
                    }
                )
                DropdownMenuItem(
                    text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "New group", "Νέα ομάδα")) },
                    leadingIcon = { Icon(Icons.Default.GroupAdd, contentDescription = null) },
                    modifier = Modifier.testTag("create_new_group_button"),
                    onClick = {
                        showNewChatMenu = false
                        newGroupName = ""
                        manualMemberNodeId = ""
                        selectedMemberIds.clear()
                        discoveredPeers.forEach { peer -> selectedMemberIds[peer.id] = true }
                        showCreateGroupDialog = true
                    }
                )
                if (onOpenConnectHub != null) {
                    DropdownMenuItem(
                        text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Connect & Share (QR)", "Σύνδεση & Κοινοποίηση (QR)")) },
                        leadingIcon = { Icon(Icons.Default.QrCode2, contentDescription = null) },
                        modifier = Modifier.testTag("top_bar_connect_hub_btn"),
                        onClick = {
                            showNewChatMenu = false
                            onOpenConnectHub()
                        }
                    )
                }
            }
        }
    }

    // Create Multi-Mesh Group Dialog
    if (showCreateGroupDialog) {
        AlertDialog(
            onDismissRequest = { showCreateGroupDialog = false },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Groups,
                        contentDescription = null,
                        tint = p.cyan,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CREATE MULTI-MESH GROUP", "ΔΗΜΙΟΥΡΓΙΑ ΟΜΑΔΑΣ MESH"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = p.cyan,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        label = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Group Name (e.g., Trail Team)", "Όνομα Ομάδας (π.χ. Ομάδα Πεζοπορίας)"), color = p.textSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.cyan,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_name_input")
                    )

                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "SELECT PEER NODES TO INCLUDE:", "ΕΠΙΛΟΓΗ ΚΟΜΒΩΝ ΓΙΑ ΣΥΜΜΕΤΟΧΗ:"),
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = p.emerald,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    )

                    if (discoveredPeers.isEmpty()) {
                        Text(
                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "No nearby peers discovered yet. You can add peer Node IDs manually below or create the group now.", "Δεν βρέθηκαν κοντινοί κόμβοι ακόμα. Μπορείτε να προσθέσετε Node ID παρακάτω ή να δημιουργήσετε την ομάδα τώρα."),
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = p.textSecondary,
                                fontSize = 11.sp
                            )
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            discoveredPeers.forEach { peer ->
                                val isChecked = selectedMemberIds[peer.id] == true
                                Surface(
                                    color = if (isChecked) p.emeraldDim else p.surfaceVariant,
                                    shape = RoundedCornerShape(6.dp),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (isChecked) p.emerald else p.border
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedMemberIds[peer.id] = !isChecked
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${peer.callsign} (${peer.id})",
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    color = p.textPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            )
                                            Text(
                                                text = "${peer.lastBlePhy} • ${peer.rssiDbm} dBm",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = p.textSecondary,
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            )
                                        }
                                        Checkbox(
                                            checked = isChecked,
                                            onCheckedChange = { checked ->
                                                selectedMemberIds[peer.id] = checked
                                            },
                                            colors = CheckboxDefaults.colors(
                                                checkedColor = p.emerald,
                                                checkmarkColor = if (p.isLight || p.isAero) Color.White else Color.Black
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = manualMemberNodeId,
                        onValueChange = { manualMemberNodeId = it },
                        label = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Add more people by ID (comma-separated, optional)", "Προσθήκη ατόμων με ID (με κόμμα, προαιρετικά)"), color = p.textSecondary, fontSize = 11.sp) },
                        placeholder = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "e.g. 0x9B1C, 0x8C3E", "π.χ. 0x9B1C, 0x8C3E"), fontSize = 11.sp, color = p.textMuted) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.emerald,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_manual_members_input")
                    )
                }
            },
            confirmButton = {
                val fg = if (p.isLight || p.isAero) Color.White else Color.Black
                Button(
                    onClick = {
                        val chosenPeers = selectedMemberIds.filterValues { it }.keys.toMutableList()
                        if (manualMemberNodeId.isNotBlank()) {
                            manualMemberNodeId.split(",")
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .forEach { chosenPeers.add(it) }
                        }
                        val finalName = newGroupName.trim().ifBlank { com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Mesh Group", "Ομάδα Mesh") }
                        onCreateGroup(finalName, chosenPeers.distinct())
                        showCreateGroupDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.cyan,
                        contentColor = fg
                    ),
                    shape = btnShape,
                    modifier = Modifier.testTag("confirm_create_group_button")
                ) {
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CREATE & BROADCAST GROUP", "ΔΗΜΙΟΥΡΓΙΑ & ΕΚΠΟΜΠΗ ΟΜΑΔΑΣ"),
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroupDialog = false }) {
                    Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CANCEL", "ΑΚΥΡΩΣΗ"), color = p.textSecondary)
                }
            }
        )
    }

    // Connect by @Username Dialog for Distant Friends
    if (showConnectUsernameDialog) {
        AlertDialog(
            onDismissRequest = { showConnectUsernameDialog = false },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (p.isAero) {
                        AeroGlossBadgeIcon(
                            imageVector = Icons.Default.AlternateEmail,
                            accentColor = p.cyan,
                            contentDescription = tr(state.appLanguage, "Connect by Username", "Σύνδεση με username"),
                            badgeSize = 30.dp,
                            iconSize = 16.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.AlternateEmail,
                            contentDescription = null,
                            tint = p.cyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CONNECT BY @USERNAME", "ΣΥΝΔΕΣΗ ΜΕ @USERNAME"),
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = p.cyan,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (state.isInternetEnabled) {
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Local off-grid chats work without an account. Enter a friend's optional @username (recommended for Hybrid Relay) to open an encrypted chat or enable cross-device recovery.", "Οι τοπικές συνομιλίες εκτός δικτύου λειτουργούν χωρίς λογαριασμό. Εισάγετε @username φίλου (προτείνεται για Hybrid Relay) για άμεση κρυπτογραφημένη συνομιλία.")
                        } else {
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Local off-grid chats work with no @username. Optional @username (recommended): enable Hybrid (+Internet) in Settings or the top bar to reach distant friends.", "Οι τοπικές συνομιλίες λειτουργούν χωρίς @username. Προαιρετικά (προτείνεται): ενεργοποιήστε το Hybrid (+Internet) στις Ρυθμίσεις για μακρινούς φίλους.")
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = p.textSecondary,
                            fontSize = 11.sp
                        )
                    )
                    OutlinedTextField(
                        value = connectUsernameInput,
                        onValueChange = { connectUsernameInput = it.lowercase().replace(" ", "") },
                        label = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Friend @username (e.g. alex_k)", "Φίλος @username (π.χ. nikos_m)"), color = p.textSecondary) },
                        prefix = { Text("@", color = p.cyan, fontWeight = FontWeight.Bold) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.cyan,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("username_connect_input")
                    )
                    if (connectFeedbackText.isNotBlank()) {
                        Text(
                            text = connectFeedbackText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (connectFeedbackSuccess) p.emerald else p.red,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onConnectByUsername(connectUsernameInput) { ok, msg ->
                            connectFeedbackSuccess = ok
                            connectFeedbackText = msg
                            if (ok) {
                                showConnectUsernameDialog = false
                            }
                        }
                    },
                    enabled = !state.isConnectingByUsername,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.cyan,
                        contentColor = if (p.isLight || p.isAero) Color.White else Color.Black
                    ),
                    shape = btnShape,
                    modifier = Modifier.testTag("username_connect_confirm_button")
                ) {
                    Text(
                        text = if (state.isConnectingByUsername) {
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "SEARCHING...", "ΑΝΑΖΗΤΗΣΗ...")
                        } else {
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CONNECT & CHAT", "ΣΥΝΔΕΣΗ & ΣΥΝΟΜΙΛΙΑ")
                        },
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showConnectUsernameDialog = false }) {
                    Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CANCEL", "ΑΚΥΡΩΣΗ"), color = p.textSecondary)
                }
            }
        )
    }

    pendingDeleteConversation?.let { target ->
        val isBuiltInChannel = target.isChannel
        val isGroupTarget = target.isGroup
        AlertDialog(
            onDismissRequest = { pendingDeleteConversation = null },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.testTag("chat_long_press_dialog"),
            title = {
                Text(
                    text = when {
                        isBuiltInChannel -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Clear channel messages?", "Εκκαθάριση μηνυμάτων καναλιού;")
                        isGroupTarget -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Leave & delete group?", "Αποχώρηση & διαγραφή ομάδας;")
                        else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Delete chat?", "Διαγραφή συνομιλίας;")
                    },
                    color = p.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = when {
                        isBuiltInChannel -> com.kostadinosk.pulsemesh.util.AppStrings.tr(
                            state.appLanguage,
                            "All messages in \"${target.title}\" will be deleted from this device.",
                            "Όλα τα μηνύματα στο \"${target.title}\" θα διαγραφούν από αυτή τη συσκευή."
                        )
                        isGroupTarget -> com.kostadinosk.pulsemesh.util.AppStrings.tr(
                            state.appLanguage,
                            "Leave \"${target.title}\" and delete all its messages from this device?",
                            "Αποχώρηση από την ομάδα \"${target.title}\" και διαγραφή όλων των μηνυμάτων;"
                        )
                        else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(
                            state.appLanguage,
                            "Remove \"${target.title}\" and delete all its messages from this device?",
                            "Αφαίρεση της συνομιλίας \"${target.title}\" και διαγραφή όλων των μηνυμάτων από αυτή τη συσκευή;"
                        )
                    },
                    color = p.textSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isGroupTarget) {
                            onLeaveAndDeleteGroup(target.groupId ?: target.threadId)
                        } else {
                            onDeleteThread(target.threadId)
                        }
                        pendingDeleteConversation = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = p.red, contentColor = Color.White),
                    shape = btnShape,
                    modifier = Modifier.testTag("confirm_delete_chat_button")
                ) {
                    Text(
                        text = when {
                            isBuiltInChannel -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Clear", "Εκκαθάριση")
                            isGroupTarget -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Leave & Delete", "Αποχώρηση & Διαγραφή")
                            else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Delete", "Διαγραφή")
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteConversation = null }) {
                    Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Cancel", "Ακύρωση"), color = p.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun ConversationThreadView(
    state: MeshUiState,
    threadId: String,
    onBackToList: () -> Unit,
    onSendMessage: (String) -> Unit,
    onBroadcastGpsPin: () -> Unit,
    onStartCall: (com.kostadinosk.pulsemesh.model.MeshNode) -> Unit,
    onRotateKeys: () -> Unit,
    onVerifyFingerprint: (String) -> Unit = {},
    onPlayVoiceClip: (String) -> Unit = {},
    onSendPhoto: (Bitmap, String) -> Unit = { _, _ -> },
    onSendTacticalSnap: () -> Unit = {},
    onRetrySendPacket: (MeshPacket) -> Unit = {},
    onSendReaction: (String, String) -> Unit = { _, _ -> },
    onTogglePinMessage: (String, String) -> Unit = { _, _ -> },
    onSetThreadBurnTtl: (String, Int) -> Unit = { _, _ -> },
    onStartReply: (MeshPacket) -> Unit = {},
    onClearReply: () -> Unit = {},
    onStartEdit: (MeshPacket) -> Unit = {},
    onClearEdit: () -> Unit = {},
    onCommitEdit: (String, String, String) -> Unit = { _, _, _ -> },
    onUnsendMessage: (String) -> Unit = {},
    onTypingChanged: (Boolean) -> Unit = {},
    onSearchActiveThread: (String) -> Unit = {},
    onSendFileBytes: (String, String, ByteArray) -> Unit = { _, _, _ -> },
    onPauseFileTransfer: (String) -> Unit = {},
    onResumeFileTransfer: (String) -> Unit = {},
    onAddGroupMember: (String, String) -> Unit = { _, _ -> },
    onRemoveGroupMember: (String, String) -> Unit = { _, _ -> },
    onToggleGroupAdmin: (String, String) -> Unit = { _, _ -> },
    onRotateGroupKey: (String) -> Unit = {},
    onGroupCodeShown: (String) -> Unit = {},
    onBuildGroupInviteQr: (String) -> String = { "" },
    onSendVoiceNoteClip: (ByteArray, Long) -> Unit = { _, _ -> },
    onStartVoiceNoteRecording: () -> Unit = {},
    onLockVoiceNoteRecording: () -> Unit = {},
    onCancelVoiceNoteRecording: () -> Unit = {},
    onFinishVoiceNoteRecording: () -> Unit = {},
    onTogglePlayVoiceNote: (packetId: String, content: String, speed: Float) -> Unit = { _, content, _ -> onPlayVoiceClip(content) },
    onSeekVoiceNote: (packetId: String, fraction: Float) -> Unit = { _, _ -> },
    onLoadOlder: () -> Unit = {},
    onSetVoiceNoteSpeed: (Float) -> Unit = {},
    onOpenSafetyNumber: (String, String) -> Unit = { _, _ -> },
    onConnectPeerViaWifi: (String) -> Unit = {},
    onDeleteThread: (String) -> Unit = {},
    onLeaveAndDeleteGroup: (String) -> Unit = {},
    onDeleteMessageForMe: (String) -> Unit = {},
    onOpenSos: (() -> Unit)? = null,
    drawBackground: Boolean = true,
    modifier: Modifier = Modifier
) {
    // Intercept back button to return to conversation list
    BackHandler {
        onBackToList()
    }

    val context = LocalContext.current
    var textInput by remember(state.editingPacket?.id) {
        mutableStateOf(state.editingPacket?.content ?: "")
    }
    var showPhotoPickerModal by remember { mutableStateOf(false) }
    var showGroupMgmtDialog by remember { mutableStateOf(false) }
    var showDeleteThreadDialog by remember(threadId) { mutableStateOf(false) }
    var pendingPhotoCaption by remember { mutableStateOf("") }
    var isRecordingVoiceNote by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val saveFile = com.kostadinosk.pulsemesh.ui.components.rememberFileSaver(state.appLanguage)

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "attachment.bin" } ?: "attachment.bin"
                val bytes = context.contentResolver.openInputStream(uri)
                    ?.use { com.kostadinosk.pulsemesh.ui.components.readForSending(it) }
                if (bytes != null && bytes.isNotEmpty()) {
                    onSendFileBytes(name, mime, bytes)
                }
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.let { bmp ->
                        onSendPhoto(bmp, pendingPhotoCaption.ifBlank { textInput })
                        pendingPhotoCaption = ""
                        if (textInput.isNotBlank()) textInput = ""
                    }
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) {
            onSendPhoto(bmp, pendingPhotoCaption.ifBlank { textInput })
            pendingPhotoCaption = ""
            if (textInput.isNotBlank()) textInput = ""
        }
    }

    val p = LocalPulsePalette.current
    val look = chatLook()
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val currentConvo = state.conversations.find { it.threadId == threadId }
    val threadTitle = currentConvo?.title ?: threadId
    val isEncrypted = currentConvo?.isEncrypted ?: true
    val isGroup = currentConvo?.isGroup == true
    val isDm = currentConvo != null && !currentConvo.isChannel && !currentConvo.isGroup && !currentConvo.peerNodeId.isNullOrBlank()

    val packets = state.activeThreadPackets
    var threadSearchQuery by remember(threadId) { mutableStateOf("") }
    var showThreadSearch by remember(threadId) { mutableStateOf(false) }
    val filteredPackets = remember(packets, threadSearchQuery) {
        if (threadSearchQuery.isBlank()) packets
        else packets.filter {
            it.content.contains(threadSearchQuery, ignoreCase = true) ||
                it.sourceCallsign.contains(threadSearchQuery, ignoreCase = true)
        }
    }
    val pinnedPacket = remember(packets) { packets.firstOrNull { it.isPinned } }
    val activeThreadBurnSec = state.perThreadBurnTtlMap[threadId] ?: state.messageBurnTtlSeconds
    val displayName = currentConvo?.let { chatName(it, state.conversations, state.appLanguage) } ?: threadTitle
    val dmVerified = remember(currentConvo?.peerNodeId, currentConvo?.safetyFingerprint, currentConvo?.keyNotice) {
        val pid = currentConvo?.peerNodeId.orEmpty()
        pid.isNotBlank() && com.kostadinosk.pulsemesh.util.DevicePreferences(context).isContactVerified(pid)
    }
    // A chat restored from a backup that belongs to nobody known: nothing can be sent there.
    val isUnknownContact = isDm && remember(threadId) {
        com.kostadinosk.pulsemesh.util.DevicePreferences(context).peerIds.isUnknownContact(threadId.removePrefix("dm_"))
    }
    // "Only you and X" is said of a checked contact with an unchanged key, in a chat without a plain file or
    // a message to or from a browser.
    val onlyTheTwo = isDm && dmVerified && !isUnknownContact && currentConvo?.keyNotice == KeyNotice.NONE &&
        packets.none { PLAIN_FILE_BADGE.containsMatchIn(it.rawHexBadge) || it.transport == "WEB PORTAL" } &&
        state.nodes.none { it.id == currentConvo?.peerNodeId && "WEB PORTAL" in it.transports }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val screenWidth = maxWidth
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(if (drawBackground) Modifier.chatBackground(look) else Modifier)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .testTag("conversation_thread_view")
    ) {
        // Chat header: back, who, call, SOS and the menu
        val dmPeerId = currentConvo?.peerNodeId.orEmpty()
        val dmPeerNode = state.nodes.find { it.id == dmPeerId }
        val showWifiConnect = isDm && dmPeerId.isNotBlank() && dmPeerNode != null &&
            com.kostadinosk.pulsemesh.mesh.PeerProximity.shouldOfferWifiConnect(
                dmPeerNode.transports, dmPeerNode.lastSeenMs, System.currentTimeMillis()
            )
        var showUnverifiedWifiWarning by remember(dmPeerId) { mutableStateOf(false) }
        val connectViaWifi = {
            if (com.kostadinosk.pulsemesh.util.DevicePreferences(context).isContactVerified(dmPeerId)) {
                onConnectPeerViaWifi(dmPeerId)
            } else {
                showUnverifiedWifiWarning = true
            }
        }
        if (showUnverifiedWifiWarning) {
            AlertDialog(
                onDismissRequest = { showUnverifiedWifiWarning = false },
                title = { Text(tr(state.appLanguage, "Connect to an unverified person?", "Σύνδεση με μη επαληθευμένο άτομο;")) },
                text = {
                    Text(
                        tr(state.appLanguage, "You have not verified this contact. A Wi-Fi link puts both phones on the same local network, ", "Δεν έχετε επαληθεύσει αυτή την επαφή. Μια σύνδεση Wi-Fi βάζει και τα δύο τηλέφωνα στο ίδιο τοπικό δίκτυο, ") +
                            tr(state.appLanguage, "so only continue if you can see that this is the person you expect. ", "γι' αυτό συνεχίστε μόνο αν βλέπετε ότι είναι το άτομο που περιμένετε. ") +
                            tr(state.appLanguage, "Verify them first with a QR code or safety number if you are unsure.", "Αν δεν είστε σίγουροι, επαληθεύστε το πρώτα με κωδικό QR ή Αριθμό Ασφαλείας.")
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showUnverifiedWifiWarning = false
                        onConnectPeerViaWifi(dmPeerId)
                    }) { Text(tr(state.appLanguage, "Connect anyway", "Σύνδεση παρ' όλα αυτά")) }
                },
                dismissButton = {
                    TextButton(onClick = { showUnverifiedWifiWarning = false }) { Text(tr(state.appLanguage, "Cancel", "Ακύρωση")) }
                }
            )
        }
        // A warning about this chat gets the full width under the header and is never cut off.
        val isWarning = currentConvo?.isKeyChangedWarning == true || (isDm && !dmVerified)
        val nearby = if (dmPeerNode != null) {
            com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Nearby", "Κοντά")
        } else {
            com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Not nearby", "Όχι κοντά")
        }
        val statusText = when {
            isGroup -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Encrypted group · ${currentConvo?.memberIds?.size ?: 0} members", "Κρυπτογραφημένη ομάδα · ${currentConvo?.memberIds?.size ?: 0} μέλη")
            onlyTheTwo -> nearby
            isDm && dmVerified -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "End-to-end encrypted", "Κρυπτογραφημένη")
            isDm -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "End-to-end encrypted · Unknown contact", "Κρυπτογραφημένη · Άγνωστη επαφή")
            threadId == EVERYONE_THREAD -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Public channel", "Δημόσιο κανάλι")
            isEncrypted -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Encrypted channel", "Κρυπτογραφημένο κανάλι")
            else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Public mesh channel", "Δημόσιο κανάλι mesh")
        }
        val statusLine: @Composable (Modifier) -> Unit = { lineModifier ->
            Text(
                text = statusText,
                color = if (currentConvo?.isKeyChangedWarning == true) p.red else look.muted,
                fontSize = 12.sp,
                fontFamily = look.metaFont,
                modifier = lineModifier
            )
        }
        val hasCall = com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR && isDm && dmPeerId.isNotBlank()
        val hasGroupButton = isGroup && !currentConvo?.groupId.isNullOrBlank()
        // Call, group and SOS move to their own line when they would leave the name too little room.
        val actionsWidth = (if (hasCall) 48.dp else 0.dp) + (if (hasGroupButton) 48.dp else 0.dp) +
            (if (onOpenSos != null) 60.dp else 0.dp)
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val actionsInHeader = screenWidth - 154.dp - actionsWidth >= 96.dp * fontScale
        val headerActions: @Composable () -> Unit = {
            if (com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR && isDm && dmPeerId.isNotBlank()) {
                val peerNode = dmPeerNode
                    ?: com.kostadinosk.pulsemesh.model.MeshNode(id = dmPeerId, callsign = currentConvo.title)
                IconButton(onClick = { onStartCall(peerNode) }, modifier = Modifier.testTag("chat_direct_call_button")) {
                    Icon(Icons.Outlined.Call, contentDescription = tr(state.appLanguage, "Call ${currentConvo.title}", "Κλήση: ${currentConvo.title}"), tint = look.ink)
                }
            }

            if (isGroup && !currentConvo?.groupId.isNullOrBlank()) {
                IconButton(onClick = { showGroupMgmtDialog = true }, modifier = Modifier.testTag("chat_group_mgmt_button")) {
                    Icon(Icons.Default.ManageAccounts, contentDescription = tr(state.appLanguage, "Manage Group", "Διαχείριση ομάδας"), tint = look.ink)
                }
            }

            if (onOpenSos != null) {
                com.kostadinosk.pulsemesh.ui.components.SosButton(
                    state = state,
                    onOpenSosDrawer = onOpenSos,
                    shape = look.shape,
                    horizontalPadding = 10.dp
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackToList, modifier = Modifier.testTag("chat_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(state.appLanguage, "Back to Chats", "Πίσω στις συνομιλίες"), tint = look.ink)
            }
            ChatAvatar(currentConvo, threadId, displayName, 40.dp, state.appLanguage)
            Spacer(modifier = Modifier.width(10.dp))

            var showThreadMenu by remember { mutableStateOf(false) }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    color = look.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isWarning) statusLine(Modifier)
            }

            if (actionsInHeader) headerActions()

            // Menu for search, disappearing messages, GPS pin, Wi-Fi link, safety number and delete
            Box {
                IconButton(onClick = { showThreadMenu = true }, modifier = Modifier.testTag("chat_thread_more_button")) {
                    Icon(Icons.Default.MoreVert, contentDescription = tr(state.appLanguage, "Chat Options", "Επιλογές συνομιλίας"), tint = look.ink)
                }
                    val burnLabel = when (activeThreadBurnSec) {
                        0 -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Disappearing: Off", "Αυτοκαταστροφή: Όχι")
                        60 -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Disappearing: 1m", "Αυτοκαταστροφή: 1λ")
                        300 -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Disappearing: 5m", "Αυτοκαταστροφή: 5λ")
                        3600 -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Disappearing: 1h", "Αυτοκαταστροφή: 1ω")
                        86400 -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Disappearing: 24h", "Αυτοκαταστροφή: 24ω")
                        else -> "${com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Disappearing", "Αυτοκαταστροφή")}: ${activeThreadBurnSec}s"
                    }
                DropdownMenu(
                        expanded = showThreadMenu,
                        onDismissRequest = { showThreadMenu = false }
                    ) {
                        if (showWifiConnect) {
                            DropdownMenuItem(
                                text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Connect via Wi-Fi", "Σύνδεση μέσω Wi-Fi")) },
                                leadingIcon = { Icon(Icons.Default.WifiTethering, contentDescription = null) },
                                modifier = Modifier.testTag("chat_connect_wifi_button"),
                                onClick = {
                                    showThreadMenu = false
                                    connectViaWifi()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Search messages", "Αναζήτηση μηνυμάτων")) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            modifier = Modifier.testTag("chat_thread_search_toggle"),
                            onClick = {
                                showThreadMenu = false
                                showThreadSearch = !showThreadSearch
                                if (!showThreadSearch) {
                                    threadSearchQuery = ""
                                    onSearchActiveThread("")
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(burnLabel) },
                            leadingIcon = { Icon(Icons.Default.Timer, contentDescription = null) },
                            onClick = {
                                val opts = listOf(0, 60, 300, 3600, 86400)
                                val next = opts[(opts.indexOf(activeThreadBurnSec).coerceAtLeast(0) + 1) % opts.size]
                                onSetThreadBurnTtl(threadId, next)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Share GPS Pin", "Αποστολή Στίγματος GPS")) },
                            leadingIcon = { Icon(Icons.Default.MyLocation, contentDescription = null) },
                            onClick = {
                                showThreadMenu = false
                                onBroadcastGpsPin()
                            }
                        )
                        if (isDm && dmPeerId.isNotBlank()) {
                            DropdownMenuItem(
                                text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Check safety number", "Έλεγχος αριθμού ασφαλείας")) },
                                leadingIcon = { Icon(Icons.Default.VerifiedUser, contentDescription = null) },
                                modifier = Modifier.testTag("chat_safety_number_btn"),
                                onClick = {
                                    showThreadMenu = false
                                    onOpenSafetyNumber(dmPeerId, currentConvo.title)
                                }
                            )
                        }
                        val isBuiltInChannel = currentConvo?.isChannel == true
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = when {
                                        isBuiltInChannel -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Clear messages", "Εκκαθάριση μηνυμάτων")
                                        isGroup -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Leave & delete group", "Αποχώρηση & διαγραφή ομάδας")
                                        else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Delete chat", "Διαγραφή συνομιλίας")
                                    },
                                    color = p.red
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = p.red) },
                            modifier = Modifier.testTag("chat_thread_delete_btn"),
                            onClick = {
                                showThreadMenu = false
                                showDeleteThreadDialog = true
                            }
                        )
                    }
                }
        }
        if (!actionsInHeader && actionsWidth > 0.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) { headerActions() }
        }
        if (isWarning) statusLine(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp))

        if (state.dmSecurityErrorBanner.isNotBlank()) {
            Surface(
                color = p.red.copy(alpha = 0.16f),
                border = androidx.compose.foundation.BorderStroke(1.dp, p.red),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("dm_security_error_banner"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = p.red, modifier = Modifier.size(16.dp))
                    Text(
                        text = state.dmSecurityErrorBanner,
                        color = p.red,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        KeyChangeNotice(
            notice = currentConvo?.keyNotice ?: KeyNotice.NONE,
            appLanguage = state.appLanguage,
            onCheck = { currentConvo?.peerNodeId?.let { onOpenSafetyNumber(it, currentConvo.title) } }
        )

        val readers = when {
            onlyTheTwo -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Only you and $displayName can read this chat.", "Μόνο εσείς και $displayName μπορείτε να διαβάσετε αυτή τη συνομιλία.")
            threadId == EVERYONE_THREAD -> everyoneWarning(state.appLanguage)
            else -> null
        }
        if (readers != null) {
            Text(
                text = readers,
                color = look.ink,
                fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(look.bubbleShape)
                    .background(look.note)
                    .border(look.borderWidth, if (look.borderWidth > 0.dp) look.line else Color.Transparent, look.bubbleShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .testTag("chat_readers_note")
            )
        }

        if (showDeleteThreadDialog) {
            val isBuiltInChannel = currentConvo?.isChannel == true
            AlertDialog(
                onDismissRequest = { showDeleteThreadDialog = false },
                containerColor = p.card,
                shape = RoundedCornerShape(16.dp),
                title = {
                    Text(
                        text = when {
                            isBuiltInChannel -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Clear channel messages?", "Εκκαθάριση μηνυμάτων καναλιού;")
                            isGroup -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Leave & delete group?", "Αποχώρηση & διαγραφή ομάδας;")
                            else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Delete chat?", "Διαγραφή συνομιλίας;")
                        },
                        color = p.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = when {
                            isBuiltInChannel -> com.kostadinosk.pulsemesh.util.AppStrings.tr(
                                state.appLanguage,
                                "All messages in \"$threadTitle\" will be deleted from this device.",
                                "Όλα τα μηνύματα στο \"$threadTitle\" θα διαγραφούν από αυτή τη συσκευή."
                            )
                            isGroup -> com.kostadinosk.pulsemesh.util.AppStrings.tr(
                                state.appLanguage,
                                "Leave \"$threadTitle\" and delete all its messages from this device?",
                                "Αποχώρηση από την ομάδα \"$threadTitle\" και διαγραφή όλων των μηνυμάτων;"
                            )
                            else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(
                                state.appLanguage,
                                "Remove \"$threadTitle\" and delete all its messages from this device?",
                                "Αφαίρεση της συνομιλίας \"$threadTitle\" και διαγραφή όλων των μηνυμάτων από αυτή τη συσκευή;"
                            )
                        },
                        color = p.textSecondary,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showDeleteThreadDialog = false
                            if (isGroup) {
                                onLeaveAndDeleteGroup(currentConvo?.groupId ?: threadId)
                            } else {
                                onDeleteThread(threadId)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = p.red, contentColor = Color.White),
                        shape = btnShape,
                        modifier = Modifier.testTag("confirm_delete_thread_button")
                    ) {
                        Text(
                            text = when {
                                isBuiltInChannel -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Clear", "Εκκαθάριση")
                                isGroup -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Leave & Delete", "Αποχώρηση & Διαγραφή")
                                else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Delete", "Διαγραφή")
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteThreadDialog = false }) {
                        Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Cancel", "Ακύρωση"), color = p.textSecondary)
                    }
                }
            )
        }

        if (pinnedPacket != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(p.surface.copy(alpha = 0.72f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.PushPin, contentDescription = null, tint = p.emerald, modifier = Modifier.size(14.dp))
                Text(
                    text = pinnedPacket.content.take(48),
                    color = p.textPrimary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (showThreadSearch) {
            val searchScrollScope = rememberCoroutineScope()
            var activeMatchIdx by remember(threadSearchQuery) { mutableIntStateOf(0) }
            val matchCount = filteredPackets.size
            InConversationSearchBar(
                query = threadSearchQuery,
                matchCount = matchCount,
                activeMatchIndex = activeMatchIdx.coerceIn(0, (matchCount - 1).coerceAtLeast(0)),
                onQueryChange = {
                    threadSearchQuery = it
                    onSearchActiveThread(it)
                },
                onPreviousMatch = {
                    if (matchCount > 0) {
                        activeMatchIdx = (activeMatchIdx - 1 + matchCount) % matchCount
                        searchScrollScope.launch { runCatching { listState.animateScrollToItem(activeMatchIdx) } }
                    }
                },
                onNextMatch = {
                    if (matchCount > 0) {
                        activeMatchIdx = (activeMatchIdx + 1) % matchCount
                        searchScrollScope.launch { runCatching { listState.animateScrollToItem(activeMatchIdx) } }
                    }
                },
                onClose = {
                    showThreadSearch = false
                    threadSearchQuery = ""
                    onSearchActiveThread("")
                },
                appLanguage = state.appLanguage
            )
        }

        // Messages Feed
        if (filteredPackets.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = if (p.isAero) Color.Transparent else p.card,
                    shape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .aeroGlassPanel(p, cornerRadius = 22.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isEncrypted) Icons.Default.Lock else Icons.Default.Public,
                            contentDescription = null,
                            tint = if (isGroup) p.cyan else p.emerald,
                            modifier = Modifier.size(30.dp)
                        )
                        Text(
                            text = if (isEncrypted) {
                                com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "ENCRYPTED CHANNEL READY", "ΚΡΥΠΤΟΓΡΑΦΗΜΕΝΟ ΚΑΝΑΛΙ ΕΤΟΙΜΟ")
                            } else {
                                com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "PUBLIC MESH CHANNEL READY", "ΔΗΜΟΣΙΟ ΚΑΝΑΛΙ MESH ΕΤΟΙΜΟ")
                            },
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace,
                                color = p.textPrimary
                            )
                        )
                        Text(
                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Send an off-grid text, encrypted photo, or GPS pin below.", "Στείλτε μήνυμα εκτός δικτύου, κρυπτογραφημένη φωτογραφία ή στίγμα GPS παρακάτω."),
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = p.textSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            ),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredPackets, key = { it.id }) { packet ->
                    MessageBubble(
                        packet = packet,
                        onPlayVoiceClip = onPlayVoiceClip,
                        playbackState = state.voiceNotePlaybackState,
                        onTogglePlayVoiceNote = onTogglePlayVoiceNote,
                        onSeekVoiceNote = onSeekVoiceNote,
                        onSetVoiceNoteSpeed = onSetVoiceNoteSpeed,
                        onCallBackPeer = { peerId, peerName ->
                            val target = state.nodes.firstOrNull { it.id.equals(peerId, ignoreCase = true) }
                                ?: com.kostadinosk.pulsemesh.model.MeshNode(id = peerId, callsign = peerName)
                            onStartCall(target)
                        },
                        onRetrySendPacket = onRetrySendPacket,
                        onReact = { emoji -> onSendReaction(packet.id, emoji) },
                        appLanguage = state.appLanguage,
                        onTogglePin = { onTogglePinMessage(threadId, packet.id) },
                        onStartReply = onStartReply,
                        onStartEdit = onStartEdit,
                        onUnsendMessage = onUnsendMessage,
                        onDeleteMessageForMe = onDeleteMessageForMe,
                        isChangeWaiting = packet.id in state.pendingChangeIds,
                        showSender = !isDm,
                        onSaveFile = { saveFile(packet) }
                    )
                }
                // The list runs from the bottom up, so this stands above the oldest message.
                if (state.hasOlderMessages) item(key = "load_older") {
                    TextButton(onClick = onLoadOlder, modifier = Modifier.fillMaxWidth().testTag("chat_load_older")) {
                        Text(tr(state.appLanguage, "Load older messages", "Φόρτωση παλαιότερων μηνυμάτων"), fontSize = 12.sp, color = p.cyan)
                    }
                }
            }
        }

        val activeTyping = state.typingPeersByThread[threadId]
        if (activeTyping != null) {
            Text(
                text = tr(state.appLanguage, "${activeTyping.first} is typing...", "${activeTyping.first} πληκτρολογεί..."),
                color = p.cyan,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .testTag("chat_typing_indicator")
            )
        }

        val activeTransfers = state.fileTransfers.values.filter { it.threadId == threadId }
        if (activeTransfers.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                activeTransfers.forEach { ft ->
                    Surface(
                        color = p.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_file_attachment_card")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.AttachFile, contentDescription = null, tint = p.cyan, modifier = Modifier.size(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${ft.fileName} (${ft.completedChunks}/${ft.totalChunks})",
                                    color = p.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                LinearProgressIndicator(
                                    progress = { ft.fraction },
                                    color = p.emerald,
                                    trackColor = p.background,
                                    modifier = Modifier.fillMaxWidth().height(3.dp)
                                )
                            }
                            if (ft.state == com.kostadinosk.pulsemesh.viewmodel.controllers.FileTransferState.PAUSED) {
                                TextButton(onClick = { onResumeFileTransfer(ft.transferId) }) {
                                    Text(tr(state.appLanguage, "RESUME", "ΣΥΝΕΧΙΣΗ"), fontSize = 10.sp, color = p.emerald, fontWeight = FontWeight.Bold)
                                }
                            } else if (ft.state == com.kostadinosk.pulsemesh.viewmodel.controllers.FileTransferState.ACTIVE) {
                                TextButton(onClick = { onPauseFileTransfer(ft.transferId) }) {
                                    Text(tr(state.appLanguage, "PAUSE", "ΠΑΥΣΗ"), fontSize = 10.sp, color = p.amber, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }

        val replyTarget = state.replyingToPacket
        if (replyTarget != null) {
            Surface(
                color = p.surfaceVariant,
                border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_reply_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr(state.appLanguage, "↩ Replying to ${replyTarget.sourceCallsign}: ${replyTarget.content.take(44)}", "↩ Απάντηση σε ${replyTarget.sourceCallsign}: ${replyTarget.content.take(44)}"),
                        color = p.cyan,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClearReply, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Close, contentDescription = tr(state.appLanguage, "Cancel Reply", "Ακύρωση απάντησης"), tint = p.textMuted, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        val editTarget = state.editingPacket
        if (editTarget != null) {
            Surface(
                color = p.surfaceVariant,
                border = androidx.compose.foundation.BorderStroke(1.dp, p.amber.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_edit_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr(state.appLanguage, "✎ Editing: ${editTarget.content.take(44)}", "✎ Επεξεργασία: ${editTarget.content.take(44)}"),
                        color = p.amber,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            onClearEdit()
                            textInput = ""
                        },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = tr(state.appLanguage, "Cancel Edit", "Ακύρωση επεξεργασίας"), tint = p.textMuted, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        // Live WhatsApp Voice Note Recording Bar (Hold / Slide-Left-to-Cancel / Slide-Up-to-Lock Hands-Free)
        val vnRec = state.voiceNoteRecordingState
        if (isRecordingVoiceNote || vnRec.isRecording) {
            val recSec = (vnRec.elapsedMs / 1000L).toInt()
            val recTimerText = "%d:%02d".format(recSec / 60, recSec % 60)
            Surface(
                color = p.card,
                border = androidx.compose.foundation.BorderStroke(1.dp, p.red.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_voice_note_recording_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(p.red)
                        )
                        Text(
                            text = recTimerText,
                            color = p.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = if (vnRec.isLocked) {
                                com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Locked • Hands-free", "Κλειδωμένο")
                            } else {
                                com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "< Slide left cancel • ^ Up lock", "< Σύρετε αριστερά ακύρωση")
                            },
                            color = p.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (vnRec.isLocked) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    isRecordingVoiceNote = false
                                    onCancelVoiceNoteRecording()
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(p.redDim)
                                    .testTag("voice_note_locked_cancel_btn")
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = tr(state.appLanguage, "Cancel Voice Note", "Ακύρωση ηχητικού μηνύματος"), tint = p.red, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    isRecordingVoiceNote = false
                                    onFinishVoiceNoteRecording()
                                },
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(p.emerald)
                                    .testTag("voice_note_locked_send_btn")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = tr(state.appLanguage, "Send Voice Note", "Αποστολή ηχητικού μηνύματος"), tint = Color.Black, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        if (isUnknownContact) {
            Text(
                text = unknownContactText(state.appLanguage),
                color = p.textPrimary,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    .padding(16.dp)
                    .testTag("chat_unknown_contact_notice")
            )
        }

        // Composer: attach, message, hold to record, send
        if (!isUnknownContact) Surface(
            color = look.nav,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Share Photo / Recon Snapshot / File button, and the quick replies
                IconButton(
                    onClick = {
                        pendingPhotoCaption = textInput
                        showPhotoPickerModal = true
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("chat_attach_photo_button")
                ) {
                    Icon(Icons.Default.AttachFile, contentDescription = tr(state.appLanguage, "Share Photo in Chat", "Κοινοποίηση φωτογραφίας στη συνομιλία"), tint = look.ink)
                }

                Spacer(modifier = Modifier.width(4.dp))

                OutlinedTextField(
                    value = textInput,
                    onValueChange = {
                        textInput = it
                        onTypingChanged(it.isNotBlank())
                    },
                    placeholder = {
                        Text(
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Message", "Μήνυμα"),
                            fontSize = 15.sp,
                            color = look.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("chat_input_field"),
                    shape = look.shape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = look.accent,
                        unfocusedBorderColor = if (look.borderWidth > 0.dp) look.line else Color.Transparent,
                        focusedContainerColor = look.field,
                        unfocusedContainerColor = look.field,
                        focusedTextColor = look.ink,
                        unfocusedTextColor = look.ink
                    ),
                    maxLines = 3
                )

                Spacer(modifier = Modifier.width(4.dp))

                val curStartRec by rememberUpdatedState(onStartVoiceNoteRecording)
                val curLockRec by rememberUpdatedState(onLockVoiceNoteRecording)
                val curCancelRec by rememberUpdatedState(onCancelVoiceNoteRecording)
                val curFinishRec by rememberUpdatedState(onFinishVoiceNoteRecording)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(look.shape)
                        .background(if (isRecordingVoiceNote || vnRec.isRecording) p.red else Color.Transparent)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val startPos = down.position
                                isRecordingVoiceNote = true
                                var cancelled = false
                                var locked = false
                                curStartRec()
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                                        if (change == null || !change.pressed) break
                                        val dx = change.position.x - startPos.x
                                        val dy = change.position.y - startPos.y
                                        if (dx < -100f) {
                                            cancelled = true
                                            curCancelRec()
                                            break
                                        }
                                        if (dy < -80f) {
                                            locked = true
                                            curLockRec()
                                            break
                                        }
                                    }
                                } finally {
                                    if (!locked) {
                                        isRecordingVoiceNote = false
                                        if (!cancelled) {
                                            curFinishRec()
                                        }
                                    }
                                }
                            }
                        }
                        .testTag("chat_voice_note_hold_btn")
                ) {
                    Icon(
                        imageVector = if (vnRec.isLocked) Icons.Default.Lock else Icons.Default.Mic,
                        contentDescription = tr(state.appLanguage, "Hold to record voice note", "Κρατήστε πατημένο για εγγραφή ηχητικού μηνύματος"),
                        tint = if (isRecordingVoiceNote || vnRec.isRecording) Color.White else look.ink,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                val canSend = textInput.isNotBlank()
                IconButton(
                    onClick = {
                        if (canSend) {
                            val pendingEdit = state.editingPacket
                            if (pendingEdit != null) {
                                onCommitEdit(threadId, pendingEdit.id, textInput)
                                onClearEdit()
                            } else {
                                onSendMessage(textInput)
                                onTypingChanged(false)
                            }
                            textInput = ""
                            scope.launch {
                                listState.animateScrollToItem(0)
                            }
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(look.shape)
                        .background(look.fill, look.shape)
                        .testTag("chat_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = tr(state.appLanguage, "Send Message", "Αποστολή μηνύματος"),
                        tint = look.onFill,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    if (showPhotoPickerModal) {
        val actionFg = if (p.isLight || p.isAero) Color.White else Color.Black
        AlertDialog(
            onDismissRequest = { showPhotoPickerModal = false },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.PhotoCamera,
                        contentDescription = null,
                        tint = p.cyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "SHARE ENCRYPTED PHOTO", "ΚΟΙΝΟΠΟΙΗΣΗ ΚΡΥΠΤΟΓΡΑΦΗΜΕΝΗΣ ΦΩΤΟΓΡΑΦΙΑΣ"),
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = p.cyan,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Quick replies: one tap sends
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val quickReplies = if (state.appLanguage == "el") {
                            listOf("Όλα καλά", "Έρχομαι", "Ελήφθη", "Αναμονή")
                        } else {
                            listOf("All OK", "On my way", "Copy", "Standby")
                        }
                        for (qr in quickReplies) {
                            AssistChip(
                                onClick = {
                                    showPhotoPickerModal = false
                                    onSendMessage(qr)
                                },
                                label = { Text(qr, color = p.textPrimary) }
                            )
                        }
                    }
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Photos are automatically compressed into compact encrypted JPEG mesh frames for instant transmission over Bluetooth, Wi-Fi Hotspot, or Hybrid Relay.", "Οι φωτογραφίες συμπιέζονται αυτόματα σε κρυπτογραφημένα καρέ JPEG για άμεση αποστολή μέσω Bluetooth, Wi-Fi Hotspot ή Hybrid Relay."),
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = p.textSecondary,
                            fontSize = 11.sp
                        )
                    )
                    OutlinedTextField(
                        value = pendingPhotoCaption,
                        onValueChange = { pendingPhotoCaption = it },
                        label = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Optional Caption", "Προαιρετική λεζάντα"), color = p.textSecondary, fontSize = 11.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.cyan,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            showPhotoPickerModal = false
                            galleryLauncher.launch("image/*")
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.emerald,
                            contentColor = actionFg
                        ),
                        shape = btnShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("photo_picker_gallery_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CHOOSE PHOTO FROM GALLERY", "ΕΠΙΛΟΓΗ ΦΩΤΟΓΡΑΦΙΑΣ ΑΠΟ ΣΥΛΛΟΓΗ"),
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }

                    Button(
                        onClick = {
                            showPhotoPickerModal = false
                            cameraLauncher.launch(null)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.cyan,
                            contentColor = actionFg
                        ),
                        shape = btnShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("photo_picker_camera_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CameraAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CAPTURE CAMERA PHOTO", "ΛΗΨΗ ΦΩΤΟΓΡΑΦΙΑΣ ΑΠΟ ΚΑΜΕΡΑ"),
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            showPhotoPickerModal = false
                            onSendTacticalSnap()
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.amber),
                        shape = btnShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("photo_picker_tactical_snap_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenshotMonitor,
                            contentDescription = null,
                            tint = p.amber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "SEND TACTICAL RECON CARD", "ΑΠΟΣΤΟΛΗ ΤΑΚΤΙΚΗΣ ΚΑΡΤΑΣ"),
                            color = p.amber,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            showPhotoPickerModal = false
                            fileLauncher.launch("*/*")
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald),
                        shape = btnShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("photo_picker_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AttachFile,
                            contentDescription = null,
                            tint = p.emerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "SEND FILE", "ΑΠΟΣΤΟΛΗ ΑΡΧΕΙΟΥ"),
                            color = p.emerald,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showPhotoPickerModal = false }) {
                    Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "CANCEL", "ΑΚΥΡΩΣΗ"), color = p.textSecondary)
                }
            }
        )
    }

    val activeGroupId = currentConvo?.groupId
    val activeGroupObj = if (showGroupMgmtDialog && !activeGroupId.isNullOrBlank()) {
        state.meshGroups.find { it.groupId == activeGroupId }
    } else null
    if (activeGroupObj != null) {
        com.kostadinosk.pulsemesh.ui.screens.chat.GroupManagementSheet(
            group = activeGroupObj,
            onDismiss = { showGroupMgmtDialog = false },
            onAddMember = { memberId -> onAddGroupMember(activeGroupObj.groupId, memberId) },
            onRemoveMember = { memberId -> onRemoveGroupMember(activeGroupObj.groupId, memberId) },
            onToggleAdmin = { memberId -> onToggleGroupAdmin(activeGroupObj.groupId, memberId) },
            onRotateGroupKey = { onRotateGroupKey(activeGroupObj.groupId) },
            qrInvitePayload = onBuildGroupInviteQr(activeGroupObj.groupId),
            onQrShown = { onGroupCodeShown(activeGroupObj.groupId) },
            lang = state.appLanguage
        )
    }
    }
}


/** Three steps for a new person: you have a name, add one contact, send one message. Closes itself for good on "Got it". */
@Composable
private fun FirstRunGuideCard(
    language: String,
    callsign: String,
    hasContact: Boolean,
    hasSentMessage: Boolean,
    onAddContact: () -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalPulsePalette.current
    fun tr(en: String, el: String) = com.kostadinosk.pulsemesh.util.AppStrings.tr(language, en, el)
    Surface(
        color = p.card,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("first_run_guide_card")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("Getting started", "Ξεκινώντας"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            @Composable
            fun Step(done: Boolean, title: String, detail: String) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    Text(if (done) "✓" else "•", color = if (done) p.emerald else p.textMuted, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Column {
                        Text(title, color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(detail, color = p.textSecondary, fontSize = 12.sp)
                    }
                }
            }
            Step(
                true,
                tr("1. You are $callsign", "1. Είστε ο/η $callsign"),
                tr("This is the name others see. Change it any time in Settings.", "Αυτό είναι το όνομα που βλέπουν οι άλλοι. Αλλάξτε το από τις Ρυθμίσεις.")
            )
            Step(
                hasContact,
                tr("2. Add one person", "2. Προσθέστε ένα άτομο"),
                tr("Nearby phones show up by themselves. For a friend far away, tap @ and type their username, or scan their QR code.", "Κοντινά τηλέφωνα εμφανίζονται μόνα τους. Για φίλο μακριά, πατήστε @ και γράψτε το username ή σαρώστε το QR.")
            )
            Step(
                hasSentMessage,
                tr("3. Say hello", "3. Πείτε γεια"),
                tr("Open the chat and send a message. It stays on your phone until it can be delivered, and shows WAITING, ON ITS WAY, then RECEIVED.", "Ανοίξτε τη συνομιλία και στείλτε μήνυμα. Μένει στο τηλέφωνό σας μέχρι να παραδοθεί και δείχνει ΑΝΑΜΟΝΗ, ΕΝ ΜΕΣΩ, ΠΑΡΑΔΟΘΗΚΕ.")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!hasContact) {
                    Button(onClick = onAddContact, modifier = Modifier.testTag("first_run_add_contact")) {
                        Text(tr("ADD A PERSON", "ΠΡΟΣΘΗΚΗ ΑΤΟΜΟΥ"), fontSize = 12.sp)
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("first_run_dismiss")) {
                    Text(tr("GOT IT", "ΤΟ ΚΑΤΑΛΑΒΑ"), color = p.textMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

private val previewChats = listOf(
    ChatConversation(threadId = "channel_primary", title = "Everyone", isChannel = true, isEncrypted = false, isPinned = true),
    ChatConversation(
        threadId = "dm_0x1111", title = "Maria (0x1111)", isChannel = false, isEncrypted = true, peerNodeId = "0x1111",
        peerCallsign = "Maria", lastMessageText = "See you at the north gate", unreadCount = 2
    )
)

@androidx.compose.ui.tooling.preview.Preview(name = "Chat list, English", widthDp = 360, heightDp = 720)
@Composable
private fun PreviewChatList() {
    PulseMeshTheme(themeBrightness = com.kostadinosk.pulsemesh.util.ThemeBrightness.LIGHT) {
        MeshChatScreen(state = MeshUiState(conversations = previewChats), onSendMessage = {}, onBroadcastGpsPin = {})
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Open chat, Greek", widthDp = 360, heightDp = 720)
@Composable
private fun PreviewOpenChatGreek() {
    PulseMeshTheme(themeBrightness = com.kostadinosk.pulsemesh.util.ThemeBrightness.DARK) {
        MeshChatScreen(
            state = MeshUiState(appLanguage = "el", conversations = previewChats, selectedThreadId = "dm_0x1111"),
            onSendMessage = {}, onBroadcastGpsPin = {}, onOpenSos = {}
        )
    }
}
