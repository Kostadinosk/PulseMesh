// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.KeyRotationResult
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.rotateAccountKeys
import kotlinx.coroutines.launch

/** Asks for the account passphrase and changes the keys of a registered account. */
@Composable
fun RotateKeysDialog(lang: String, onDismiss: () -> Unit) {
    val vm: MeshViewModel = viewModel()
    var passphrase by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    RotateKeysDialogContent(
        lang = lang,
        passphrase = passphrase,
        status = status,
        busy = busy,
        onPassphrase = { passphrase = it; status = "" },
        onDismiss = onDismiss,
        onConfirm = {
            busy = true
            status = AppStrings.tr(lang, "Changing...", "Αλλαγή...")
            vm.viewModelScope.launch {
                val result = vm.rotateAccountKeys(passphrase)
                busy = false
                status = when (result) {
                    KeyRotationResult.Done -> {
                        passphrase = ""
                        onDismiss()
                        ""
                    }
                    KeyRotationResult.WrongPassphrase -> AppStrings.tr(lang, "Wrong passphrase.", "Λάθος κωδικός.")
                    KeyRotationResult.Offline -> AppStrings.tr(lang,
                        "No connection. Connect to the internet and try again.",
                        "Χωρίς σύνδεση. Συνδεθείτε στο διαδίκτυο και δοκιμάστε ξανά.")
                    KeyRotationResult.RotatedElsewhere -> {
                        onDismiss()
                        ""
                    }
                    KeyRotationResult.RelayTooOld -> AppStrings.tr(lang,
                        "The server cannot take new keys yet. Try again later.",
                        "Ο διακομιστής δεν δέχεται ακόμη νέα κλειδιά. Δοκιμάστε αργότερα.")
                    is KeyRotationResult.RelayRefused -> AppStrings.tr(lang,
                        "The server did not accept the change (HTTP ${result.code}).",
                        "Ο διακομιστής δεν δέχτηκε την αλλαγή (HTTP ${result.code}).")
                }
            }
        }
    )
}

@Composable
private fun RotateKeysDialogContent(
    lang: String,
    passphrase: String,
    status: String,
    busy: Boolean,
    onPassphrase: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(AppStrings.tr(lang, "Rotate encryption keys", "Αλλαγή κλειδιών κρυπτογράφησης")) },
        text = {
            Column {
                Text(AppStrings.tr(lang,
                    "Enter your account passphrase. Your contacts will see a new safety number and should verify you again.",
                    "Εισάγετε τον κωδικό του λογαριασμού σας. Οι επαφές σας θα δουν νέο αριθμό ασφαλείας και πρέπει να σας επαληθεύσουν ξανά."),
                    fontSize = 13.sp)
                OutlinedTextField(passphrase, onPassphrase,
                    label = { Text(AppStrings.tr(lang, "Account passphrase", "Κωδικός λογαριασμού")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("rotate_keys_passphrase"))
                if (status.isNotBlank()) Text(status, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp).testTag("rotate_keys_status"))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && passphrase.isNotBlank(), onClick = onConfirm, modifier = Modifier.testTag("rotate_keys_confirm")) {
                Text(AppStrings.tr(lang, "Rotate", "Αλλαγή"))
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(AppStrings.tr(lang, "Close", "Κλείσιμο")) } }
    )
}

/** Asks before this phone gets a new key and ID. Without an account there is no passphrase to ask for. */
@Composable
fun NewKeysDialog(lang: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(AppStrings.tr(lang, "Get a new ID and new keys?", "Νέο ID και νέα κλειδιά;")) },
    text = {
        Text(AppStrings.tr(lang,
            "This cannot be undone. Your contacts will see a new safety number and should verify you again.",
            "Αυτό δεν αναιρείται. Οι επαφές σας θα δουν νέο αριθμό ασφαλείας και πρέπει να σας επαληθεύσουν ξανά."))
    },
    confirmButton = {
        TextButton(onClick = onConfirm, modifier = Modifier.testTag("new_keys_confirm")) { Text(AppStrings.tr(lang, "Get new keys", "Νέα κλειδιά")) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.tr(lang, "Cancel", "Άκυρο")) } }
)

