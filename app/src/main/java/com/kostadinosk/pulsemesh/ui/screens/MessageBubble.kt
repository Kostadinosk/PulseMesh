// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatDialog
import com.kostadinosk.pulsemesh.ui.screens.chat.Delivery
import com.kostadinosk.pulsemesh.ui.screens.chat.DialogText
import com.kostadinosk.pulsemesh.ui.screens.chat.VoiceMessagePlayer
import com.kostadinosk.pulsemesh.ui.screens.chat.WideButton
import com.kostadinosk.pulsemesh.ui.screens.chat.deliveryOf
import com.kostadinosk.pulsemesh.ui.screens.chat.deliveryText
import com.kostadinosk.pulsemesh.ui.screens.chat.failure
import com.kostadinosk.pulsemesh.ui.screens.chat.isKeyPending
import com.kostadinosk.pulsemesh.ui.screens.chat.throughPhones
import com.kostadinosk.pulsemesh.ui.screens.chat.warning
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.waitsForKey
import com.kostadinosk.pulsemesh.viewmodel.isEditable
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MessageBubble(
    packet: MeshPacket,
    onPlayVoiceClip: (String) -> Unit = {},
    playbackState: com.kostadinosk.pulsemesh.voice.VoiceNotePlaybackState = com.kostadinosk.pulsemesh.voice.VoiceNotePlaybackState(),
    onTogglePlayVoiceNote: (packetId: String, content: String, speed: Float) -> Unit = { _, content, _ -> onPlayVoiceClip(content) },
    onSeekVoiceNote: (packetId: String, fraction: Float) -> Unit = { _, _ -> },
    onSetVoiceNoteSpeed: (Float) -> Unit = {},
    onCallBackPeer: (peerId: String, peerName: String) -> Unit = { _, _ -> },
    onRetrySendPacket: (MeshPacket) -> Unit = {},
    onReact: (String) -> Unit = {},
    appLanguage: String = "en",
    onTogglePin: () -> Unit = {},
    onStartReply: (MeshPacket) -> Unit = {},
    onStartEdit: (MeshPacket) -> Unit = {},
    onUnsendMessage: (String) -> Unit = {},
    onDeleteMessageForMe: (String) -> Unit = {},
    /** An edit or unsend of this message has not left the phone yet. */
    isChangeWaiting: Boolean = false,
    /** Off in a chat with one person, where the header already says who writes. */
    showSender: Boolean = true,
    onSaveFile: () -> Unit = {},
    /** The last of several messages one person sent in a row: it has the tail, and the time under it. */
    isLastOfRun: Boolean = true,
    isFirstOfRun: Boolean = true,
    /** Its state is not the one shown at the end of the run, so it says it itself. */
    showOwnState: Boolean = false,
    maxWidth: Dp = 292.dp
) {
    val look = chatLook()
    var showActions by remember(packet.id) { mutableStateOf(false) }
    val timeString = remember(packet.timestamp, appLanguage) { messageTime(packet.timestamp, appLanguage) }
    val isOutgoing = !packet.isIncoming
    var showFullScreenPhoto by remember { mutableStateOf(false) }
    var showRetryConfirmDialog by remember { mutableStateOf(false) }
    var playbackSpeedIdx by remember { mutableIntStateOf(0) }
    val playbackSpeedLabels = remember { listOf("1x", "1.5x", "2x") }
    var lastRetriedAtMs by remember { mutableLongStateOf(0L) }
    val retryBaseTimeMs = if (lastRetriedAtMs > 0L) lastRetriedAtMs else packet.timestamp
    var retryGraceElapsed by remember(packet.id, packet.isDelivered, retryBaseTimeMs) {
        mutableStateOf(packet.isDelivered || (System.currentTimeMillis() - retryBaseTimeMs) >= 6_000L)
    }
    LaunchedEffect(packet.id, packet.isDelivered, retryBaseTimeMs) {
        if (!packet.isDelivered && isOutgoing) {
            val elapsed = System.currentTimeMillis() - retryBaseTimeMs
            val remaining = (6_000L - elapsed).coerceAtLeast(0L)
            if (remaining > 0L) {
                retryGraceElapsed = false
                kotlinx.coroutines.delay(remaining)
            }
            retryGraceElapsed = true
        }
    }

    val transportBadge = remember(packet.transportUsed, packet.transport, isOutgoing, appLanguage) {
        if (isOutgoing) {
            ""
        } else {
            val raw = packet.transportUsed.ifBlank { packet.transport }.uppercase()
            when {
                raw.contains("HYBRID") || raw.contains("INTERNET") || raw.contains("NTFY") || raw.contains("INBOX") -> "Internet"
                raw.contains("WEB") -> tr(appLanguage, "Web Portal", "Δικτυακή πύλη")
                raw.contains("HOTSPOT") || raw.contains("WIFI") || raw.contains("WI-FI") || raw.contains("NAN") || raw.contains("TCP") || raw.contains("UDP") || raw.contains("MDNS") -> tr(appLanguage, "Local Wi-Fi", "Τοπικό Wi-Fi")
                raw.contains("LORA") -> "LoRa"
                raw.contains("BLE") || raw.contains("GATT") || raw.contains("L2CAP") -> "Bluetooth"
                else -> ""
            }
        }
    }

    val ink = if (isOutgoing) look.onOutBubble else look.ink
    val meta = if (isOutgoing) look.onOutBubble.copy(alpha = 0.85f) else look.muted
    // Red or amber text cannot be read on a strong outgoing bubble: there it gets its own background.
    val warningModifier = if (isOutgoing && look.strongOut) {
        Modifier.clip(RoundedCornerShape(6.dp)).background(look.ring).padding(horizontal = 6.dp, vertical = 2.dp)
    } else {
        Modifier
    }
    val actionsLabel = tr(appLanguage, "Message actions", "Ενέργειες μηνύματος")
    val isCallEvent = isCallEvent(packet)
    val isVoiceDrop = isVoiceMessage(packet)
    val delivery = deliveryOf(packet)

    val isImagePacket = packet.content.startsWith("[[PM_IMAGE]]:") || packet.content.startsWith("[[PM_IMG]]:")
    val decodedPhotoAndCaption = remember(packet.content) {
        if (!isImagePacket) {
            null
        } else {
            runCatching {
                val raw = packet.content
                    .removePrefix("[[PM_IMAGE]]:")
                    .removePrefix("[[PM_IMG]]:")
                    .trim()
                val b64 = raw.substringBefore("||").trim()
                val caption = raw.substringAfter("||", "").trim()
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) Pair(bmp.asImageBitmap(), caption) else null
            }.getOrNull()
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
    ) {
        // Who wrote it, where more than one person can
        if (!isOutgoing && showSender && isFirstOfRun) {
            Text(
                text = "${packet.sourceCallsign} (${packet.sourceId})",
                color = look.muted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = maxWidth).padding(start = 6.dp, end = 6.dp, bottom = 3.dp)
            )
        }
        val round = CornerSize(look.bubbleRadius)
        val tail = CornerSize(5.dp)
        val shape = RoundedCornerShape(
            topStart = round, topEnd = round,
            bottomEnd = if (isOutgoing && isLastOfRun) tail else round, bottomStart = if (!isOutgoing && isLastOfRun) tail else round
        )
        CompositionLocalProvider(LocalContentColor provides ink) {
            Column(
                modifier = Modifier
                    .widthIn(max = maxWidth)
                    .bubble(look, isOutgoing, shape)
                    .testTag("bubble_${packet.id}")
                    .semantics { onClick(label = actionsLabel) { showActions = !showActions; true } }
                    .pointerInput(packet.id) { detectTapGestures(onTap = { showActions = !showActions }) }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (packet.replyToId.isNotBlank()) {
                    val bar = if (isOutgoing) ink else look.accent
                    Column(
                        modifier = Modifier
                            .padding(bottom = 6.dp)
                            .drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }
                            .padding(start = 11.dp)
                            .testTag("bubble_reply_quote_${packet.id}")
                    ) {
                        Text(
                            text = packet.replyToSender.removeSuffix(" (Self)").ifBlank { tr(appLanguage, "Reply", "Απάντηση") },
                            color = bar, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(packet.replyToPreview.take(60), color = meta, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                when {
                    isCallEvent -> {
                        val peerIdForCallback = if (isOutgoing) packet.destId else packet.sourceId
                        val peerNameForCallback = packet.sourceCallsign.removeSuffix(" (Self)")
                        Row(
                            modifier = Modifier.testTag("chat_call_event_bubble"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.Call, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                            Text(packet.content, color = ink, fontSize = 16.sp, modifier = Modifier.weight(1f, fill = false))
                            if (com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR) {
                                TextButton(
                                    onClick = { onCallBackPeer(peerIdForCallback, peerNameForCallback) },
                                    modifier = Modifier.testTag("chat_call_back_btn")
                                ) {
                                    Text(
                                        tr(appLanguage, "Call", "Κλήση"), color = if (isOutgoing) ink else look.accent,
                                        fontWeight = FontWeight.Bold, fontSize = 15.sp
                                    )
                                }
                            }
                        }
                    }
                    decodedPhotoAndCaption != null -> {
                        val (imageBitmap, captionText) = decodedPhotoAndCaption
                        Column(modifier = Modifier.testTag("chat_photo_bubble"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = captionText.ifBlank { tr(appLanguage, "Photo", "Φωτογραφία") },
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 220.dp)
                                    .clip(RoundedCornerShape((look.bubbleRadius - 8.dp).coerceAtLeast(3.dp)))
                                    .clickable(onClickLabel = tr(appLanguage, "enlarge", "μεγέθυνση")) { showFullScreenPhoto = true }
                            )
                            if (captionText.isNotBlank()) Text(captionText, fontSize = 16.sp, lineHeight = 22.sp, color = ink)
                        }
                    }
                    isImagePacket -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Outlined.BrokenImage, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                        Text(
                            tr(appLanguage, "This photo did not arrive completely", "Αυτή η φωτογραφία δεν έφτασε ολόκληρη"),
                            color = ink, fontSize = 15.sp
                        )
                    }
                    isVoiceDrop -> {
                        val parsedNote = remember(packet.id, packet.content) {
                            com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(packet.content)
                        }
                        val isThisActive = playbackState.activePacketId == packet.id
                        val totalDurMs = (parsedNote?.durationMs ?: packet.voiceDurationMs).coerceAtLeast(1_000L)
                        val speedValues = remember { listOf(1.0f, 1.5f, 2.0f) }
                        val toggle = { onTogglePlayVoiceNote(packet.id, packet.content, speedValues[playbackSpeedIdx]) }
                        VoiceMessagePlayer(
                            bars = parsedNote?.waveformBars.orEmpty(),
                            timeMs = if (isThisActive) playbackState.positionMs else totalDurMs,
                            isPlaying = isThisActive && playbackState.isPlaying,
                            progress = if (isThisActive && playbackState.durationMs > 0L) {
                                (playbackState.positionMs.toFloat() / playbackState.durationMs).coerceIn(0f, 1f)
                            } else 0f,
                            speedLabel = playbackSpeedLabels[playbackSpeedIdx],
                            isOutgoing = isOutgoing,
                            onTogglePlay = toggle,
                            onSeek = { if (isThisActive) onSeekVoiceNote(packet.id, it) else toggle() },
                            onNextSpeed = {
                                playbackSpeedIdx = (playbackSpeedIdx + 1) % playbackSpeedLabels.size
                                onSetVoiceNoteSpeed(speedValues[playbackSpeedIdx])
                            },
                            modifier = Modifier.testTag("voice_drop_play_bubble"),
                            lang = appLanguage
                        )
                    }
                    packet.isUnsent -> Text(
                        tr(appLanguage, "Message unsent", "Το μήνυμα αναιρέθηκε"),
                        fontSize = 16.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = meta
                    )
                    else -> Text(
                        text = if (packet.editedAtMs > 0L) tr(appLanguage, "${packet.content} (edited)", "${packet.content} (επεξεργασμένο)") else packet.content,
                        fontSize = 16.sp, lineHeight = 22.sp, color = ink
                    )
                }

                @Composable
                fun Note(text: String, color: Color, modifier: Modifier) {
                    Spacer(Modifier.height(4.dp))
                    Text(text, color = color, fontSize = 13.sp, lineHeight = 17.sp, modifier = modifier)
                }
                changeNotice(packet, isChangeWaiting, appLanguage)?.let { notice ->
                    Note(
                        notice, if (isChangeWaiting) look.warning else meta,
                        (if (isChangeWaiting) warningModifier else Modifier).testTag("bubble_change_note_${packet.id}")
                    )
                }
                if (isSessionFailed(packet)) Note(
                    tr(appLanguage, "A secure connection could not be set up", "Δεν ήταν δυνατή η δημιουργία ασφαλούς σύνδεσης"),
                    look.failure, warningModifier.testTag("bubble_session_failed_${packet.id}")
                ) else if (isWaitingForKey(packet)) Note(
                    tr(appLanguage, "Waiting for the encryption key. It stays on this phone until then.", "Αναμονή για το κλειδί κρυπτογράφησης. Μέχρι τότε μένει σε αυτό το κινητό."),
                    look.warning, warningModifier
                )
                if (isLegacyWithoutForwardSecrecy(packet)) Note(
                    tr(
                        appLanguage, "Older encryption: if a key is stolen later, this message could be read",
                        "Παλαιότερη κρυπτογράφηση: αν κλαπεί αργότερα ένα κλειδί, το μήνυμα μπορεί να διαβαστεί"
                    ),
                    look.warning, warningModifier.testTag("bubble_legacy_no_fs_${packet.id}")
                ) else if (isLegacyWithoutPrekey(packet)) Note(
                    tr(
                        appLanguage, "Older, weaker encryption: their app has not sent the newer key",
                        "Παλαιότερη, πιο αδύναμη κρυπτογράφηση: η εφαρμογή τους δεν έχει στείλει το νεότερο κλειδί"
                    ),
                    look.warning, warningModifier.testTag("bubble_legacy_pmdr2_${packet.id}")
                )
                FileNoticeLine(packet, appLanguage, meta, look.warning, warningModifier)
                com.kostadinosk.pulsemesh.ui.components.SaveFileButton(
                    packet, appLanguage, onSaveFile, color = if (isOutgoing) look.onOutBubble else look.accent
                )
            }
        }

        val showReceipt = isOutgoing && !isCallEvent
        val notSent = showReceipt && delivery == Delivery.NOT_SENT
        val isReceived = delivery == Delivery.RECEIVED || delivery == Delivery.READ
        val canRetry = showReceipt && !isKeyPending(packet) &&
            (notSent || (!isReceived && delivery != Delivery.ON_ITS_WAY && retryGraceElapsed))
        val saysState = notSent || delivery == Delivery.WAITING || canRetry
        if (isLastOfRun || showOwnState || packet.isPinned || (showReceipt && saysState) || showActions) {
            // Wraps on a narrow screen or with large text, so Retry never drops off the edge.
            FlowRow(
                modifier = Modifier.widthIn(max = maxWidth).padding(start = 6.dp, end = 6.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (isOutgoing) Alignment.End else Alignment.Start)
            ) {
                val facts = buildList {
                    add(timeString)
                    if (packet.isPinned) add(tr(appLanguage, "pinned", "καρφιτσωμένο"))
                    // How it came here, for whoever taps the message
                    if (showActions && !isOutgoing) {
                        if (transportBadge.isNotBlank()) add(transportBadge)
                        if (packet.hops > 1) add(throughPhones(packet.hops - 1, appLanguage))
                    }
                }.joinToString(", ")
                Row(
                    Modifier.align(Alignment.CenterVertically).then(
                        // Red is not readable on every background.
                        if (notSent) Modifier.raised(look, look.barShape).padding(horizontal = 10.dp, vertical = 4.dp) else Modifier
                    )
                ) {
                    Text(if (showReceipt) "$facts, " else facts, color = look.muted, fontSize = 12.sp, lineHeight = 16.sp, fontFamily = look.metaFont)
                    if (showReceipt) Text(
                        text = deliveryText(delivery, appLanguage),
                        color = if (notSent) look.failure else look.muted,
                        fontSize = 12.sp, lineHeight = 16.sp,
                        fontWeight = if (notSent) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = look.metaFont,
                        modifier = Modifier.testTag("message_delivery_status_${packet.id}")
                    )
                }
                if (canRetry) SmallPill(
                    { showRetryConfirmDialog = true }, "retry_send_message_prompt_${packet.id}", Modifier.align(Alignment.CenterVertically)
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, tint = look.ink, modifier = Modifier.size(16.dp))
                    Text(tr(appLanguage, "Retry", "Επανάληψη"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = look.ink)
                }
            }
        }

        if (packet.reactions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((emoji, actors) in packet.reactions) {
                    SmallPill({ onReact(emoji) }, "reaction_${packet.id}_$emoji") { Text("$emoji ${actors.size}", fontSize = 13.sp, color = look.ink) }
                }
            }
        }

        // Reply, edit, delete, reactions and pin, shown after a tap on the message
        if (showActions) {
            FlowRow(modifier = Modifier.padding(vertical = 4.dp).raised(look, look.shape).padding(horizontal = 4.dp)) {
                @Composable
                fun Action(icon: ImageVector, label: String, tag: String, tint: Color = look.ink, onClick: () -> Unit) {
                    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(tag)) {
                        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
                    }
                }
                if (!packet.isUnsent) {
                    Action(Icons.AutoMirrored.Outlined.Reply, tr(appLanguage, "Reply", "Απάντηση"), "bubble_reply_btn_${packet.id}") { onStartReply(packet) }
                    if (isOutgoing && packet.isEditable()) {
                        Action(Icons.Outlined.Edit, tr(appLanguage, "Edit", "Επεξεργασία"), "bubble_edit_btn_${packet.id}") { onStartEdit(packet) }
                    }
                }
                for (quickEmoji in listOf("👍", "✅", "⚠️")) {
                    Box(
                        modifier = Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onReact(quickEmoji) },
                        contentAlignment = Alignment.Center
                    ) { Text(quickEmoji, fontSize = 20.sp) }
                }
                Action(
                    if (packet.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    if (packet.isPinned) tr(appLanguage, "Unpin", "Ξεκαρφίτσωμα") else tr(appLanguage, "Pin", "Καρφίτσωμα"),
                    "bubble_pin_btn_${packet.id}"
                ) { onTogglePin() }
                if (!packet.isUnsent) {
                    var showDeleteMsgMenu by remember { mutableStateOf(false) }
                    Box {
                        Action(Icons.Outlined.DeleteOutline, tr(appLanguage, "Delete", "Διαγραφή"), "bubble_unsend_btn_${packet.id}", look.failure) { showDeleteMsgMenu = true }
                        DropdownMenu(expanded = showDeleteMsgMenu, onDismissRequest = { showDeleteMsgMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(tr(appLanguage, "Delete for me", "Διαγραφή για εμένα")) },
                                modifier = Modifier.testTag("bubble_delete_for_me_${packet.id}"),
                                onClick = {
                                    showDeleteMsgMenu = false
                                    onDeleteMessageForMe(packet.id)
                                }
                            )
                            if (isOutgoing) DropdownMenuItem(
                                text = { Text(tr(appLanguage, "Unsend for everyone", "Αναίρεση για όλους"), color = look.failure) },
                                modifier = Modifier.testTag("bubble_unsend_all_${packet.id}"),
                                onClick = {
                                    showDeleteMsgMenu = false
                                    onUnsendMessage(packet.id)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRetryConfirmDialog) {
        ChatDialog(
            title = tr(appLanguage, "Not received yet", "Δεν έχει παραδοθεί ακόμα"),
            onDismiss = { showRetryConfirmDialog = false },
            dismissText = tr(appLanguage, "Wait", "Αναμονή"),
            confirm = {
                WideButton(tr(appLanguage, "Send again", "Νέα αποστολή"), {
                    showRetryConfirmDialog = false
                    lastRetriedAtMs = System.currentTimeMillis()
                    onRetrySendPacket(packet)
                }, Modifier.testTag("confirm_retry_send_button"))
            }
        ) {
            DialogText(
                tr(
                    appLanguage, "Their phone has not confirmed this message. Send it again over every connection that is on?",
                    "Το κινητό τους δεν έχει επιβεβαιώσει αυτό το μήνυμα. Να σταλεί ξανά από κάθε ενεργή σύνδεση;"
                )
            )
        }
    }

    if (showFullScreenPhoto && decodedPhotoAndCaption != null) {
        val (imageBitmap, captionText) = decodedPhotoAndCaption
        ChatDialog(
            title = if (isOutgoing) tr(appLanguage, "Your photo", "Η φωτογραφία σας")
            else tr(appLanguage, "Photo from ${packet.sourceCallsign}", "Φωτογραφία από ${packet.sourceCallsign}"),
            onDismiss = { showFullScreenPhoto = false },
            dismissText = tr(appLanguage, "Close", "Κλείσιμο")
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = captionText.ifBlank { tr(appLanguage, "Photo", "Φωτογραφία") },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 420.dp).clip(look.bubbleShape)
            )
            if (captionText.isNotBlank()) DialogText(captionText, look.ink)
            DialogText(listOf(timeString, transportBadge).filter { it.isNotBlank() }.joinToString(", "))
        }
    }
}

/** A small button under a message: 48 dp to touch, smaller to see. */
@Composable
private fun SmallPill(onClick: () -> Unit, tag: String, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val look = chatLook()
    Box(
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.raised(look, look.barShape).padding(horizontal = 11.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), content = content
        )
    }
}

/** "10:42", with the day before it unless that is today. */
internal fun messageTime(timestamp: Long, language: String): String {
    val locale = if (language == "el") Locale.forLanguageTag("el") else Locale.US
    val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(timestamp))
    val day = SimpleDateFormat("d MMM", locale)
    val on = day.format(Date(timestamp))
    return if (on == day.format(Date())) time else "$on $time"
}

// A badge starts with IDs that senders choose. Its end is written by this app, so only the end says anything about a
// message of someone else. What can only be said of an own message is not looked for in theirs.

internal fun isSessionFailed(packet: MeshPacket): Boolean = packet.transport == "SESSION FAILED" ||
    (!packet.isIncoming && packet.rawHexBadge.contains("SECURE SESSION COULD NOT BE ESTABLISHED", ignoreCase = true))

internal fun isWaitingForKey(packet: MeshPacket): Boolean = !packet.isIncoming &&
    (packet.transport == "ECDH KEY PENDING" || packet.rawHexBadge.endsWith("KEY EXCHANGE PENDING]"))

internal fun isLegacyWithoutForwardSecrecy(packet: MeshPacket): Boolean =
    packet.isIncoming && packet.rawHexBadge.endsWith(" | LEGACY_NO_FS]")

internal fun isLegacyWithoutPrekey(packet: MeshPacket): Boolean =
    !packet.isIncoming && packet.rawHexBadge.endsWith(" | PMDR2_NO_PREKEY]")

/** A file of someone's plain offer, in a private chat. */
private val UNENCRYPTED_FILE = Regex(""" \| NOT ENCRYPTED \| FILE [^|]*]$""")

/** A file whose offer arrived encrypted, and an own message that was encrypted. */
private val ENCRYPTED_FILE = Regex(""" \| E2EE FILE [0-9a-f]{16}]$""")
/**
 * Under an own message that was edited or unsent: whether that left this phone, and who still sees what it said.
 * Null for other messages, and for one that was never sent.
 */
internal fun changeNotice(packet: MeshPacket, isWaiting: Boolean, language: String): String? {
    fun tr(en: String, el: String) = tr(language, en, el)
    if (packet.isIncoming || !(packet.isUnsent || packet.editedAtMs > 0L) || packet.waitsForKey()) return null
    return when {
        isWaiting -> tr(
            "Change not sent yet. It waits for the encryption key.",
            "Η αλλαγή δεν στάλθηκε ακόμη. Περιμένει το κλειδί κρυπτογράφησης."
        )
        packet.isUnsent -> tr(
            "Still there for anyone this did not reach, or on PulseMesh older than 2.5.0.",
            "Παραμένει σε όποιον δεν έλαβε την αναίρεση ή έχει PulseMesh παλαιότερο του 2.5.0."
        )
        else -> tr(
            "Anyone this did not reach, or on PulseMesh older than 2.5.0, sees the old text.",
            "Όποιος δεν έλαβε την αλλαγή ή έχει PulseMesh παλαιότερο του 2.5.0 βλέπει το παλιό κείμενο."
        )
    }
}

@Preview(name = "Edit waiting for the key", showBackground = true)
@Composable
private fun PreviewWaitingEditBubble() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        MessageBubble(
            packet = MeshPacket(
                id = "preview_edit", sourceId = "0xA1B2", destId = "0xF0E1", sourceCallsign = "Alpha",
                type = com.kostadinosk.pulsemesh.model.PacketType.TEXT, content = "Meet at the north gate",
                hops = 0, rawHexBadge = "[preview_edit | 0xA1B2->0xF0E1 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]",
                isIncoming = false, editedAtMs = 1L
            ),
            isChangeWaiting = true
        )
    }
}

