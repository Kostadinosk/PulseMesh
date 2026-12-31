// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.ArrowBackIos
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.ChatConversation
import com.kostadinosk.pulsemesh.model.GroupRequest
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.components.KeyChangeNotice
import com.kostadinosk.pulsemesh.ui.components.LetterAvatar
import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.components.NoticePill
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.components.PanelGap
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.components.peopleInReach
import com.kostadinosk.pulsemesh.ui.components.rememberReachClock
import com.kostadinosk.pulsemesh.ui.screens.chat.ButtonKind
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatDialog
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatField
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatFilterRow
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatListFilter
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatListState
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatStrip
import com.kostadinosk.pulsemesh.ui.screens.chat.DialogText
import com.kostadinosk.pulsemesh.ui.screens.chat.FirstRunGuide
import com.kostadinosk.pulsemesh.ui.screens.chat.InConversationSearchBar
import com.kostadinosk.pulsemesh.ui.screens.chat.NewChatButton
import com.kostadinosk.pulsemesh.ui.screens.chat.QuickStatusDialog
import com.kostadinosk.pulsemesh.ui.screens.chat.SearchPill
import com.kostadinosk.pulsemesh.ui.screens.chat.WideButton
import com.kostadinosk.pulsemesh.ui.screens.chat.deliveryOf
import com.kostadinosk.pulsemesh.ui.screens.chat.failure
import com.kostadinosk.pulsemesh.ui.screens.chat.reachLine
import com.kostadinosk.pulsemesh.ui.screens.chat.warning
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import com.kostadinosk.pulsemesh.viewmodel.unknownContactText
import kotlinx.coroutines.launch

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
    /** Search, filter and "New chat" of the list, held by the caller when its buttons are outside the list. */
    chatList: ChatListState = remember { ChatListState(isSearchOpen = true) },
    /** False when the caller shows [NewChatButton] itself. */
    showNewChatButton: Boolean = true,
    modifier: Modifier = Modifier,
    /** SOS in the header of an open chat; null where the chat list with its SOS is also on screen. */
    onOpenSos: (() -> Unit)? = null,
    onOpenConnectHub: (() -> Unit)? = null,
    /** False when the caller has already painted the chat background behind the bars too. */
    drawBackground: Boolean = true,
    /** With Bluetooth off, only people on the same Wi-Fi are in reach. */
    bluetoothOff: Boolean = false
) = ChatTypography {
    val clock = rememberReachClock()
    val inReach = remember(state.nodes, clock, bluetoothOff) { peopleInReach(state, maxOf(clock, System.currentTimeMillis()), bluetoothOff) }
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
            chatList = chatList,
            showNewChatButton = showNewChatButton,
            inReach = inReach,
            modifier = modifier
        )
    } else {
        ConversationThreadView(
            state = state,
            threadId = state.selectedThreadId,
            onBackToList = onBackToList,
            onSendMessage = onSendMessage,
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
            inReach = inReach,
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
    chatList: ChatListState,
    showNewChatButton: Boolean,
    inReach: List<MeshNode>,
    modifier: Modifier = Modifier
) {
    val look = chatLook()

    var newGroupName by remember { mutableStateOf("") }
    var manualMemberNodeId by remember { mutableStateOf("") }
    val selectedMemberIds = remember { mutableStateMapOf<String, Boolean>() }

    var connectUsernameInput by remember { mutableStateOf("") }
    var connectFeedbackText by remember { mutableStateOf("") }
    var connectFeedbackSuccess by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var pendingDeleteConversation by remember { mutableStateOf<ChatConversation?>(null) }

    val discoveredPeers = remember(state.nodes) {
        state.nodes.filter { !it.isSelf }
    }
    // Both dialogs start empty, wherever they were opened from.
    LaunchedEffect(chatList.isAddingByUsername) {
        if (chatList.isAddingByUsername) {
            connectUsernameInput = ""
            connectFeedbackText = ""
        }
    }
    LaunchedEffect(chatList.isCreatingGroup) {
        if (chatList.isCreatingGroup) {
            newGroupName = ""
            manualMemberNodeId = ""
            selectedMemberIds.clear()
            discoveredPeers.forEach { peer -> selectedMemberIds[peer.id] = true }
        }
    }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(chatList.wantsKeyboard) {
        if (chatList.wantsKeyboard) {
            searchFocus.requestFocus()
            chatList.wantsKeyboard = false
        }
    }
    // A search or filter that hides chats is never without its field.
    val showSearch = chatList.isSearchOpen || state.searchQuery.isNotBlank() || chatList.filter != ChatListFilter.ALL
    val barInset = LocalBarInset.current

    val reachIds = remember(inReach) { inReach.map { reachKey(it.id) }.toSet() }
    fun isInReach(c: ChatConversation) = !c.isChannel && !c.isGroup && !c.peerNodeId.isNullOrBlank() && reachKey(c.peerNodeId) in reachIds
    val matchingMessageThreadIds = remember(state.packets, state.searchQuery) {
        val q = state.searchQuery.trim().lowercase()
        if (q.isBlank()) emptySet<String>()
        else state.packets.filter { pkt ->
            pkt.content.lowercase().contains(q) || pkt.sourceCallsign.lowercase().contains(q)
        }.flatMap { pkt ->
            listOf("channel_primary", "dm_${pkt.sourceId}", "dm_${pkt.destId}", pkt.destId)
        }.toSet()
    }
    val filteredConversations = remember(state.conversations, state.searchQuery, chatList.filter, reachIds, matchingMessageThreadIds) {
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
        when (chatList.filter) {
            ChatListFilter.ALL -> queryFiltered
            ChatListFilter.UNREAD -> queryFiltered.filter { it.unreadCount > 0 }
            ChatListFilter.NEARBY_MESH -> queryFiltered.filter(::isInReach)
            ChatListFilter.GROUPS -> queryFiltered.filter { it.isGroup }
        }
    }

    val groupConversations = filteredConversations.filter { it.isGroup }
    val directMessages = filteredConversations.filter { !it.isPinned && !it.isGroup }
    val showSearchControls = showFilters || chatList.filter != ChatListFilter.ALL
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
        if (showSearch) Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = PanelMargin, end = PanelMargin, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SearchPill(
                query = state.searchQuery,
                onQueryChange = onSearchQueryChange,
                hint = tr(state.appLanguage, "Search chats and people", "Αναζήτηση συνομιλιών και ατόμων"),
                fieldModifier = Modifier.focusRequester(searchFocus).testTag("chat_search_bar")
            ) {
                if (state.searchQuery.isNotBlank()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = tr(state.appLanguage, "Clear search", "Καθαρισμός αναζήτησης"), tint = look.muted)
                    }
                }
                IconButton(
                    onClick = {
                        if (showSearchControls) {
                            showFilters = false
                            chatList.filter = ChatListFilter.ALL
                        } else {
                            showFilters = true
                        }
                    },
                    modifier = Modifier.testTag("chat_search_toggle_button")
                ) {
                    Icon(
                        Icons.Default.FilterList,
                        contentDescription = tr(state.appLanguage, "Filter chats", "Φίλτρα συνομιλιών"),
                        tint = if (showSearchControls) look.accent else look.muted
                    )
                }
            }

            if (showSearchControls) ChatFilterRow(
                selected = chatList.filter,
                onSelect = { chatList.filter = it },
                count = { filter ->
                    when (filter) {
                        ChatListFilter.UNREAD -> state.conversations.count { it.unreadCount > 0 }
                        ChatListFilter.NEARBY_MESH -> state.conversations.count(::isInReach)
                        else -> 0
                    }
                },
                appLanguage = state.appLanguage
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("conversation_list_lazy"),
            contentPadding = PaddingValues(top = 4.dp, bottom = if (showNewChatButton) 96.dp else maxOf(barInset, 16.dp))
        ) {
            items(state.groupRequests, key = { "request_${it.group.groupId}_${it.senderId}" }) { request ->
                Box(modifier = Modifier.padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap)) {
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
                Box(modifier = Modifier.padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap)) {
                    com.kostadinosk.pulsemesh.ui.screens.chat.GroupLeaveCard(
                        groupName = group.groupName,
                        memberId = member,
                        language = state.appLanguage,
                        onRemove = { onRemoveGroupMember(group.groupId, member) },
                        onKeep = { onKeepGroupMember(group.groupId, member) }
                    )
                }
            }

            itemsIndexed(everyoneFirst, key = { _, convo -> convo.threadId }) { index, convo ->
                ConversationItemCard(
                    conversation = convo,
                    name = chatName(convo, state.conversations, state.appLanguage),
                    language = state.appLanguage,
                    onClick = { onSelectThread(convo.threadId) },
                    onDeleteClick = { pendingDeleteConversation = convo },
                    first = index == 0,
                    last = index == everyoneFirst.lastIndex,
                    inReach = isInReach(convo)
                )
            }
            if (everyoneFirst.isEmpty() && state.conversations.isNotEmpty()) item(key = "nothing_found") {
                Box(Modifier.fillMaxWidth().padding(horizontal = PanelMargin), contentAlignment = Alignment.Center) {
                    NoticePill(null, look.muted, tr(state.appLanguage, "No chats found", "Δεν βρέθηκαν συνομιλίες"))
                }
            }

            val showGuide = state.showFirstRunGuide && state.searchQuery.isBlank()
            if (showGuide) {
                item(key = "first_run_guide") {
                    FirstRunGuide(
                        language = state.appLanguage,
                        callsign = state.operatorCallsign,
                        hasContact = directMessages.isNotEmpty() || groupConversations.isNotEmpty(),
                        hasSentMessage = state.packets.any { !it.isIncoming && it.type == com.kostadinosk.pulsemesh.model.PacketType.TEXT } ||
                            state.conversations.any { it.lastPacket?.isIncoming == false },
                        onAddContact = { chatList.isAddingByUsername = true },
                        onDismiss = onDismissFirstRunGuide,
                        modifier = Modifier.padding(start = PanelMargin, end = PanelMargin, top = PanelGap)
                    )
                }
            }

            // Nobody to write to yet, and the steps are closed.
            if (!showGuide && directMessages.isEmpty() && groupConversations.isEmpty() && state.searchQuery.isBlank() && chatList.filter == ChatListFilter.ALL) {
                item(key = "empty_peer_quick_connect") {
                    Panel(Modifier.padding(start = PanelMargin, end = PanelMargin, top = PanelGap).testTag("chat_zero_peer_connect_card")) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                tr(state.appLanguage, "No private chats yet", "Δεν υπάρχουν ιδιωτικές συνομιλίες ακόμα"),
                                color = look.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                tr(
                                    state.appLanguage,
                                    "Phones near you appear by themselves. For a friend far away, start a new chat.",
                                    "Τα κινητά κοντά σας εμφανίζονται μόνα τους. Για φίλο μακριά, ξεκινήστε νέα συνομιλία."
                                ),
                                color = look.muted, fontSize = 14.5.sp, lineHeight = 20.sp
                            )
                            FlowRow(
                                modifier = Modifier.padding(top = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                WideButton(tr(state.appLanguage, "Search nearby", "Αναζήτηση κοντά"), onBroadcastGpsPin, Modifier.testTag("ping_mesh_now_button"), ButtonKind.PLAIN)
                                WideButton("iPhone / Web", onOpenWebPortal, Modifier.testTag("chat_open_web_portal"), ButtonKind.PLAIN)
                            }
                        }
                    }
                }
            }
        }
    }

        if (showNewChatButton) {
            NewChatButton(
                chatList, state.appLanguage, onOpenConnectHub,
                Modifier.align(Alignment.BottomEnd).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + barInset), wide = true
            )
        }
    }

    if (chatList.isSendingQuickStatus) {
        QuickStatusDialog(
            language = state.appLanguage,
            voiceOn = state.quickStatusVoiceEnabled,
            lastCode = state.lastQuickStatusCode,
            onSend = {
                onSendQuickStatus(it)
                chatList.isSendingQuickStatus = false
            },
            onToggleVoice = onToggleQuickStatusVoice,
            onDismiss = { chatList.isSendingQuickStatus = false }
        )
    }

    if (chatList.isCreatingGroup) {
        ChatDialog(
            title = tr(state.appLanguage, "New group", "Νέα ομάδα"),
            onDismiss = { chatList.isCreatingGroup = false },
            dismissText = tr(state.appLanguage, "Cancel", "Ακύρωση"),
            confirm = {
                WideButton(tr(state.appLanguage, "Create group", "Δημιουργία ομάδας"), {
                    val chosenPeers = selectedMemberIds.filterValues { it }.keys + manualMemberNodeId.split(",").map { it.trim() }.filter { it.isNotBlank() }
                    val finalName = newGroupName.trim().ifBlank { tr(state.appLanguage, "Mesh Group", "Ομάδα Mesh") }
                    onCreateGroup(finalName, chosenPeers.distinct())
                    chatList.isCreatingGroup = false
                }, Modifier.testTag("confirm_create_group_button"))
            }
        ) {
            ChatField(
                newGroupName, { newGroupName = it }, tr(state.appLanguage, "Group name", "Όνομα ομάδας"),
                Modifier.testTag("group_name_input"), placeholder = tr(state.appLanguage, "Trail team", "Ομάδα πεζοπορίας")
            )
            if (discoveredPeers.isEmpty()) {
                DialogText(
                    tr(
                        state.appLanguage, "Nobody was found nearby yet. Add people by ID below, or create the group now and add them later.",
                        "Δεν βρέθηκε κανείς κοντά ακόμα. Προσθέστε άτομα με ID παρακάτω, ή δημιουργήστε την ομάδα τώρα και προσθέστε τα αργότερα."
                    )
                )
            } else {
                Text(tr(state.appLanguage, "Who is in it", "Ποιοι συμμετέχουν"), color = look.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Column {
                    discoveredPeers.forEachIndexed { index, peer ->
                        if (index > 0) Hairline(48.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(selectedMemberIds[peer.id] == true, role = Role.Checkbox) { selectedMemberIds[peer.id] = it }
                                .testTag("group_pick_${peer.id}")
                                .heightIn(min = 56.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LetterAvatar(peer.callsign, AvatarColors[Math.floorMod("dm_${peer.id}".hashCode(), AvatarColors.size)], 36.dp)
                            Column(Modifier.weight(1f)) {
                                Text(peer.callsign, color = look.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(peer.id, color = look.muted, fontSize = 13.sp)
                            }
                            Checkbox(
                                checked = selectedMemberIds[peer.id] == true, onCheckedChange = null,
                                colors = CheckboxDefaults.colors(checkedColor = look.accent, checkmarkColor = look.onAccent, uncheckedColor = look.muted)
                            )
                        }
                    }
                }
            }
            ChatField(
                manualMemberNodeId, { manualMemberNodeId = it }, tr(state.appLanguage, "More people by ID, optional", "Και άλλοι με ID, προαιρετικά"),
                Modifier.testTag("group_manual_members_input"), placeholder = "0x9B1C, 0x8C3E"
            )
        }
    }

    if (chatList.isAddingByUsername) {
        ChatDialog(
            title = tr(state.appLanguage, "Add a person", "Προσθήκη ατόμου"),
            onDismiss = { chatList.isAddingByUsername = false },
            dismissText = tr(state.appLanguage, "Cancel", "Ακύρωση"),
            confirm = {
                WideButton(
                    text = if (state.isConnectingByUsername) tr(state.appLanguage, "Searching...", "Αναζήτηση...")
                    else tr(state.appLanguage, "Find and chat", "Εύρεση και συνομιλία"),
                    onClick = {
                        onConnectByUsername(connectUsernameInput) { ok, msg ->
                            connectFeedbackSuccess = ok
                            connectFeedbackText = msg
                            if (ok) chatList.isAddingByUsername = false
                        }
                    },
                    enabled = !state.isConnectingByUsername,
                    modifier = Modifier.testTag("username_connect_confirm_button")
                )
            }
        ) {
            DialogText(
                if (state.isInternetEnabled) tr(
                    state.appLanguage, "Type your friend's @username to open an encrypted chat. Phones near you appear by themselves, without a username.",
                    "Γράψτε το @username του φίλου σας για κρυπτογραφημένη συνομιλία. Τα κινητά κοντά σας εμφανίζονται μόνα τους, χωρίς username."
                ) else tr(
                    state.appLanguage, "Phones near you appear by themselves, without a username. To reach a friend far away, turn on the internet in Settings first.",
                    "Τα κινητά κοντά σας εμφανίζονται μόνα τους, χωρίς username. Για φίλο μακριά, ανοίξτε πρώτα το internet στις Ρυθμίσεις."
                )
            )
            ChatField(
                connectUsernameInput, { connectUsernameInput = it.lowercase().replace(" ", "") },
                tr(state.appLanguage, "Their username", "Το username του"), Modifier.testTag("username_connect_input"), prefix = "@"
            )
            if (connectFeedbackText.isNotBlank()) DialogText(connectFeedbackText, if (connectFeedbackSuccess) look.ink else look.failure)
        }
    }

    pendingDeleteConversation?.let { target ->
        DeleteChatDialog(
            title = target.title, isChannel = target.isChannel, isGroup = target.isGroup, language = state.appLanguage,
            modifier = Modifier.testTag("chat_long_press_dialog"), confirmTag = "confirm_delete_chat_button",
            onDismiss = { pendingDeleteConversation = null }
        ) {
            if (target.isGroup) onLeaveAndDeleteGroup(target.groupId ?: target.threadId) else onDeleteThread(target.threadId)
            pendingDeleteConversation = null
        }
    }
}

/** Node IDs are written with and without "0x". */
private fun reachKey(id: String) = id.trim().uppercase().removePrefix("0X")

@Composable
private fun DeleteChatDialog(
    title: String, isChannel: Boolean, isGroup: Boolean, language: String, confirmTag: String,
    onDismiss: () -> Unit, modifier: Modifier = Modifier, onConfirm: () -> Unit
) = ChatDialog(
    title = when {
        isChannel -> tr(language, "Clear these messages?", "Εκκαθάριση αυτών των μηνυμάτων;")
        isGroup -> tr(language, "Leave and delete this group?", "Αποχώρηση και διαγραφή της ομάδας;")
        else -> tr(language, "Delete this chat?", "Διαγραφή αυτής της συνομιλίας;")
    },
    onDismiss = onDismiss,
    modifier = modifier,
    dismissText = tr(language, "Cancel", "Ακύρωση"),
    confirm = {
        WideButton(
            when {
                isChannel -> tr(language, "Clear", "Εκκαθάριση")
                isGroup -> tr(language, "Leave and delete", "Αποχώρηση και διαγραφή")
                else -> tr(language, "Delete", "Διαγραφή")
            },
            onConfirm, Modifier.testTag(confirmTag), ButtonKind.RED
        )
    }
) {
    DialogText(
        when {
            isChannel -> tr(language, "All messages in \"$title\" will be deleted from this phone.", "Όλα τα μηνύματα στο \"$title\" θα διαγραφούν από αυτό το κινητό.")
            isGroup -> tr(language, "You leave \"$title\", and all its messages are deleted from this phone.", "Φεύγετε από την ομάδα \"$title\" και όλα τα μηνύματά της διαγράφονται από αυτό το κινητό.")
            else -> tr(language, "\"$title\" and all its messages will be deleted from this phone.", "Η συνομιλία \"$title\" και όλα τα μηνύματά της θα διαγραφούν από αυτό το κινητό.")
        }
    )
}

@Composable
private fun ConversationThreadView(
    state: MeshUiState,
    threadId: String,
    onBackToList: () -> Unit,
    onSendMessage: (String) -> Unit,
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
    inReach: List<MeshNode>,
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
    var showSharePosition by remember(threadId) { mutableStateOf(false) }
    var pendingPhotoCaption by remember { mutableStateOf("") }
    var isRecordingVoiceNote by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val saveFile = com.kostadinosk.pulsemesh.ui.components.rememberFileSaver(state.appLanguage)

    if (showSharePosition) {
        com.kostadinosk.pulsemesh.ui.screens.chat.SharePositionDialog(
            language = state.appLanguage, latitude = state.userLatitude, longitude = state.userLongitude, isFresh = state.isGpsLocked,
            isPublic = threadId == EVERYONE_THREAD,
            onSend = {
                showSharePosition = false
                onSendMessage(it)
            },
            onDismiss = { showSharePosition = false }
        )
    }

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

    val look = chatLook()
    val currentConvo = state.conversations.find { it.threadId == threadId }
    val threadTitle = currentConvo?.title ?: threadId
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
        val peerInReach = inReach.find { isDm && reachKey(it.id) == reachKey(dmPeerId) }
        val statusText = when {
            currentConvo == null -> null
            isGroup -> tr(state.appLanguage, "Encrypted, ${currentConvo.memberIds.size} members", "Κρυπτογραφημένη, ${currentConvo.memberIds.size} μέλη")
            isDm -> reachLine(peerInReach, state.appLanguage)
            threadId == EVERYONE_THREAD -> tr(state.appLanguage, "Public chat", "Δημόσια συνομιλία")
            currentConvo.isEncrypted -> tr(state.appLanguage, "Encrypted channel", "Κρυπτογραφημένο κανάλι")
            else -> tr(state.appLanguage, "Public channel", "Δημόσιο κανάλι")
        }
        val hasCall = com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR && isDm && dmPeerId.isNotBlank()
        val hasGroupButton = isGroup && !currentConvo?.groupId.isNullOrBlank()
        // Call, group and SOS move to their own line when they would leave the name too little room.
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val actionsWidth = (if (hasCall) 40.dp else 0.dp) + (if (hasGroupButton) 40.dp else 0.dp) +
            (if (onOpenSos != null) 24.dp + 32.dp * fontScale else 0.dp)
        val actionsInHeader = screenWidth - 161.dp - actionsWidth >= 60.dp * fontScale
        val headerActions: @Composable () -> Unit = {
            if (hasCall) {
                val peerNode = dmPeerNode ?: MeshNode(id = dmPeerId, callsign = threadTitle)
                IconButton(onClick = { onStartCall(peerNode) }, modifier = Modifier.size(40.dp, 48.dp).testTag("chat_direct_call_button")) {
                    Icon(Icons.Outlined.Call, contentDescription = tr(state.appLanguage, "Call $displayName", "Κλήση: $displayName"), tint = look.ink, modifier = Modifier.size(23.dp))
                }
            }
            if (hasGroupButton) {
                IconButton(onClick = { showGroupMgmtDialog = true }, modifier = Modifier.size(40.dp, 48.dp).testTag("chat_group_mgmt_button")) {
                    Icon(Icons.Outlined.ManageAccounts, contentDescription = tr(state.appLanguage, "Manage group", "Διαχείριση ομάδας"), tint = look.ink, modifier = Modifier.size(24.dp))
                }
            }
            if (onOpenSos != null) com.kostadinosk.pulsemesh.ui.components.SosButton(state = state, onOpenSosDrawer = onOpenSos, horizontalPadding = 11.dp)
        }
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp).raised(look, look.headerShape)) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBackToList, modifier = Modifier.size(40.dp, 48.dp).testTag("chat_back_button")) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBackIos, contentDescription = tr(state.appLanguage, "Back to chats", "Πίσω στις συνομιλίες"), tint = look.ink, modifier = Modifier.padding(start = 5.dp).size(20.dp))
                }
                ChatAvatar(currentConvo, threadId, displayName, 42.dp, state.appLanguage, showOnline = peerInReach != null)
                Column(modifier = Modifier.weight(1f).padding(start = 9.dp, end = 2.dp)) {
                    Text(
                        text = displayName, color = look.ink, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }
                    )
                    if (statusText != null) Text(
                        statusText, color = look.muted, fontSize = 12.5.sp, lineHeight = 16.sp, fontFamily = look.metaFont,
                        modifier = Modifier.testTag("chat_status_line")
                    )
                }
                if (actionsInHeader) headerActions()
                ThreadMenu(
                    language = state.appLanguage, burnSeconds = activeThreadBurnSec, isChannel = currentConvo?.isChannel == true, isGroup = isGroup,
                    onConnectWifi = if (showWifiConnect) connectViaWifi else null,
                    onSearch = {
                        showThreadSearch = !showThreadSearch
                        if (!showThreadSearch) {
                            threadSearchQuery = ""
                            onSearchActiveThread("")
                        }
                    },
                    onSetBurn = { onSetThreadBurnTtl(threadId, it) },
                    onSharePosition = { showSharePosition = true },
                    onSafetyNumber = if (isDm && dmPeerId.isNotBlank()) ({ onOpenSafetyNumber(dmPeerId, threadTitle) }) else null,
                    onDelete = { showDeleteThreadDialog = true }
                )
            }
            if (!actionsInHeader && actionsWidth > 0.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 10.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) { headerActions() }
            }
        }
        // Warnings about this chat stay on screen while the messages scroll.
        val pillPlace = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 4.dp)
        if (isDm && !dmVerified) {
            Box(
                pillPlace.clickable(
                    role = Role.Button, onClickLabel = tr(state.appLanguage, "check safety number", "έλεγχος αριθμού ασφαλείας")
                ) { onOpenSafetyNumber(dmPeerId, threadTitle) }.testTag("chat_unverified_note")
            ) {
                NoticePill(
                    Icons.Outlined.GppMaybe, look.warning,
                    tr(state.appLanguage, "Unknown contact. End-to-end encrypted.", "Άγνωστη επαφή. Κρυπτογραφημένη συνομιλία.")
                )
            }
        }
        if (threadId == EVERYONE_THREAD) {
            NoticePill(Icons.Outlined.LockOpen, look.warning, everyoneWarning(state.appLanguage), pillPlace.testTag("chat_readers_note"))
        }

        if (state.dmSecurityErrorBanner.isNotBlank()) {
            ChatStrip(
                Icons.Default.ErrorOutline, state.dmSecurityErrorBanner, Modifier.testTag("dm_security_error_banner"),
                tint = look.failure, maxLines = Int.MAX_VALUE
            )
        }

        KeyChangeNotice(
            notice = currentConvo?.keyNotice ?: KeyNotice.NONE,
            appLanguage = state.appLanguage,
            onCheck = { currentConvo?.peerNodeId?.let { onOpenSafetyNumber(it, currentConvo.title) } }
        )

        val onlyYouNote: @Composable (Modifier) -> Unit = { place ->
            Text(
                text = tr(state.appLanguage, "Only you and $displayName can read this chat", "Μόνο εσείς και $displayName μπορείτε να διαβάσετε αυτή τη συνομιλία"),
                color = look.muted, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = place.raised(look, look.barShape).padding(horizontal = 12.dp, vertical = 5.dp).testTag("chat_readers_note")
            )
        }

        if (showDeleteThreadDialog) {
            DeleteChatDialog(
                title = threadTitle, isChannel = currentConvo?.isChannel == true, isGroup = isGroup, language = state.appLanguage,
                confirmTag = "confirm_delete_thread_button", onDismiss = { showDeleteThreadDialog = false }
            ) {
                showDeleteThreadDialog = false
                if (isGroup) onLeaveAndDeleteGroup(currentConvo?.groupId ?: threadId) else onDeleteThread(threadId)
            }
        }

        if (pinnedPacket != null) ChatStrip(Icons.Outlined.PushPin, packetPreview(pinnedPacket, state.appLanguage), Modifier.testTag("chat_pinned_strip"))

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
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
            ) {
                if (onlyTheTwo) onlyYouNote(Modifier)
                NoticePill(
                    null, look.muted,
                    if (threadSearchQuery.isNotBlank()) tr(state.appLanguage, "No messages found", "Δεν βρέθηκαν μηνύματα")
                    else tr(state.appLanguage, "No messages yet", "Κανένα μήνυμα ακόμα")
                )
            }
        } else {
            val bubbleWidth = ((screenWidth - 32.dp) * 0.78f).coerceIn(200.dp, 480.dp)
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("chat_messages"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
            ) {
                // The list runs from the bottom up: index - 1 is the next message, index + 1 the one before.
                itemsIndexed(filteredPackets, key = { _, packet -> packet.id }) { index, packet ->
                    val next = filteredPackets.getOrNull(index - 1)?.takeIf { sameRun(packet, it) }
                    val first = filteredPackets.getOrNull(index + 1)?.let { sameRun(it, packet) } != true
                    Box(Modifier.padding(top = if (first) 10.dp else 3.dp)) {
                        MessageBubble(
                            packet = packet,
                            onPlayVoiceClip = onPlayVoiceClip,
                            playbackState = state.voiceNotePlaybackState,
                            onTogglePlayVoiceNote = onTogglePlayVoiceNote,
                            onSeekVoiceNote = onSeekVoiceNote,
                            onSetVoiceNoteSpeed = onSetVoiceNoteSpeed,
                            onCallBackPeer = { peerId, peerName ->
                                onStartCall(state.nodes.firstOrNull { it.id.equals(peerId, ignoreCase = true) } ?: MeshNode(id = peerId, callsign = peerName))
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
                            onSaveFile = { saveFile(packet) },
                            isLastOfRun = next == null,
                            isFirstOfRun = first,
                            showOwnState = next != null && !packet.isIncoming && deliveryOf(packet) != deliveryOf(next),
                            maxWidth = bubbleWidth
                        )
                    }
                }
                // These stand above the oldest message.
                if (onlyTheTwo) item(key = "only_you") {
                    Box(Modifier.fillMaxWidth().padding(bottom = 2.dp), contentAlignment = Alignment.Center) { onlyYouNote(Modifier) }
                }
                if (state.hasOlderMessages) item(key = "load_older") {
                    Box(Modifier.fillMaxWidth().padding(bottom = 10.dp), contentAlignment = Alignment.Center) {
                        WideButton(tr(state.appLanguage, "Load older messages", "Φόρτωση παλαιότερων μηνυμάτων"), onLoadOlder, Modifier.testTag("chat_load_older"), ButtonKind.PLAIN)
                    }
                }
            }
        }

        val activeTyping = state.typingPeersByThread[threadId]
        if (activeTyping != null) {
            Text(
                text = tr(state.appLanguage, "${activeTyping.first} is typing...", "${activeTyping.first} πληκτρολογεί..."),
                color = look.muted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 2.dp).testTag("chat_typing_indicator")
            )
        }

        state.fileTransfers.values.filter { it.threadId == threadId }.forEach { ft ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .raised(look)
                    .testTag("chat_file_attachment_card")
                    .heightIn(min = 52.dp)
                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.AttachFile, contentDescription = null, tint = look.accent, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "${ft.fileName} (${ft.completedChunks}/${ft.totalChunks})", color = look.ink, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    LinearProgressIndicator(
                        progress = { ft.fraction }, color = look.accent, trackColor = look.hairline,
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                    )
                }
                if (ft.state == com.kostadinosk.pulsemesh.viewmodel.controllers.FileTransferState.PAUSED) {
                    TextButton(onClick = { onResumeFileTransfer(ft.transferId) }) {
                        Text(tr(state.appLanguage, "Resume", "Συνέχιση"), color = look.accent, fontWeight = FontWeight.SemiBold)
                    }
                } else if (ft.state == com.kostadinosk.pulsemesh.viewmodel.controllers.FileTransferState.ACTIVE) {
                    TextButton(onClick = { onPauseFileTransfer(ft.transferId) }) {
                        Text(tr(state.appLanguage, "Pause", "Παύση"), color = look.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        state.replyingToPacket?.let { target ->
            val who = target.sourceCallsign.removeSuffix(" (Self)")
            val what = packetPreview(target, state.appLanguage).take(60)
            ChatStrip(
                Icons.AutoMirrored.Outlined.Reply,
                tr(state.appLanguage, "Reply to $who: $what", "Απάντηση σε $who: $what"),
                Modifier.testTag("chat_reply_banner"),
                closeLabel = tr(state.appLanguage, "Cancel reply", "Ακύρωση απάντησης"), onClose = onClearReply
            )
        }
        state.editingPacket?.let { target ->
            ChatStrip(
                Icons.Outlined.Edit,
                tr(state.appLanguage, "Editing: ${target.content.take(60)}", "Επεξεργασία: ${target.content.take(60)}"),
                Modifier.testTag("chat_edit_banner"),
                closeLabel = tr(state.appLanguage, "Cancel edit", "Ακύρωση επεξεργασίας"),
                onClose = {
                    onClearEdit()
                    textInput = ""
                }
            )
        }

        // Hold the microphone to record, slide left to cancel, slide up to keep recording without holding.
        val vnRec = state.voiceNoteRecordingState
        if (isRecordingVoiceNote || vnRec.isRecording) {
            val recSec = (vnRec.elapsedMs / 1000L).toInt()
            val recTimerText = "%d:%02d".format(recSec / 60, recSec % 60)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .raised(look)
                    .testTag("chat_voice_note_recording_bar")
                    .heightIn(min = 56.dp)
                    .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(look.failure))
                Text(recTimerText, color = look.ink, fontFamily = look.metaFont, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    text = if (vnRec.isLocked) tr(state.appLanguage, "Recording, hands free", "Εγγραφή χωρίς κράτημα")
                    else tr(state.appLanguage, "Slide left to cancel, up to let go", "Σύρετε αριστερά για ακύρωση, πάνω για να αφήσετε"),
                    color = look.muted, fontSize = 13.5.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f)
                )
                if (vnRec.isLocked) {
                    IconButton(
                        onClick = {
                            isRecordingVoiceNote = false
                            onCancelVoiceNoteRecording()
                        },
                        modifier = Modifier.size(48.dp).testTag("voice_note_locked_cancel_btn")
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = tr(state.appLanguage, "Delete recording", "Διαγραφή εγγραφής"), tint = look.failure)
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .glossy(look, look.barShape)
                            .clickable(role = Role.Button) {
                                isRecordingVoiceNote = false
                                onFinishVoiceNoteRecording()
                            }
                            .testTag("voice_note_locked_send_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = tr(state.appLanguage, "Send voice message", "Αποστολή φωνητικού μηνύματος"), tint = look.onFill, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }

        if (isUnknownContact) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(bottom = 8.dp)) {
                ChatStrip(
                    Icons.Default.ErrorOutline, unknownContactText(state.appLanguage), Modifier.testTag("chat_unknown_contact_notice"),
                    tint = look.warning, maxLines = Int.MAX_VALUE
                )
            }
        }

        // Composer: attach, message, hold to record, send
        if (!isUnknownContact) Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f).raised(look, look.barShape).heightIn(min = 54.dp).padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        pendingPhotoCaption = textInput
                        showPhotoPickerModal = true
                    },
                    modifier = Modifier.size(44.dp, 48.dp).testTag("chat_attach_photo_button")
                ) {
                    Icon(Icons.Outlined.AttachFile, contentDescription = tr(state.appLanguage, "Attach a photo or file", "Επισύναψη φωτογραφίας ή αρχείου"), tint = look.muted, modifier = Modifier.size(23.dp))
                }
                BasicTextField(
                    value = textInput,
                    onValueChange = {
                        textInput = it
                        onTypingChanged(it.isNotBlank())
                    },
                    modifier = Modifier.weight(1f).testTag("chat_input_field"),
                    textStyle = TextStyle(color = look.ink, fontSize = 16.sp, lineHeight = 21.sp),
                    cursorBrush = SolidColor(look.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    maxLines = 4,
                    decorationBox = { field ->
                        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                            if (textInput.isEmpty()) Text(tr(state.appLanguage, "Message", "Μήνυμα"), fontSize = 16.sp, color = look.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            field()
                        }
                    }
                )

                val curStartRec by rememberUpdatedState(onStartVoiceNoteRecording)
                val curLockRec by rememberUpdatedState(onLockVoiceNoteRecording)
                val curCancelRec by rememberUpdatedState(onCancelVoiceNoteRecording)
                val curFinishRec by rememberUpdatedState(onFinishVoiceNoteRecording)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(look.buttonShape)
                        .background(if (isRecordingVoiceNote || vnRec.isRecording) look.red.at(0.5f) else Color.Transparent)
                        // Holding a finger down is not possible with TalkBack: there one tap records hands free.
                        .semantics {
                            role = Role.Button
                            onClick(tr(state.appLanguage, "record hands free", "εγγραφή χωρίς κράτημα")) {
                                curStartRec()
                                curLockRec()
                                true
                            }
                        }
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
                        imageVector = if (vnRec.isLocked) Icons.Outlined.Lock else Icons.Outlined.Mic,
                        contentDescription = tr(state.appLanguage, "Hold to record a voice message", "Κρατήστε πατημένο για εγγραφή φωνητικού μηνύματος"),
                        tint = if (isRecordingVoiceNote || vnRec.isRecording) Color.White else look.muted,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            val canSend = textInput.isNotBlank()
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .glossy(look, look.barShape)
                    .clickable(role = Role.Button) {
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
                    }
                    .testTag("chat_send_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = tr(state.appLanguage, "Send message", "Αποστολή μηνύματος"),
                    tint = look.onFill,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }

    if (showPhotoPickerModal) {
        AttachDialog(
            language = state.appLanguage,
            caption = pendingPhotoCaption,
            onCaption = { pendingPhotoCaption = it },
            onDismiss = { showPhotoPickerModal = false },
            onQuickReply = onSendMessage,
            onGallery = { galleryLauncher.launch("image/*") },
            onCamera = { cameraLauncher.launch(null) },
            onPositionCard = onSendTacticalSnap,
            onFile = { fileLauncher.launch("*/*") }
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


/** Messages one person sent within five minutes stand together, with one time under the last. A call stands alone. */
private fun sameRun(earlier: MeshPacket, later: MeshPacket): Boolean =
    earlier.isIncoming == later.isIncoming && (!earlier.isIncoming || earlier.sourceId == later.sourceId) &&
        later.timestamp - earlier.timestamp in 0L..300_000L && !isCallEvent(earlier) && !isCallEvent(later)

/** Search, disappearing messages, position, Wi-Fi link, safety number and delete. */
@Composable
private fun ThreadMenu(
    language: String, burnSeconds: Int, isChannel: Boolean, isGroup: Boolean,
    onConnectWifi: (() -> Unit)?, onSearch: () -> Unit, onSetBurn: (Int) -> Unit, onSharePosition: () -> Unit,
    onSafetyNumber: (() -> Unit)?, onDelete: () -> Unit
) {
    val look = chatLook()
    var open by remember { mutableStateOf(false) }
    @Composable
    fun Item(icon: ImageVector, text: String, tag: String, color: Color = Color.Unspecified, keepOpen: Boolean = false, onClick: () -> Unit) = DropdownMenuItem(
        text = { Text(text, color = color) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = if (color == Color.Unspecified) LocalContentColor.current else color) },
        modifier = Modifier.testTag(tag),
        onClick = {
            if (!keepOpen) open = false
            onClick()
        }
    )
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(36.dp, 48.dp).testTag("chat_thread_more_button")) {
            Icon(Icons.Default.MoreVert, contentDescription = tr(language, "Chat options", "Επιλογές συνομιλίας"), tint = look.ink)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onConnectWifi != null) Item(Icons.Outlined.WifiTethering, tr(language, "Connect over Wi-Fi", "Σύνδεση μέσω Wi-Fi"), "chat_connect_wifi_button", onClick = onConnectWifi)
            Item(Icons.Outlined.Search, tr(language, "Search messages", "Αναζήτηση μηνυμάτων"), "chat_thread_search_toggle", onClick = onSearch)
            val burn = when (burnSeconds) {
                0 -> tr(language, "off", "όχι")
                60 -> tr(language, "1 minute", "1 λεπτό")
                300 -> tr(language, "5 minutes", "5 λεπτά")
                3600 -> tr(language, "1 hour", "1 ώρα")
                86400 -> tr(language, "24 hours", "24 ώρες")
                else -> tr(language, "$burnSeconds seconds", "$burnSeconds δευτερόλεπτα")
            }
            Item(Icons.Outlined.Timer, tr(language, "Disappearing messages: $burn", "Μηνύματα που σβήνονται: $burn"), "chat_disappearing_btn", keepOpen = true) {
                val steps = listOf(0, 60, 300, 3600, 86400)
                onSetBurn(steps[(steps.indexOf(burnSeconds).coerceAtLeast(0) + 1) % steps.size])
            }
            Item(Icons.Outlined.MyLocation, tr(language, "Send my location", "Αποστολή της θέσης μου"), "chat_share_position_btn", onClick = onSharePosition)
            if (onSafetyNumber != null) Item(Icons.Outlined.VerifiedUser, tr(language, "Check safety number", "Έλεγχος αριθμού ασφαλείας"), "chat_safety_number_btn", onClick = onSafetyNumber)
            Item(
                Icons.Outlined.DeleteOutline,
                when {
                    isChannel -> tr(language, "Clear messages", "Εκκαθάριση μηνυμάτων")
                    isGroup -> tr(language, "Leave and delete group", "Αποχώρηση και διαγραφή ομάδας")
                    else -> tr(language, "Delete chat", "Διαγραφή συνομιλίας")
                },
                "chat_thread_delete_btn", look.failure, onClick = onDelete
            )
        }
    }
}

