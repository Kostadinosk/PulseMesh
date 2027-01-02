// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.chosen
import com.kostadinosk.pulsemesh.ui.theme.pressable
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.util.AppStrings

enum class ChatListFilter(val labelEn: String, val labelEl: String) {
    ALL("All", "Όλα"),
    UNREAD("Unread", "Μη αναγνωσμένα"),
    NEARBY_MESH("In reach", "Σε εμβέλεια"),
    GROUPS("Groups", "Ομάδες")
}

/** A search pill of the chosen style. [fieldModifier] goes to the text field itself. */
@Composable
internal fun SearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val look = chatLook()
    Row(
        modifier = modifier.fillMaxWidth().raised(look, look.barShape).heightIn(min = 50.dp).padding(start = 15.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = look.muted, modifier = Modifier.size(20.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(color = look.ink, fontSize = 15.5.sp),
            cursorBrush = SolidColor(look.accent),
            modifier = fieldModifier.weight(1f),
            decorationBox = { field ->
                Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(hint, color = look.muted, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            }
        )
        trailing()
    }
}

/** All, unread, in reach or groups. [count] is shown after a name when it is not 0. */
@Composable
internal fun ChatFilterRow(selected: ChatListFilter, onSelect: (ChatListFilter) -> Unit, count: (ChatListFilter) -> Int, appLanguage: String) {
    val look = chatLook()
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ChatListFilter.entries.forEach { filter ->
            val on = selected == filter
            val number = count(filter)
            Box(
                modifier = Modifier
                    .selectable(selected = on, role = Role.Tab) { onSelect(filter) }
                    .testTag("chat_filter_${filter.name.lowercase()}")
                    .heightIn(min = 48.dp)
                    .padding(vertical = 5.dp)
                    .then(if (on) Modifier.chosen(look, look.barShape) else Modifier.pressable(look, look.barShape))
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = AppStrings.tr(appLanguage, filter.labelEn, filter.labelEl) + if (number > 0) " ($number)" else "",
                    color = if (on) look.accent else look.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun InConversationSearchBar(
    query: String,
    matchCount: Int,
    activeMatchIndex: Int,
    onQueryChange: (String) -> Unit,
    onPreviousMatch: () -> Unit,
    onNextMatch: () -> Unit,
    onClose: () -> Unit,
    appLanguage: String,
    modifier: Modifier = Modifier
) {
    val look = chatLook()
    SearchPill(
        query = query,
        onQueryChange = onQueryChange,
        hint = AppStrings.tr(appLanguage, "Find in this chat", "Αναζήτηση στη συνομιλία"),
        modifier = modifier.padding(horizontal = 12.dp, vertical = 4.dp).testTag("in_chat_search_bar"),
        fieldModifier = Modifier.testTag("in_chat_search_input")
    ) {
        Text(
            text = if (matchCount == 0) "0/0" else "${activeMatchIndex + 1}/$matchCount",
            color = if (matchCount > 0) look.accent else look.muted, fontSize = 13.sp, fontFamily = look.metaFont
        )
        IconButton(onClick = onPreviousMatch, enabled = matchCount > 0, modifier = Modifier.size(40.dp, 48.dp)) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = AppStrings.tr(appLanguage, "Previous", "Προηγούμενο"), tint = look.ink)
        }
        IconButton(onClick = onNextMatch, enabled = matchCount > 0, modifier = Modifier.size(40.dp, 48.dp)) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = AppStrings.tr(appLanguage, "Next", "Επόμενο"), tint = look.ink)
        }
        IconButton(onClick = onClose, modifier = Modifier.size(40.dp, 48.dp)) {
            Icon(Icons.Default.Close, contentDescription = AppStrings.tr(appLanguage, "Close search", "Κλείσιμο αναζήτησης"), tint = look.muted)
        }
    }
}

@Composable
private fun SearchPreview(lang: String) = PulseMeshTheme {
    Column {
        ChatFilterRow(ChatListFilter.UNREAD, {}, { 2 }, lang)
        InConversationSearchBar("", 4, 1, {}, {}, {}, {}, lang)
    }
}

@Preview(name = "Search and filters, English")
@Composable
private fun PreviewSearch() = SearchPreview("en")

@Preview(name = "Search and filters, Greek")
@Composable
private fun PreviewSearchGreek() = SearchPreview("el")
