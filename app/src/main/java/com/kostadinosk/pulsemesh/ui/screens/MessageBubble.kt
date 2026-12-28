// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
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

@Composable
internal fun MessageBubble(
    packet: MeshPacket,
    isSimpleMode: Boolean = false,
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
    onSaveFile: () -> Unit = {}
) {
    val p = LocalPulsePalette.current
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val timeString = remember(packet.timestamp) { timeFormat.format(Date(packet.timestamp)) }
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

    val transportBadge = remember(packet.transportUsed, packet.transport, isOutgoing) {
        if (isOutgoing) {
            ""
        } else {
            val raw = packet.transportUsed.ifBlank { packet.transport }.uppercase()
            when {
                raw.contains("HYBRID") || raw.contains("INTERNET") || raw.contains("NTFY") || raw.contains("INBOX") -> "Internet"
                raw.contains("WEB") -> "Web Portal"
                raw.contains("HOTSPOT") || raw.contains("WIFI") || raw.contains("WI-FI") || raw.contains("NAN") || raw.contains("TCP") || raw.contains("UDP") || raw.contains("MDNS") -> "Local Wi-Fi"
                raw.contains("LORA") -> "LoRa"
                raw.contains("BLE") || raw.contains("GATT") || raw.contains("L2CAP") -> "Bluetooth"
                else -> ""
            }
        }
    }

    val bubbleShape = when {
        p.isAero -> RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomStart = if (isOutgoing) 20.dp else 6.dp,
            bottomEnd = if (isOutgoing) 6.dp else 20.dp
        )
        p.isOriginal -> RoundedCornerShape(12.dp)
        isSimpleMode -> RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 18.dp,
            bottomStart = if (isOutgoing) 18.dp else 4.dp,
            bottomEnd = if (isOutgoing) 4.dp else 18.dp
        )
        else -> CutCornerShape(
            topStart = if (isOutgoing) 12.dp else 2.dp,
            topEnd = if (isOutgoing) 2.dp else 12.dp,
            bottomStart = if (isOutgoing) 12.dp else 0.dp,
            bottomEnd = if (isOutgoing) 0.dp else 12.dp
        )
    }
    val accentColor = if (isOutgoing) p.emerald else p.cyan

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
        Surface(
            color = if (p.isAero) Color.Transparent else if (isOutgoing) p.outgoingBubbleBg else p.incomingBubbleBg,
            shape = bubbleShape,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (isOutgoing) p.emerald.copy(alpha = 0.55f) else p.border
            ),
            modifier = Modifier
                .widthIn(max = 292.dp)
                .aeroGlassPanel(
                    palette = p,
                    cornerRadius = 20.dp,
                    tint = if (isOutgoing) p.outgoingBubbleBg else p.incomingBubbleBg,
                    borderColor = if (isOutgoing) p.emerald else p.border
                )
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                // Header (Accent dot + Sender callsign + timestamp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(accentColor)
                        )
                        Text(
                            text = if (isOutgoing) "${com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Self", "Εγώ")} (${packet.sourceId})" else "${packet.sourceCallsign} (${packet.sourceId})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = accentColor
                            )
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    Text(
                        text = timeString,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.textSecondary
                        )
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                if (packet.replyToId.isNotBlank()) {
                    Surface(
                        color = p.surfaceVariant.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(6.dp),
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, p.cyan.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                            .testTag("bubble_reply_quote_${packet.id}")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            Text(
                                text = "↩ ${packet.replyToSender.ifBlank { "Reply" }}",
                                color = p.cyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = packet.replyToPreview.take(60),
                                color = p.textSecondary,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val isCallEvent = packet.attachmentMime.equals("pulsemesh/call-event", ignoreCase = true) ||
                    packet.transport.equals("VOICE CALL", ignoreCase = true)
                val isVoiceDrop = packet.content.startsWith("[[PM_VOICENOTE]]:") ||
                    packet.content.startsWith("[[PM_VOICEDROP]]:") ||
                    packet.content.startsWith("[[PM_AUDIO]]:") ||
                    packet.attachmentMime.startsWith("audio/pulsemesh", ignoreCase = true) ||
                    packet.attachmentName.startsWith("voice_note_", ignoreCase = true)
                when {
                    isCallEvent -> {
                        val peerIdForCallback = if (isOutgoing) packet.destId else packet.sourceId
                        val peerNameForCallback = packet.sourceCallsign.removeSuffix(" (Self)")
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_call_event_bubble")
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
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(p.emerald.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Call, contentDescription = null, tint = p.emerald, modifier = Modifier.size(18.dp))
                                    }
                                    Column {
                                        Text(
                                            text = packet.content,
                                            color = p.textPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Tap to call back", "Πατήστε για επιστροφή κλήσης"),
                                            color = p.textSecondary,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                if (com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR) {
                                    TextButton(
                                        onClick = { onCallBackPeer(peerIdForCallback, peerNameForCallback) },
                                        modifier = Modifier.testTag("chat_call_back_btn")
                                    ) {
                                        Text(
                                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Call", "Κλήση"),
                                            color = p.emerald,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                    decodedPhotoAndCaption != null -> {
                        val (imageBitmap, captionText) = decodedPhotoAndCaption
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_photo_bubble"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = p.background,
                                shape = RoundedCornerShape(8.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showFullScreenPhoto = true }
                            ) {
                                Column {
                                    Image(
                                        bitmap = imageBitmap,
                                        contentDescription = captionText.ifBlank { "Shared Tactical Photo" },
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 120.dp, max = 200.dp)
                                            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(p.card)
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Default.Image,
                                                contentDescription = null,
                                                tint = p.cyan,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "ENCRYPTED PHOTO • TAP TO ENLARGE", "ΚΡΥΠΤΟΓΡΑΦΗΜΕΝΗ ΦΩΤΟ • ΠΑΤΗΣΤΕ ΓΙΑ ΜΕΓΕΘΥΝΣΗ"),
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontSize = 8.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = p.cyan
                                                )
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.ZoomOutMap,
                                            contentDescription = "Enlarge Photo",
                                            tint = p.cyan,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                            if (captionText.isNotBlank()) {
                                Text(
                                    text = captionText,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = p.textPrimary
                                    )
                                )
                            }
                        }
                    }
                    isImagePacket -> {
                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BrokenImage,
                                    contentDescription = "Encrypted Photo",
                                    tint = p.cyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "ENCRYPTED PHOTO (TRANSFER INCOMPLETE)", "ΚΡΥΠΤΟΓΡΑΦΗΜΕΝΗ ΦΩΤΟ (ΗΜΙΤΕΛΗΣ ΜΕΤΑΦΟΡΑ)"),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = p.textSecondary
                                    )
                                )
                            }
                        }
                    }
                    isVoiceDrop -> {
                        val parsedNote = remember(packet.id, packet.content) {
                            com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(packet.content)
                        }
                        val isThisPlaying = playbackState.activePacketId == packet.id && playbackState.isPlaying
                        val isThisActive = playbackState.activePacketId == packet.id
                        val totalDurMs = (parsedNote?.durationMs ?: packet.voiceDurationMs).coerceAtLeast(1_000L)
                        val progressFrac = if (isThisActive && playbackState.durationMs > 0L) {
                            (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        val displaySec = ((if (isThisActive) playbackState.positionMs else totalDurMs) / 1000L).toInt()
                        val durationText = "%d:%02d".format(displaySec / 60, displaySec % 60)
                        val waveformBars = parsedNote?.waveformBars ?: List(24) { bar -> 24 + (((bar * 11 + packet.id.hashCode()) and 15) * 4) }
                        val speedValues = remember { listOf(1.0f, 1.5f, 2.0f) }

                        Surface(
                            color = p.surfaceVariant,
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isThisPlaying) p.emerald else p.cyan.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voice_drop_play_bubble")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    color = if (isThisPlaying) p.emerald else p.cyan,
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            onTogglePlayVoiceNote(packet.id, packet.content, speedValues[playbackSpeedIdx])
                                        }
                                        .testTag("voice_note_play_pause_btn")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (isThisPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = if (isThisPlaying) "Pause Voice Note" else "Play Voice Note",
                                            tint = Color.Black,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(22.dp),
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        waveformBars.forEachIndexed { idx, amp ->
                                            val frac = idx.toFloat() / waveformBars.size.coerceAtLeast(1).toFloat()
                                            val played = isThisActive && frac <= progressFrac
                                            val h = (amp / 100f).coerceIn(0.22f, 1f)
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight(h)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(
                                                        if (played) p.emerald else p.textSecondary.copy(alpha = 0.45f)
                                                    )
                                                    .clickable {
                                                        if (isThisActive) {
                                                            onSeekVoiceNote(packet.id, frac)
                                                        } else {
                                                            onTogglePlayVoiceNote(packet.id, packet.content, speedValues[playbackSpeedIdx])
                                                        }
                                                    }
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Voice note", "Φωνητικό")} • $durationText",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = p.textSecondary
                                            )
                                        )
                                        Surface(
                                            color = p.card,
                                            shape = RoundedCornerShape(8.dp),
                                            border = androidx.compose.foundation.BorderStroke(0.8.dp, p.emerald.copy(alpha = 0.6f)),
                                            modifier = Modifier
                                                .clickable {
                                                    playbackSpeedIdx = (playbackSpeedIdx + 1) % playbackSpeedLabels.size
                                                    onSetVoiceNoteSpeed(speedValues[playbackSpeedIdx])
                                                }
                                                .testTag("voice_note_speed_btn")
                                        ) {
                                            Text(
                                                text = playbackSpeedLabels[playbackSpeedIdx],
                                                color = p.emerald,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        if (packet.isUnsent) {
                            Text(
                                text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Message unsent", "Το μήνυμα αναιρέθηκε"),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                    color = p.textMuted
                                )
                            )
                        } else {
                            // Message Text Content + optional (edited) marker
                            Text(
                                text = if (packet.editedAtMs > 0L) "${packet.content} (edited)" else packet.content,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = p.textPrimary
                                )
                            )
                        }
                    }
                }

                changeNotice(packet, isChangeWaiting, appLanguage)?.let { notice ->
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (isChangeWaiting) p.amber else p.textMuted
                        ),
                        modifier = Modifier.testTag("bubble_change_note_${packet.id}")
                    )
                }

                if (isSessionFailed(packet)) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(
                            appLanguage,
                            "secure session could not be established",
                            "δεν ήταν δυνατή η δημιουργία ασφαλούς συνεδρίας"
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = p.red
                        ),
                        modifier = Modifier.testTag("bubble_session_failed_${packet.id}")
                    )
                } else if (isWaitingForKey(packet)) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Key exchange pending: queued locally", "Εκκρεμεί ανταλλαγή κλειδιού: σε τοπική ουρά"),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.amber
                        )
                    )
                }

                if (isLegacyWithoutForwardSecrecy(packet)) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(
                            appLanguage,
                            "legacy, no forward secrecy",
                            "παλαιό πρωτόκολλο, χωρίς εμπρόσθια μυστικότητα"
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = p.amber
                        ),
                        modifier = Modifier.testTag("bubble_legacy_no_fs_${packet.id}")
                    )
                } else if (isLegacyWithoutPrekey(packet)) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(
                            appLanguage,
                            "legacy PMDR2: peer has no signed prekey",
                            "παλαιό PMDR2: ο συνομιλητής δεν έχει υπογεγραμμένο prekey"
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = p.amber
                        ),
                        modifier = Modifier.testTag("bubble_legacy_pmdr2_${packet.id}")
                    )
                }

                FileNoticeLine(packet, appLanguage)
                com.kostadinosk.pulsemesh.ui.components.SaveFileButton(packet, appLanguage, onSaveFile)

                Spacer(modifier = Modifier.height(6.dp))

                // Upgrade 4: Inline Transport / Hop / RSSI Pill Badges + Delivery Receipt Tick Footer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (!isOutgoing && transportBadge.isNotBlank()) {
                            val badgeColor = when (transportBadge) {
                                "Local Wi-Fi", "Web Portal" -> p.cyan
                                "Internet" -> p.amber
                                else -> p.emerald
                            }
                            Surface(
                                color = p.surfaceVariant,
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = transportBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = badgeColor
                                    ),
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (!isOutgoing && packet.hops > 1) {
                            Surface(
                                color = p.surfaceVariant,
                                shape = RoundedCornerShape(4.dp),
                                border = androidx.compose.foundation.BorderStroke(0.8.dp, p.border)
                            ) {
                                Text(
                                    text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "${packet.hops} HOPS", "${packet.hops} ΑΛΜΑΤΑ"),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = p.textSecondary
                                    ),
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    if (isOutgoing && !isCallEvent) {
                        val isQueuedKeyPending = packet.transport == "ECDH KEY PENDING" || packet.rawHexBadge.contains("KEY EXCHANGE PENDING")
                        val statusUpper = packet.deliveryStatus.trim().uppercase()
                        val isReadReceipt = statusUpper == "READ"
                        val isReceivedReceipt = packet.isDelivered || statusUpper == "RECEIVED" || statusUpper == "DELIVERED"
                        val isNotSent = isQueuedKeyPending || statusUpper == "NOT_SENT" || statusUpper == "FAILED"
                        // Store-and-forward: WAITING = no route yet, kept on this phone; ON ITS WAY = the relay or a
                        // courier phone holds it for the recipient.
                        val isWaiting = !isNotSent && !isReceivedReceipt && !isReadReceipt && statusUpper == "QUEUED"
                        val isRelayed = !isNotSent && !isReceivedReceipt && !isReadReceipt && statusUpper == "RELAYED"

                        // Clean 4-state receipt lifecycle: NOT SENT -> SENT -> RECEIVED -> READ (zero ACK jargon)
                        val receiptIcon = when {
                            isNotSent -> Icons.Default.ErrorOutline
                            isReadReceipt || isReceivedReceipt -> Icons.Default.DoneAll
                            isWaiting -> Icons.Default.Schedule
                            isRelayed -> Icons.Default.CloudDone
                            else -> Icons.Default.Check
                        }
                        val receiptTint = when {
                            isNotSent -> p.red
                            isReadReceipt -> p.cyan
                            isReceivedReceipt -> p.emerald
                            isWaiting -> p.amber
                            isRelayed -> p.cyan
                            else -> p.textSecondary
                        }
                        val receiptLabel = when {
                            isNotSent -> com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "NOT SENT", "ΔΕΝ ΣΤΑΛΘΗΚΕ")
                            isReadReceipt -> com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "READ", "ΑΝΑΓΝΩΣΤΗΚΕ")
                            isReceivedReceipt -> com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "RECEIVED", "ΠΑΡΑΔΟΘΗΚΕ")
                            isWaiting -> com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "WAITING", "ΑΝΑΜΟΝΗ")
                            isRelayed -> com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "ON ITS WAY", "ΕΝ ΜΕΣΩ")
                            else -> com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "SENT", "ΣΤΑΛΘΗΚΕ")
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if ((!isReceivedReceipt && !isRelayed && !isQueuedKeyPending && retryGraceElapsed) || (isNotSent && !isQueuedKeyPending)) {
                                Surface(
                                    color = p.amberDim,
                                    shape = RoundedCornerShape(4.dp),
                                    border = androidx.compose.foundation.BorderStroke(0.8.dp, p.amber.copy(alpha = 0.7f)),
                                    modifier = Modifier
                                        .clickable { showRetryConfirmDialog = true }
                                        .testTag("retry_send_message_prompt_${packet.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Retry Sending",
                                            tint = p.amber,
                                            modifier = Modifier.size(10.dp)
                                        )
                                        Text(
                                            text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "RETRY", "ΕΠΑΝΑΛΗΨΗ"),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontFamily = FontFamily.Monospace,
                                                color = p.amber
                                            )
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.testTag("message_delivery_status_${packet.id}")
                            ) {
                                Text(
                                    text = receiptLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = receiptTint
                                    )
                                )
                                Icon(
                                    imageVector = receiptIcon,
                                    contentDescription = receiptLabel,
                                    tint = receiptTint,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }

                // Message Reactions & Pin Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for ((emoji, actors) in packet.reactions) {
                        Surface(
                            color = p.emeraldDim,
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(0.8.dp, p.emerald.copy(alpha = 0.6f)),
                            modifier = Modifier.clickable { onReact(emoji) }
                        ) {
                            Text(
                                text = "$emoji ${actors.size}",
                                fontSize = 10.sp,
                                color = p.textPrimary,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (!packet.isUnsent) {
                        Text(
                            text = "↩",
                            fontSize = 11.sp,
                            color = p.cyan,
                            modifier = Modifier
                                .clickable { onStartReply(packet) }
                                .padding(horizontal = 4.dp)
                                .testTag("bubble_reply_btn_${packet.id}")
                        )
                        if (isOutgoing && packet.isEditable()) {
                            Text(
                                text = "✎",
                                fontSize = 11.sp,
                                color = p.amber,
                                modifier = Modifier
                                    .clickable { onStartEdit(packet) }
                                    .padding(horizontal = 4.dp)
                                    .testTag("bubble_edit_btn_${packet.id}")
                            )
                        }
                        var showDeleteMsgMenu by remember { mutableStateOf(false) }
                        Box {
                            Text(
                                text = "🗑",
                                fontSize = 10.sp,
                                color = p.red,
                                modifier = Modifier
                                    .clickable { showDeleteMsgMenu = true }
                                    .padding(horizontal = 4.dp)
                                    .testTag("bubble_unsend_btn_${packet.id}")
                            )
                            DropdownMenu(
                                expanded = showDeleteMsgMenu,
                                onDismissRequest = { showDeleteMsgMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Delete for me", "Διαγραφή για εμένα")) },
                                    modifier = Modifier.testTag("bubble_delete_for_me_${packet.id}"),
                                    onClick = {
                                        showDeleteMsgMenu = false
                                        onDeleteMessageForMe(packet.id)
                                    }
                                )
                                if (isOutgoing) {
                                    DropdownMenuItem(
                                        text = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Unsend for everyone", "Αναίρεση για όλους"), color = p.red) },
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
                    for (quickEmoji in listOf("👍", "✅", "⚠️")) {
                        Text(
                            text = quickEmoji,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .clickable { onReact(quickEmoji) }
                                .padding(horizontal = 2.dp)
                        )
                    }
                    Text(
                        text = if (packet.isPinned) "📌" else "📍",
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clickable { onTogglePin() }
                            .padding(horizontal = 2.dp)
                    )
                }
            }
        }
    }

    if (showRetryConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showRetryConfirmDialog = false },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.SyncProblem,
                        contentDescription = null,
                        tint = p.amber,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "MESSAGE NOT RECEIVED YET", "ΤΟ ΜΗΝΥΜΑ ΔΕΝ ΕΧΕΙ ΠΑΡΑΔΟΘΕΙ ΑΚΟΜΑ"),
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = p.amber,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            },
            text = {
                Text(
                    text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "No delivery receipt (ACK) has arrived for this message yet. Would you like to retry sending it across all active mesh transports (BLE, L2CAP, and Wi-Fi Hotspot)?", "Δεν έχει φτάσει επιβεβαίωση παράδοσης (ACK) για αυτό το μήνυμα ακόμα. Θέλετε να ξανασταλεί σε όλα τα ενεργά δίκτυα (BLE, L2CAP και Wi-Fi Hotspot);"),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = p.textPrimary,
                        fontSize = 12.sp
                    )
                )
            },
            confirmButton = {
                val fg = if (p.isLight || p.isAero) Color.White else Color.Black
                Button(
                    onClick = {
                        showRetryConfirmDialog = false
                        lastRetriedAtMs = System.currentTimeMillis()
                        onRetrySendPacket(packet)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.emerald,
                        contentColor = fg
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("confirm_retry_send_button")
                ) {
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "RETRY SEND NOW", "ΕΠΑΝΑΠΟΣΤΟΛΗ ΤΩΡΑ"),
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showRetryConfirmDialog = false }) {
                    Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "WAIT", "ΑΝΑΜΟΝΗ"), color = p.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        )
    }

    if (showFullScreenPhoto && decodedPhotoAndCaption != null) {
        val (imageBitmap, captionText) = decodedPhotoAndCaption
        AlertDialog(
            onDismissRequest = { showFullScreenPhoto = false },
            containerColor = p.card,
            shape = RoundedCornerShape(16.dp),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isOutgoing) com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "SHARED PHOTO (SELF)", "ΚΟΙΝΟΠΟΙΗΜΕΝΗ ΦΩΤΟ (ΕΓΩ)") else "${com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "PHOTO FROM", "ΦΩΤΟ ΑΠΟ")} ${packet.sourceCallsign}",
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = p.cyan,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                    Text(
                        text = timeString,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = p.textSecondary,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = captionText.ifBlank { "Shared Tactical Photo" },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 220.dp, max = 360.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, p.cyan, RoundedCornerShape(10.dp))
                    )
                    if (captionText.isNotBlank()) {
                        Text(
                            text = captionText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = p.textPrimary,
                                fontFamily = FontFamily.Monospace
                            )
                        )
                    }
                    if (transportBadge.isNotBlank()) {
                        Text(
                            text = "${com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Transport", "Μεταφορά")}: $transportBadge",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = p.emerald,
                                fontFamily = FontFamily.Monospace
                            )
                        )
                    }
                }
            },
            confirmButton = {
                val fg = if (p.isLight || p.isAero) Color.White else Color.Black
                Button(
                    onClick = { showFullScreenPhoto = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.emerald,
                        contentColor = fg
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "CLOSE", "ΚΛΕΙΣΙΜΟ"),
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }
        )
    }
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
    fun tr(en: String, el: String) = com.kostadinosk.pulsemesh.util.AppStrings.tr(language, en, el)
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
    fun tr(en: String, el: String) = com.kostadinosk.pulsemesh.util.AppStrings.tr(language, en, el)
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
private fun FileNoticeLine(packet: MeshPacket, appLanguage: String) {
    val notice = fileNotice(packet, appLanguage) ?: return
    val p = LocalPulsePalette.current
    val secrecy = fileSecrecy(packet)
    val isEncrypted = secrecy != FileSecrecy.PUBLIC && secrecy != FileSecrecy.PLAIN
    Spacer(modifier = Modifier.height(3.dp))
    Text(
        text = notice,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = if (isEncrypted) p.textSecondary else p.amber
        ),
        modifier = Modifier.testTag("bubble_file_notice_${packet.id}")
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