/** What can be sent besides text. Every choice closes it. */
@Composable
private fun AttachDialog(
    language: String, caption: String, onCaption: (String) -> Unit, onDismiss: () -> Unit, onQuickReply: (String) -> Unit,
    onGallery: () -> Unit, onCamera: () -> Unit, onPositionCard: () -> Unit, onFile: () -> Unit
) = ChatDialog(
    title = tr(language, "Send", "Αποστολή"),
    onDismiss = onDismiss,
    dismissText = tr(language, "Cancel", "Ακύρωση")
) {
    val look = chatLook()
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val quickReplies = if (language == "el") listOf("Όλα καλά", "Έρχομαι", "Ελήφθη", "Αναμονή") else listOf("All OK", "On my way", "Copy", "Standby")
        for (reply in quickReplies) WideButton(reply, {
            onDismiss()
            onQuickReply(reply)
        }, kind = ButtonKind.PLAIN)
    }
    @Composable
    fun Choice(icon: ImageVector, text: String, tag: String, onClick: () -> Unit) = Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) {
                onDismiss()
                onClick()
            }
            .testTag(tag)
            .heightIn(min = 54.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = look.accent, modifier = Modifier.size(24.dp))
        Text(text, color = look.ink, fontSize = 16.5.sp, fontWeight = FontWeight.Medium)
    }
    Column {
        Choice(Icons.Outlined.PhotoLibrary, tr(language, "Photo from the gallery", "Φωτογραφία από τη συλλογή"), "photo_picker_gallery_button", onGallery)
        Hairline(38.dp)
        Choice(Icons.Outlined.PhotoCamera, tr(language, "Take a photo", "Λήψη φωτογραφίας"), "photo_picker_camera_button", onCamera)
        Hairline(38.dp)
        Choice(Icons.Outlined.AttachFile, tr(language, "File", "Αρχείο"), "photo_picker_file_button", onFile)
        Hairline(38.dp)
        Choice(Icons.Outlined.Badge, tr(language, "Card with my status", "Κάρτα με την κατάστασή μου"), "photo_picker_tactical_snap_button", onPositionCard)
    }
    ChatField(caption, onCaption, tr(language, "Text under the photo, optional", "Κείμενο κάτω από τη φωτογραφία, προαιρετικά"))
    DialogText(tr(language, "Photos are made smaller before they are sent.", "Οι φωτογραφίες μικραίνουν πριν σταλούν."))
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

@androidx.compose.ui.tooling.preview.Preview(name = "Chat list, Greek", widthDp = 360, heightDp = 720)
@Composable
private fun PreviewChatListGreek() {
    PulseMeshTheme(themeBrightness = com.kostadinosk.pulsemesh.util.ThemeBrightness.LIGHT) {
        MeshChatScreen(state = MeshUiState(appLanguage = "el", conversations = previewChats), onSendMessage = {}, onBroadcastGpsPin = {})
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Open chat, Greek", widthDp = 360, heightDp = 720)
@Composable
private fun PreviewOpenChatGreek() = OpenChatPreview("el")

@androidx.compose.ui.tooling.preview.Preview(name = "Open chat, English", widthDp = 360, heightDp = 720)
@Composable
private fun PreviewOpenChat() = OpenChatPreview("en")

@Composable
private fun OpenChatPreview(lang: String) {
    PulseMeshTheme(themeBrightness = com.kostadinosk.pulsemesh.util.ThemeBrightness.DARK) {
        MeshChatScreen(
            state = MeshUiState(appLanguage = lang, conversations = previewChats, selectedThreadId = "dm_0x1111"),
            onSendMessage = {}, onBroadcastGpsPin = {}, onOpenSos = {}
        )
    }
}
