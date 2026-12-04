// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel

/** Settings > Account: "Change password" button and its dialog. Shown only when an @username exists. */
@Composable
fun ChangePasswordRow(lang: String, hasAccount: Boolean, modifier: Modifier = Modifier) {
    if (!hasAccount) return
    val vm: MeshViewModel = viewModel()
    var open by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    OutlinedButton(onClick = { current = ""; next = ""; again = ""; status = ""; open = true }, modifier = modifier.testTag("settings_change_password_button")) {
        Text(AppStrings.tr(lang, "CHANGE PASSWORD", "ΑΛΛΑΓΗ ΚΩΔΙΚΟΥ"), fontSize = 10.sp)
    }
    if (!open) return
    val pwKeyboard = KeyboardOptions(keyboardType = KeyboardType.Password)
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(AppStrings.tr(lang, "Change password", "Αλλαγή κωδικού")) },
        text = {
            Column {
                OutlinedTextField(current, { current = it; status = "" }, label = { Text(AppStrings.tr(lang, "Current password", "Τρέχων κωδικός")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = pwKeyboard,
                    modifier = Modifier.fillMaxWidth().testTag("change_pw_current"))
                OutlinedTextField(next, { next = it; status = "" }, label = { Text(AppStrings.tr(lang, "New password (12+ characters)", "Νέος κωδικός (12+ χαρακτήρες)")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = pwKeyboard,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("change_pw_new"))
                OutlinedTextField(again, { again = it; status = "" }, label = { Text(AppStrings.tr(lang, "New password again", "Νέος κωδικός ξανά")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = pwKeyboard,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("change_pw_again"))
                if (status.isNotBlank()) Text(status, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp).testTag("change_pw_status"))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                when {
                    current.isBlank() -> status = AppStrings.tr(lang, "Enter your current password.", "Εισάγετε τον τρέχοντα κωδικό.")
                    !TacticalE2eeManager.isValidVaultPassphrase(next.trim()) -> status = AppStrings.tr(lang,
                        "New password must be at least 12 characters, not only digits, and not a common password.",
                        "Ο νέος κωδικός θέλει 12+ χαρακτήρες, όχι μόνο ψηφία, και όχι κοινός κωδικός.")
                    next != again -> status = AppStrings.tr(lang, "The two new passwords do not match.", "Οι δύο νέοι κωδικοί δεν ταιριάζουν.")
                    else -> {
                        busy = true
                        status = AppStrings.tr(lang, "Changing...", "Αλλαγή...")
                        vm.changeAccountPassword(current, next) { ok, msg ->
                            busy = false
                            status = msg
                            if (ok) { current = ""; next = ""; again = "" }
                        }
                    }
                }
            }) { Text(AppStrings.tr(lang, "Change", "Αλλαγή")) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text(AppStrings.tr(lang, "Close", "Κλείσιμο")) } }
    )
}
