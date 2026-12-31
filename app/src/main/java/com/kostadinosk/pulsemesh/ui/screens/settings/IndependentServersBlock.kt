// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.service.servers.ServerRow
import com.kostadinosk.pulsemesh.service.servers.ServerState
import com.kostadinosk.pulsemesh.service.servers.ServersUiState
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.ServersAction

/** What is true about one server right now. */
internal fun serverStateText(lang: String, state: ServersUiState, row: ServerRow): String = when (row.state) {
    ServerState.CONNECTED -> AppStrings.tr(lang, "Connected", "Συνδεδεμένος")
    ServerState.CONNECTING -> AppStrings.tr(lang, "Connecting", "Συνδέεται")
    ServerState.RESTING -> AppStrings.tr(lang, "Asked every 15 minutes, to save battery", "Ελέγχεται κάθε 15 λεπτά, για οικονομία μπαταρίας")
    ServerState.UNREACHABLE -> AppStrings.tr(lang, "Cannot be reached", "Δεν είναι προσβάσιμος")
    ServerState.REFUSES -> AppStrings.tr(lang, "Does not let this app read", "Δεν επιτρέπει ανάγνωση σε αυτή την εφαρμογή")
    ServerState.MISBEHAVED -> AppStrings.tr(lang, "Paused for an hour: it sent junk", "Σε παύση για μία ώρα: έστειλε άχρηστα δεδομένα")
    null -> when {
        !state.isEnabled -> AppStrings.tr(lang, "Not used", "Δεν χρησιμοποιείται")
        !state.isInternetOn -> AppStrings.tr(lang, "Internet is off", "Το Internet είναι κλειστό")
        !state.hasContacts -> AppStrings.tr(lang, "Waits until you have a contact", "Περιμένει μέχρι να έχετε μια επαφή")
        else -> AppStrings.tr(lang, "Not connected", "Μη συνδεδεμένος")
    }
}

/** The settings of the independent servers, as one panel. It changes nothing by itself: see [ServersAction]. */
@Composable
fun IndependentServersBlock(lang: String, state: ServersUiState, onAction: (ServersAction) -> Unit, modifier: Modifier = Modifier) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    Column(
        modifier = modifier.fillMaxWidth().pulseSurfaceCard().padding(16.dp).testTag("independent_servers_block"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            AppStrings.tr(lang, "Independent servers (experimental)", "Ανεξάρτητοι διακομιστές (πειραματικό)"),
            color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.semantics { heading() }
        )
        SwitchRow(
            title = AppStrings.tr(lang, "Send private messages over them", "Αποστολή προσωπικών μηνυμάτων μέσω αυτών"),
            text = AppStrings.tr(
                lang,
                "For two people who scanned each other's code and both turned this on. Groups, public chat, SOS, files and calls do not go this way.",
                "Για δύο άτομα που σάρωσαν ο ένας τον κωδικό του άλλου και το έχουν ενεργοποιήσει και οι δύο. Ομάδες, δημόσια συνομιλία, SOS, αρχεία και κλήσεις δεν περνούν από εδώ."
            ),
            isOn = state.isEnabled, tag = "independent_servers_switch"
        ) { onAction(ServersAction.SetEnabled(it)) }
        Text(
            AppStrings.tr(
                lang,
                "Strangers run these servers. They cannot read a message, but they see your internet address, when you send or receive, and roughly how long a message is. They can also lose messages.",
                "Τους διακομιστές αυτούς τους έχουν άγνωστοι. Δεν μπορούν να διαβάσουν τα μηνύματα, αλλά βλέπουν τη διεύθυνσή σας στο Internet, πότε στέλνετε ή λαμβάνετε και περίπου πόσο μεγάλο είναι ένα μήνυμα. Μπορεί επίσης να χάσουν μηνύματα."
            ),
            color = p.textSecondary, fontSize = 12.sp
        )
        if (state.isOverContactLimit) {
            Text(
                AppStrings.tr(
                    lang, "You have more contacts than can be asked for. The 150 you talked to last are.",
                    "Έχετε περισσότερες επαφές από όσες μπορούν να ελεγχθούν. Ελέγχονται οι 150 με τις οποίες μιλήσατε τελευταία."
                ),
                color = p.textPrimary, fontSize = 12.sp
            )
        }
        for (row in state.servers) {
            HorizontalDivider(color = p.border)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    Text(row.url.removePrefix("wss://"), color = p.textPrimary, fontSize = 14.sp)
                    Text(serverStateText(lang, state, row), color = p.textSecondary, fontSize = 12.sp)
                }
                IconButton(
                    onClick = { onAction(ServersAction.Remove(row.url)) },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("server_remove_${row.url}")
                ) {
                    Icon(
                        Icons.Default.Close, tint = p.textSecondary,
                        contentDescription = AppStrings.tr(lang, "Remove ${row.url}", "Αφαίρεση ${row.url}")
                    )
                }
            }
        }
        if (state.servers.isEmpty()) {
            Text(
                AppStrings.tr(lang, "No servers. Messages do not go this way.", "Κανένας διακομιστής. Τα μηνύματα δεν περνούν από εδώ."),
                color = p.textPrimary, fontSize = 13.sp
            )
        }
        AddServer(lang, state, onAction)
        HorizontalDivider(color = p.border)
        SwitchRow(
            title = AppStrings.tr(lang, "Do not use the PulseMesh server", "Να μη χρησιμοποιείται ο διακομιστής PulseMesh"),
            text = AppStrings.tr(
                lang,
                "Then these stop: user names, account backup, web app notifications, and everything to people far away that is not a private message above, also SOS, groups and calls. What is stored there already stays there.",
                "Τότε σταματούν: ονόματα χρήστη, αντίγραφο λογαριασμού, ειδοποιήσεις της εφαρμογής web και ό,τι πάει σε ανθρώπους μακριά και δεν είναι προσωπικό μήνυμα όπως παραπάνω, επίσης SOS, ομάδες και κλήσεις. Ό,τι είναι ήδη αποθηκευμένο εκεί παραμένει."
            ),
            isOn = state.isPulseMeshServerOff, tag = "pulsemesh_server_off_switch"
        ) { onAction(ServersAction.SetPulseMeshServerOff(it)) }
    }
}