@Preview(name = "Ask before new keys")
@Composable
private fun PreviewNewKeysDialog() = com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme { NewKeysDialog("en", {}, {}) }

/** Another phone changed this account's key: the password gets the new one. */
@Composable
fun SignInAgainDialog(lang: String, username: String, onDismiss: () -> Unit) {
    val vm: MeshViewModel = viewModel()
    var passphrase by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    SignInAgainDialogContent(
        lang = lang,
        passphrase = passphrase,
        status = status,
        busy = busy,
        onPassphrase = { passphrase = it; status = "" },
        onDismiss = onDismiss,
        onConfirm = {
            busy = true
            status = AppStrings.tr(lang, "Signing in...", "Σύνδεση...")
            vm.claimOrRecoverUsername(username, passphrase, isRecoveryMode = true) { ok, message ->
                busy = false
                status = message
                if (ok) onDismiss()
            }
        }
    )
}

@Composable
private fun SignInAgainDialogContent(
    lang: String,
    passphrase: String,
    status: String,
    busy: Boolean,
    onPassphrase: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(AppStrings.tr(lang, "Sign in again", "Συνδεθείτε ξανά")) },
        text = {
            Column {
                Text(AppStrings.tr(lang,
                    "Your account's keys were changed on another device. Enter your current password to get them.",
                    "Τα κλειδιά του λογαριασμού σας άλλαξαν σε άλλη συσκευή. Εισάγετε τον τρέχοντα κωδικό σας για να τα λάβετε."),
                    fontSize = 13.sp)
                OutlinedTextField(passphrase, onPassphrase,
                    label = { Text(AppStrings.tr(lang, "Account passphrase", "Κωδικός λογαριασμού")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("sign_in_again_passphrase"))
                if (status.isNotBlank()) Text(status, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && passphrase.isNotBlank(), onClick = onConfirm, modifier = Modifier.testTag("sign_in_again_confirm")) {
                Text(AppStrings.tr(lang, "Sign in", "Σύνδεση"))
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(AppStrings.tr(lang, "Close", "Κλείσιμο")) } }
    )
}

/** Stays, also after a restart, until the user says the new Recovery Key is saved. */
@Composable
fun SaveRecoveryKeyDialog(lang: String, recoveryKey: String, onSaved: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = {},
        title = { Text(AppStrings.tr(lang, "Save your new Recovery Key", "Αποθηκεύστε το νέο Κλειδί Ανάκτησης")) },
        text = {
            Column {
                Text(AppStrings.tr(lang, "The old Recovery Key no longer works.", "Το παλιό Κλειδί Ανάκτησης δεν ισχύει πια."),
                    fontSize = 13.sp)
                Text(recoveryKey, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 8.dp).testTag("new_recovery_key"))
            }
        },
        confirmButton = {
            TextButton(onClick = onSaved, modifier = Modifier.testTag("new_recovery_key_saved")) {
                Text(AppStrings.tr(lang, "I saved it", "Το αποθήκευσα"))
            }
        },
        dismissButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(recoveryKey)) }) {
                Text(AppStrings.tr(lang, "Copy", "Αντιγραφή"))
            }
        }
    )
}

@Preview
@Composable
private fun SignInAgainDialogPreview() {
    SignInAgainDialogContent("en", "", "", false, {}, {}, {})
}

@Preview
@Composable
private fun SaveRecoveryKeyDialogPreview() {
    SaveRecoveryKeyDialog("en", "PM-XXXX-XXXX-XXXX", {})
}

@Preview
@Composable
private fun RotateKeysDialogPreview() {
    RotateKeysDialogContent("en", "", "", false, {}, {}, {})
}
