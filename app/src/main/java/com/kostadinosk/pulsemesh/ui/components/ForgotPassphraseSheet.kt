// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/** The username, the Recovery Key and the new passphrase, and then what came of it. */
typealias ResetPassphrase = (username: String, recoveryKey: String, next: String, onResult: (Boolean, String) -> Unit) -> Unit

/**
 * Sets a new account passphrase without the old one. [isLoggedIn]: this phone has the account's key, so no Recovery Key is asked for.
 */
@Composable
fun ForgotPassphraseSheet(
    lang: String, username: String, isLoggedIn: Boolean, onReset: ResetPassphrase, onDismiss: () -> Unit, onDone: () -> Unit = onDismiss
) = LookSheet(onDismiss) { ForgotPassphraseContent(lang, username, isLoggedIn, onReset, onDismiss, onDone) }

@Composable
fun ForgotPassphraseContent(
    lang: String, username: String, isLoggedIn: Boolean, onReset: ResetPassphrase, onDismiss: () -> Unit, onDone: () -> Unit
) {
    val look = chatLook()
    var name by remember { mutableStateOf(username) }
    var key by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var isDone by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val hidden = PasswordVisualTransformation()
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Password)

    SheetBody(
        tr(lang, "New passphrase", "Νέα φράση πρόσβασης"), lang, onDismiss, Modifier.testTag("forgot_passphrase_sheet"),
        subtitle = if (isLoggedIn) "@$username" else ""
    ) {
        if (isDone) {
            Text(message, color = look.ink, fontSize = 17.sp, lineHeight = 24.sp, modifier = Modifier.testTag("forgot_done"))
            BigButton(tr(lang, "Done", "Τέλος"), onDone, Modifier.fillMaxWidth().testTag("forgot_done_btn"), main = true)
            return@SheetBody
        }
        SheetNote(
            if (isLoggedIn) tr(
                lang, "You are logged in on this phone, so you can set a new one without the old. You also get a new recovery key. The old key stops working.",
                "Είστε συνδεδεμένοι σε αυτό το κινητό, οπότε ορίζετε νέα χωρίς την παλιά. Θα πάρετε και νέο κλειδί ανάκτησης. Το παλιό παύει να ισχύει."
            ) else tr(
                lang, "Use the recovery key you saved when you made the account. It starts with PMRK.",
                "Χρησιμοποιήστε το κλειδί ανάκτησης που αποθηκεύσατε όταν φτιάξατε τον λογαριασμό. Αρχίζει με PMRK."
            )
        )
        Panel {
            if (!isLoggedIn) {
                LookField(tr(lang, "Username", "Όνομα χρήστη"), name, { name = it.trim().take(24); message = "" }, Modifier.testTag("forgot_username"), prefix = "@")
                Hairline()
                LookField(
                    tr(lang, "Recovery key", "Κλειδί ανάκτησης"), key, { key = it.take(64); message = "" }, Modifier.testTag("forgot_key"),
                    keyboard = keyboard
                )
                Hairline()
            }
            LookField(
                tr(lang, "New passphrase, 12 characters or more", "Νέα φράση, 12 χαρακτήρες ή περισσότεροι"), next, { next = it.take(128); message = "" },
                Modifier.testTag("forgot_new"), transformation = hidden, keyboard = keyboard
            )
            Hairline()
            LookField(
                tr(lang, "The new one again", "Η νέα ξανά"), again, { again = it.take(128); message = "" },
                Modifier.testTag("forgot_again"), transformation = hidden, keyboard = keyboard
            )
        }
        if (message.isNotBlank()) {
            Text(message, color = LocalPulseTokens.current.palette.red, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.testTag("forgot_message"))
        }
        BigButton(
            if (isBusy) tr(lang, "Working...", "Περιμένετε...") else tr(lang, "Set new passphrase", "Ορισμός νέας φράσης"),
            {
                val problem = when {
                    !isLoggedIn && !TacticalE2eeManager.isValidRecoveryKey(key) ->
                        tr(lang, "This is not a whole recovery key. Check it against what you saved.", "Το κλειδί ανάκτησης δεν είναι πλήρες. Συγκρίνετέ το με αυτό που αποθηκεύσατε.")
                    !TacticalE2eeManager.isValidVaultPassphrase(next.trim()) ->
                        tr(lang, "Use at least 12 characters, not only digits, and nothing too common.", "Τουλάχιστον 12 χαρακτήρες, όχι μόνο αριθμοί και όχι κάτι συνηθισμένο.")
                    next != again -> tr(lang, "The two are not the same.", "Οι δύο φράσεις δεν είναι ίδιες.")
                    else -> ""
                }
                message = problem
                if (problem.isEmpty()) {
                    isBusy = true
                    onReset(name, key, next.trim()) { ok, text ->
                        isBusy = false
                        isDone = ok
                        message = text
                    }
                }
            },
            Modifier.fillMaxWidth().testTag("forgot_set_btn"), main = true, enabled = !isBusy && name.length >= 3 && next.isNotEmpty() && again.isNotEmpty()
        )
        if (!isLoggedIn) SheetNote(
            tr(
                lang,
                "No recovery key? On a phone that is still logged in, open Settings, then Profile, and tap \"Forgot passphrase\". Without the key or such a phone nobody can open the account, not even us. You can still make a new one.",
                "Δεν έχετε κλειδί; Σε κινητό που είναι ακόμη συνδεδεμένο ανοίξτε Ρυθμίσεις, μετά Προφίλ, και πατήστε «Ξέχασα τη φράση». Χωρίς κλειδί ή τέτοιο κινητό κανείς δεν ανοίγει τον λογαριασμό, ούτε εμείς. Μπορείτε να φτιάξετε νέο."
            )
        )
    }
}

@Preview(name = "Forgot passphrase")
@Composable
private fun PreviewForgot() = PulseMeshTheme { ForgotPassphraseContent("en", "", false, { _, _, _, _ -> }, {}, {}) }

@Preview(name = "Forgot passphrase, logged in, Greek")
@Composable
private fun PreviewForgotLoggedIn() = PulseMeshTheme { ForgotPassphraseContent("el", "alpha01", true, { _, _, _, _ -> }, {}, {}) }
