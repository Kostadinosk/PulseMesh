// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.glassBar

data class ChatTab(val id: Int, val title: String, val icon: ImageVector)

/** The bottom tabs, in the colours of the chosen app style. */
@Composable
fun ChatTabBar(tabs: List<ChatTab>, selected: Int, unreadChats: Int, onSelect: (Int) -> Unit) = ChatTypography {
    val look = chatLook()
    NavigationBar(
        containerColor = Color.Transparent,
        contentColor = look.muted,
        tonalElevation = 0.dp,
        windowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier
            .fillMaxWidth()
            .glassBar(look, RectangleShape)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .navigationBarsPadding(),
    ) {
        tabs.forEach { tab ->
            val isSelected = tab.id == selected
            val color = if (isSelected) look.accent else look.muted
            NavigationBarItem(
                selected = isSelected,
                onClick = { onSelect(tab.id) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (tab.id == 1 && unreadChats > 0) {
                                Badge(containerColor = look.badge, contentColor = look.onBadge) {
                                    Text(if (unreadChats > 99) "99+" else "$unreadChats", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    ) {
                        Icon(imageVector = tab.icon, contentDescription = tab.title, tint = color, modifier = Modifier.size(24.dp))
                    }
                },
                label = {
                    Text(
                        text = tab.title,
                        color = color,
                        fontSize = 12.sp,
                        fontFamily = look.metaFont,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = NavigationBarItemDefaults.colors(indicatorColor = Color.Transparent),
            )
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
    PulseMeshTheme { ChatTabBar(previewTabs("Συνομιλίες", "Χάρτης", "Κλήσεις", "Ρυθμίσεις"), 1, 0) {} }
}