private val ENCRYPTED_OWN = Regex(""" \| (DOUBLE RATCHET[^|\]]*|PMDR2_NO_PREKEY|GROUP AES-256-GCM)]$""")

/** A file of a public channel, or one that 2.4.9 sent or received: none of them was encrypted. */
private val OTHER_FILE = Regex(""" \| FILE [^|]*]$""")

private enum class FileSecrecy { PUBLIC, PLAIN, SENT, PARTLY_RECEIVED, RECEIVED }

/** Null if the message is not a file, or an own one that has not left this phone encrypted. */
private fun fileSecrecy(packet: MeshPacket): FileSecrecy? {
    if (!packet.content.startsWith("[[PM_FILE]]:") || packet.isUnsent) return null
    val badge = packet.rawHexBadge
    val isPublic = listOf("ALL", "BROADCAST", "ENC_TACNET").any { packet.destId.equals(it, ignoreCase = true) }
    return when {
        UNENCRYPTED_FILE.containsMatchIn(badge) -> FileSecrecy.PLAIN
        isPublic -> FileSecrecy.PUBLIC
        packet.isIncoming && ENCRYPTED_FILE.containsMatchIn(badge) ->
            if (packet.attachmentPath.isBlank() && packet.attachmentSizeBytes > 0L) FileSecrecy.PARTLY_RECEIVED
            else FileSecrecy.RECEIVED
        // A typed text has no size: it is no file.
        !packet.isIncoming && ENCRYPTED_OWN.containsMatchIn(badge) ->
            FileSecrecy.SENT.takeIf { packet.attachmentSizeBytes > 0L }
        OTHER_FILE.containsMatchIn(badge) -> FileSecrecy.PLAIN
        // A file of someone else that nothing shows to be encrypted is not.
        packet.isIncoming && (packet.attachmentPath.isNotBlank() || packet.attachmentSizeBytes > 0L) -> FileSecrecy.PLAIN
        else -> null
    }
}

