// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.chosen
import com.kostadinosk.pulsemesh.ui.theme.glassBar

data class ChatTab(val id: Int, val title: String, val icon: ImageVector)

private val BAR_HEIGHT = 64.dp

/** Above the system navigation, and never closer to the edge of the screen than in the drawings. */
@Composable
private fun barBottomGap(): Dp = maxOf(20.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp)

/** What [LocalBarInset] is while the tab bar shows: the bar, the space under it and a little air above it. */
@Composable
fun tabBarInset(): Dp = BAR_HEIGHT + barBottomGap() + 14.dp

/**
 * The tabs, in a bar that floats above the bottom of the screen: place it over the content, at the bottom.
 * [action] is an optional 64 dp button beside it. The height does not change with the text size, so [tabBarInset]
 * is exact; labels grow only as far as they fit, and TalkBack always has the full name.
 */
@Composable
fun ChatTabBar(
    tabs: List<ChatTab>,
    selected: Int,
    unreadChats: Int,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    onSelect: (Int) -> Unit
) = ChatTypography {
    val look = chatLook()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(start = PanelMargin, end = PanelMargin, bottom = barBottomGap()),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BoxWithConstraints(
                Modifier.weight(1f).height(BAR_HEIGHT).glassBar(look, look.barShape).testTag("chat_tab_bar").padding(5.dp)
            ) {
                val density = LocalDensity.current
                val measurer = rememberTextMeasurer()
                val style = TextStyle(fontSize = (11.5f * minOf(density.fontScale, 1.3f) / density.fontScale).sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.SansSerif)
                val widths = tabs.map { with(density) { measurer.measure(it.title, style, softWrap = false, maxLines = 1).size.width.toDp() } + 1.dp }
                val air = 13.dp
                val share = maxWidth / tabs.size
                // All tabs as wide as each other; with long names each gets what its name needs.
                val even = widths.all { it + air <= share }
                val room = (maxWidth - air * tabs.size) / widths.fold(0.dp) { sum, w -> sum + w }
                val scale = if (even) 1f else minOf(1f, room)
                Row(Modifier.fillMaxSize().selectableGroup()) {
                    tabs.forEachIndexed { index, tab ->
                        val on = tab.id == selected
                        val color = if (on) look.accent else look.muted
                        val pill = RoundedCornerShape((look.barRadius - 5.dp).coerceAtLeast(2.dp))
                        Column(
                            modifier = Modifier
                                .weight(if (even) 1f else (widths[index] * scale + air).value)
                                .fillMaxHeight()
                                .clip(pill)
                                .selectable(selected = on, role = Role.Tab) { onSelect(tab.id) }
                                .semantics(mergeDescendants = true) {}
                                .testTag("tab_${tab.id}")
                                .then(if (on) Modifier.chosen(look, pill) else Modifier),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                        ) {
                            BadgedBox(
                                badge = {
                                    if (tab.id == 1 && unreadChats > 0) {
                                        Badge(containerColor = look.badge, contentColor = look.onBadge) {
                                            // As big as the badge allows, whatever the text size of the phone.
                                            Text(if (unreadChats > 99) "99+" else "$unreadChats", fontSize = (10 / density.fontScale).sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            ) {
                                Icon(tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(23.dp))
                            }
                            Text(tab.title, style = style.copy(color = color, fontSize = style.fontSize * scale), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            action?.invoke()
        }
    }
}

private fun previewTabs(chats: String, map: String, calls: String, settings: String) = listOf(
    ChatTab(1, chats, Icons.AutoMirrored.Outlined.Chat), ChatTab(0, map, Icons.Outlined.Place),
    ChatTab(2, calls, Icons.Outlined.Call), ChatTab(3, settings, Icons.Outlined.Tune)
)

@Preview(name = "Tabs, English")
@Composable
private fun PreviewChatTabBar() {
    PulseMeshTheme { ChatTabBar(previewTabs("Chats", "Map", "Calls", "Settings"), 1, 2) {} }
}

@Preview(name = "Tabs, Greek")
@Composable
private fun PreviewChatTabBarGreek() {
    PulseMeshTheme { ChatTabBar(previewTabs("Μηνύματα", "Χάρτης", "Κλήσεις", "Ρυθμίσεις"), 1, 0) {} }
}
