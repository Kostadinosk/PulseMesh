// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.AppStrings

fun keyNoticeText(notice: KeyNotice, lang: String): String = when (notice) {
    KeyNotice.NONE -> ""
    KeyNotice.CHANGED -> AppStrings.tr(
        lang,
        "Security key changed. This can be a new phone, or someone else.",
        "Το κλειδί ασφαλείας άλλαξε. Μπορεί να είναι νέο τηλέφωνο, ή κάποιος άλλος."
    )
    KeyNotice.PAUSED -> AppStrings.tr(
        lang,
        "Security key changed. Sending is paused until you check the safety number or scan their code again.",
        "Το κλειδί ασφαλείας άλλαξε. Η αποστολή έχει σταματήσει μέχρι να ελέγξετε τον αριθμό ασφαλείας " +
            "ή να σαρώσετε ξανά τον κωδικό τους."
    )
}

/** Shown above the messages of a chat whose contact's key changed. */
@Composable
fun KeyChangeNotice(notice: KeyNotice, appLanguage: String, onCheck: () -> Unit, modifier: Modifier = Modifier) {
    if (notice == KeyNotice.NONE) return
    val p = LocalPulseTokens.current.palette
    val color = if (notice == KeyNotice.PAUSED) p.red else p.amber
    Surface(
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("key_change_notice")
    ) {
        Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
            Text(keyNoticeText(notice, appLanguage), color = p.textPrimary, fontSize = 13.sp)
            TextButton(onClick = onCheck, modifier = Modifier.testTag("key_change_check")) {
                Text(AppStrings.tr(appLanguage, "Check safety number", "Έλεγχος αριθμού ασφαλείας"), color = color)
            }
        }
    }
}

/** Asked after a scanned code, before an old chat without a key is joined to the new contact. */
@Composable
fun OldChatDialog(name: String, appLanguage: String, onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(AppStrings.tr(appLanguage, "Is this the old chat with $name?", "Είναι η παλιά συνομιλία με $name;")) },
        text = {
            Text(
                AppStrings.tr(
                    appLanguage,
                    "Say yes only if the person whose code you scanned is the one in that chat. " +
                        "Its messages that are still waiting will be sent to them.",
                    "Πείτε ναι μόνο αν το άτομο του οποίου σαρώσατε τον κωδικό είναι αυτό της συνομιλίας. " +
                        "Τα μηνύματα που περιμένουν θα σταλούν σε αυτό."
                )
            )
        },
        confirmButton = {
            TextButton(onClick = { onAnswer(true) }, modifier = Modifier.testTag("old_chat_yes")) {
                Text(AppStrings.tr(appLanguage, "Yes, same person", "Ναι, το ίδιο άτομο"))
            }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }, modifier = Modifier.testTag("old_chat_no")) {
                Text(AppStrings.tr(appLanguage, "No", "Όχι"))
            }
        }
    )
}

@Preview(showBackground = true)
@Composable
private fun PreviewKeyChangeNotice() {
    PulseMeshTheme {
        Column {
            KeyChangeNotice(KeyNotice.PAUSED, "en", {})
            KeyChangeNotice(KeyNotice.CHANGED, "el", {})
        }
    }
}

@Preview
@Composable
private fun PreviewOldChatDialog() {
    PulseMeshTheme { OldChatDialog("Alpha", "en") {} }
}