/** What the chat says under a file: who can read it, and whether it is complete. Null for other messages. */
internal fun fileNotice(packet: MeshPacket, language: String): String? {
    fun tr(en: String, el: String) = tr(language, en, el)
    return when (fileSecrecy(packet)) {
        null -> null
        FileSecrecy.PUBLIC -> tr("Anyone can read this file", "Όλοι μπορούν να διαβάσουν αυτό το αρχείο")
        FileSecrecy.PLAIN -> tr("Not encrypted", "Χωρίς κρυπτογράφηση")
        FileSecrecy.SENT -> tr(
            "Encrypted. Opening it needs PulseMesh 2.5.0 or newer.",
            "Κρυπτογραφημένο. Για να ανοίξει χρειάζεται PulseMesh 2.5.0 ή νεότερο."
        )
        FileSecrecy.PARTLY_RECEIVED ->
            tr("Encrypted. Not received completely yet.", "Κρυπτογραφημένο. Δεν έχει ληφθεί ακόμη ολόκληρο.")
        FileSecrecy.RECEIVED -> tr("Encrypted", "Κρυπτογραφημένο")
    }
}

@Composable
private fun FileNoticeLine(packet: MeshPacket, appLanguage: String, color: Color, warning: Color, warningModifier: Modifier) {
    val notice = fileNotice(packet, appLanguage) ?: return
    val secrecy = fileSecrecy(packet)
    val isEncrypted = secrecy != FileSecrecy.PUBLIC && secrecy != FileSecrecy.PLAIN
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = notice,
        color = if (isEncrypted) color else warning,
        fontSize = 13.sp,
        modifier = (if (isEncrypted) Modifier else warningModifier).testTag("bubble_file_notice_${packet.id}")
    )
}

