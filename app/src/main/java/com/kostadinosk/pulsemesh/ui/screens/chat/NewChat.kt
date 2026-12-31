// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/** What the chat list shows besides the chats. Held above the list, because its buttons are in the title and the tab bar. */
@Stable
class ChatListState(isSearchOpen: Boolean = false) {
    var isSearchOpen by mutableStateOf(isSearchOpen)
    var filter by mutableStateOf(ChatListFilter.ALL)
    var isAddingByUsername by mutableStateOf(false)
    var isCreatingGroup by mutableStateOf(false)
    var isSendingQuickStatus by mutableStateOf(false)
    /** Set when the field opens by a tap, so the keyboard comes with it. */
    var wantsKeyboard by mutableStateOf(false)

    /** [onClearQuery] empties the search text, so a closed search never hides chats. */
    fun toggleSearch(query: String, onClearQuery: () -> Unit) {
        if (isSearchShown(query)) {
            isSearchOpen = false
            filter = ChatListFilter.ALL
            if (query.isNotEmpty()) onClearQuery()
        } else {
            isSearchOpen = true
            wantsKeyboard = true
        }
    }

    fun isSearchShown(query: String) = isSearchOpen || query.isNotBlank() || filter != ChatListFilter.ALL
}

/** Starts a chat, a group or a connection. [wide] has the words on it; without it, it is the button beside the tab bar. */
@Composable
fun NewChatButton(
    chatList: ChatListState,
    language: String,
    onOpenConnectHub: (() -> Unit)?,
    modifier: Modifier = Modifier,
    wide: Boolean = false
) {
    val look = chatLook()
    var menuOpen by remember { mutableStateOf(false) }
    val label = tr(language, "New chat", "Νέα συνομιλία")
    Box(modifier) {
        Row(
            modifier = Modifier
                .testTag("chat_new_button")
                .then(if (wide) Modifier.glossy(look) else Modifier.size(64.dp).glossy(look, look.barShape))
                .clickable(role = Role.Button) { menuOpen = true }
                .then(if (wide) Modifier.heightIn(min = 56.dp).padding(horizontal = 20.dp) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
        ) {
            Icon(Icons.Default.Add, contentDescription = if (wide) null else label, tint = look.onFill, modifier = Modifier.size(if (wide) 24.dp else 27.dp))
            if (wide) Text(label, color = look.onFill, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(tr(language, "Message by @username", "Μήνυμα με @username")) },
                leadingIcon = { Icon(Icons.Default.AlternateEmail, contentDescription = null) },
                modifier = Modifier.testTag("chat_connect_username_button"),
                onClick = {
                    menuOpen = false
                    chatList.isAddingByUsername = true
                }
            )
            DropdownMenuItem(
                text = { Text(tr(language, "New group", "Νέα ομάδα")) },
                leadingIcon = { Icon(Icons.Default.GroupAdd, contentDescription = null) },
                modifier = Modifier.testTag("create_new_group_button"),
                onClick = {
                    menuOpen = false
                    chatList.isCreatingGroup = true
                }
            )
            DropdownMenuItem(
                text = { Text(tr(language, "Send a quick status", "Αποστολή γρήγορης κατάστασης")) },
                leadingIcon = { Icon(Icons.Default.Bolt, contentDescription = null) },
                modifier = Modifier.testTag("quick_status_expand_toggle"),
                onClick = {
                    menuOpen = false
                    chatList.isSendingQuickStatus = true
                }
            )
            if (onOpenConnectHub != null) {
                DropdownMenuItem(
                    text = { Text(tr(language, "Connect & Share (QR)", "Σύνδεση & Κοινοποίηση (QR)")) },
                    leadingIcon = { Icon(Icons.Default.QrCode2, contentDescription = null) },
                    modifier = Modifier.testTag("top_bar_connect_hub_btn"),
                    onClick = {
                        menuOpen = false
                        onOpenConnectHub()
                    }
                )
            }
        }
    }
}

@Preview(name = "New chat, English")
@Composable
private fun PreviewNewChat() = PulseMeshTheme { NewChatButton(ChatListState(), "en", null, wide = true) }

@Preview(name = "New chat, Greek")
@Composable
private fun PreviewNewChatGreek() = PulseMeshTheme { NewChatButton(ChatListState(), "el", null, wide = true) }