@Composable
private fun SwitchRow(title: String, text: String, isOn: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val p = LocalPulseTokens.current.palette
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = isOn, role = Role.Switch, onValueChange = onChange).testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(text, color = p.textSecondary, fontSize = 12.sp)
        }
        Switch(checked = isOn, onCheckedChange = null)
    }
}

@Composable
private fun AddServer(lang: String, state: ServersUiState, onAction: (ServersAction) -> Unit) {
    val p = LocalPulseTokens.current.palette
    var typed by rememberSaveable { mutableStateOf("") }
    var isRefused by rememberSaveable { mutableStateOf(false) }
    fun add() {
        val before = state.servers.map { it.url }
        val url = com.kostadinosk.pulsemesh.service.servers.serverUrlOrNull(typed)
        isRefused = url == null || url in before || before.size >= com.kostadinosk.pulsemesh.service.servers.ServerSettings.MAX_SERVERS
        if (isRefused) return
        onAction(ServersAction.Add(typed))
        typed = ""
    }
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it.take(200); isRefused = false },
        label = { Text(AppStrings.tr(lang, "Add a server", "Προσθήκη διακομιστή")) },
        placeholder = { Text("wss://") },
        singleLine = true, isError = isRefused,
        supportingText = if (!isRefused) null else ({
            Text(
                AppStrings.tr(
                    lang, "Not added. It has to be a new address like wss://example.org, and at most 8 servers fit.",
                    "Δεν προστέθηκε. Πρέπει να είναι νέα διεύθυνση όπως wss://example.org, και χωρούν έως 8 διακομιστές."
                ),
                color = p.textPrimary
            )
        }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        modifier = Modifier.fillMaxWidth().testTag("server_add_field")
    )
    TextButton(
        onClick = { add() }, enabled = typed.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp).testTag("server_add_button")
    ) { Text(AppStrings.tr(lang, "Add", "Προσθήκη")) }
}

private val previewState = ServersUiState(
    isEnabled = true, isInternetOn = true, hasContacts = true,
    servers = listOf(
        ServerRow("wss://relay.example.org", ServerState.CONNECTED),
        ServerRow("wss://relay.example.net", ServerState.UNREACHABLE),
        ServerRow("wss://relay.example.com/inbox", ServerState.MISBEHAVED)
    )
)

@Composable
private fun PreviewIn(lang: String, brightness: ThemeBrightness) {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = brightness) {
        Surface(color = LocalPulseTokens.current.palette.background) { IndependentServersBlock(lang, previewState, onAction = {}) }
    }
}

@Preview(name = "Independent servers, English", showBackground = true)
@Composable
private fun PreviewIndependentServers() = PreviewIn("en", ThemeBrightness.DARK)

@Preview(name = "Independent servers, Greek, large text, narrow", showBackground = true, widthDp = 320, fontScale = 2f)
@Composable
private fun PreviewIndependentServersGreek() = PreviewIn("el", ThemeBrightness.LIGHT)
