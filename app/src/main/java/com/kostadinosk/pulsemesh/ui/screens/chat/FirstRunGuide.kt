// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.chosen
import com.kostadinosk.pulsemesh.util.AppStrings

/** Three steps for a new person: you have a name, add one contact, send one message. Closes itself for good on "Got it". */
@Composable
internal fun FirstRunGuide(
    language: String,
    callsign: String,
    hasContact: Boolean,
    hasSentMessage: Boolean,
    onAddContact: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    fun tr(en: String, el: String) = AppStrings.tr(language, en, el)
    Panel(modifier.testTag("first_run_guide_card")) {
        Step(1, true, tr("You are $callsign", "Είστε ο/η $callsign"), tr("Change your name any time in Settings.", "Αλλάζετε το όνομά σας όποτε θέλετε, στις Ρυθμίσεις."), language)
        Hairline(58.dp)
        Step(
            2, hasContact, tr("Add one person", "Προσθέστε ένα άτομο"),
            tr(
                "Phones near you appear by themselves. For a friend far away, use their username or QR code.",
                "Τα κινητά κοντά σας εμφανίζονται μόνα τους. Για φίλο μακριά, χρησιμοποιήστε το username ή τον κωδικό QR του."
            ), language
        )
        Hairline(58.dp)
        Step(
            3, hasSentMessage, tr("Say hello", "Πείτε γεια"),
            tr("If they are out of reach, your message waits on your phone.", "Αν είναι εκτός εμβέλειας, το μήνυμα περιμένει στο κινητό σας."), language
        )
        val add: @Composable (Modifier) -> Unit = {
            if (!hasContact) WideButton(tr("Add a person", "Προσθήκη ατόμου"), onAddContact, it.testTag("first_run_add_contact"))
        }
        val close: @Composable (Modifier) -> Unit = {
            WideButton(tr("Got it", "Εντάξει"), onDismiss, it.testTag("first_run_dismiss"), ButtonKind.PLAIN)
        }
        val room = Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 2.dp, bottom = 16.dp)
        if (LocalDensity.current.fontScale > 1.4f) {
            Column(room, verticalArrangement = Arrangement.spacedBy(10.dp)) { add(Modifier.fillMaxWidth()); close(Modifier.fillMaxWidth()) }
        } else {
            Row(room, horizontalArrangement = Arrangement.spacedBy(10.dp)) { add(Modifier.weight(1.4f)); close(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Step(number: Int, done: Boolean, title: String, detail: String, language: String) {
    val look = chatLook()
    Row(
        modifier = Modifier.fillMaxWidth()
            .semantics(mergeDescendants = true) { if (done) stateDescription = AppStrings.tr(language, "Done", "Έγινε") }
            .testTag("first_run_step_$number")
            .padding(15.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Box(
            modifier = Modifier.size(30.dp)
                .then(if (done) Modifier.clip(CircleShape).background(look.online) else Modifier.chosen(look, CircleShape))
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center
        ) {
            if (done) Icon(Icons.Default.Check, contentDescription = null, tint = look.ring, modifier = Modifier.size(18.dp))
            else Text("$number", color = look.accent, fontSize = with(LocalDensity.current) { 15.dp.toSp() }, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = look.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = look.muted, fontSize = 14.5.sp, lineHeight = 20.sp)
        }
    }
}

@Preview(name = "First steps, English")
@Composable
private fun PreviewFirstRun() = PulseMeshTheme { FirstRunGuide("en", "Kostas", false, false, {}, {}) }

@Preview(name = "First steps, Greek")
@Composable
private fun PreviewFirstRunGreek() = PulseMeshTheme { FirstRunGuide("el", "Kostas", true, false, {}, {}) }
