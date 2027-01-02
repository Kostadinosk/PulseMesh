// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/**
 * The player inside the bubble of a voice message. [bars] is the loudness from 0 to 100, empty if it is not known.
 * [progress] is the part already played, 0 to 1.
 */
@Composable
internal fun VoiceMessagePlayer(
    bars: List<Int>,
    timeMs: Long,
    isPlaying: Boolean,
    progress: Float,
    speedLabel: String,
    isOutgoing: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
    onNextSpeed: () -> Unit,
    modifier: Modifier = Modifier,
    lang: String = "en"
) {
    val look = chatLook()
    val ink = if (isOutgoing) look.onOutBubble else look.ink
    val seek by rememberUpdatedState(onSeek)
    Row(
        modifier = modifier.widthIn(max = 260.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        // On a strong bubble the main colour would not be seen, so the button takes the colour of the text.
        val onStrong = isOutgoing && look.strongOut
        Box(
            modifier = Modifier
                .size(38.dp)
                .then(if (onStrong) Modifier.clip(CircleShape).background(ink) else Modifier.glossy(look, CircleShape))
                .clickable(role = Role.Button, onClick = onTogglePlay)
                .testTag("voice_note_play_pause_btn"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) tr(lang, "Pause voice message", "Παύση φωνητικού μηνύματος")
                else tr(lang, "Play voice message", "Αναπαραγωγή φωνητικού μηνύματος"),
                tint = if (onStrong) look.outBubble.copy(alpha = 1f) else look.onFill,
                modifier = Modifier.size(22.dp)
            )
        }
        val position = tr(lang, "Position", "Θέση")
        Box(
            Modifier
                .weight(1f)
                .height(38.dp)
                .semantics {
                    contentDescription = position
                    progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                    setProgress { seek(it.coerceIn(0f, 1f)); true }
                }
                .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
                .testTag("voice_note_bars")
                .drawBehind {
                    val count = if (bars.isEmpty()) 26 else bars.size
                    val step = size.width / count
                    val width = (step * 0.56f).coerceAtLeast(1f)
                    val tallest = 26.dp.toPx()
                    for (i in 0 until count) {
                        val height = tallest * if (bars.isEmpty()) 0.2f else (bars[i] / 100f).coerceIn(0.18f, 1f)
                        val played = progress > 0f && i.toFloat() / count <= progress
                        drawRoundRect(
                            color = ink, alpha = if (played) 1f else 0.45f,
                            topLeft = Offset(i * step, (size.height - height) / 2), size = Size(width, height),
                            cornerRadius = CornerRadius(width / 2)
                        )
                    }
                }
        )
        Text("%d:%02d".format(timeMs / 60_000, timeMs / 1000 % 60), color = ink, fontSize = 12.sp, fontFamily = look.metaFont)
        val speed = tr(lang, "Speed $speedLabel", "Ταχύτητα $speedLabel")
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onNextSpeed)
                .semantics { contentDescription = speed }
                .testTag("voice_note_speed_btn")
                .sizeIn(minWidth = 34.dp, minHeight = 38.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(speedLabel, color = if (isOutgoing) ink else look.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Preview(name = "Voice message", showBackground = true)
@Composable
private fun PreviewVoiceMessage() = PulseMeshTheme {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VoiceMessagePlayer(List(24) { 20 + it * 37 % 80 }, 12_000, false, 0.3f, "1x", false, {}, {}, {})
        VoiceMessagePlayer(emptyList(), 5_000, true, 0f, "1.5x", false, {}, {}, {}, lang = "el")
    }
}