@Preview(name = "Encrypted file sent", showBackground = true)
@Composable
private fun PreviewFileBubble() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        MessageBubble(
            packet = MeshPacket(
                id = "preview_file", sourceId = "0xA1B2", destId = "0xF0E1", sourceCallsign = "Alpha",
                type = com.kostadinosk.pulsemesh.model.PacketType.TEXT, content = "[[PM_FILE]]:route.gpx (4096B)",
                hops = 0, rawHexBadge = "[preview_file | 0xA1B2->0xF0E1 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]",
                isIncoming = false, attachmentName = "route.gpx", attachmentSizeBytes = 4096L
            )
        )
    }
}

@Composable
private fun RunPreview(lang: String) = PulseMeshTheme {
    fun mine(id: String, text: String, state: String) = MeshPacket(
        id = id, sourceId = "0xA1B2", destId = "0xC3D4", sourceCallsign = "Alpha", type = com.kostadinosk.pulsemesh.model.PacketType.TEXT,
        content = text, hops = 0, rawHexBadge = "[$id]", isIncoming = false, deliveryStatus = state
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        MessageBubble(mine("a", tr(lang, "Yes, about 10 minutes away.", "Ναι, σε 10 λεπτά περίπου."), "READ"), appLanguage = lang, isLastOfRun = false)
        MessageBubble(mine("b", tr(lang, "I took the river path", "Πήρα το μονοπάτι στο ποτάμι"), "NOT_SENT"), appLanguage = lang)
    }
}

@Preview(name = "Two messages in a row, English", showBackground = true)
@Composable
private fun PreviewRun() = RunPreview("en")

@Preview(name = "Two messages in a row, Greek", showBackground = true)
@Composable
private fun PreviewRunGreek() = RunPreview("el")
