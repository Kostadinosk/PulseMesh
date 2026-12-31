// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import com.kostadinosk.pulsemesh.ui.theme.DepthButton as Button
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Lock
import com.kostadinosk.pulsemesh.ui.screens.chat.ButtonKind
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatDialog
import com.kostadinosk.pulsemesh.ui.screens.chat.DialogText
import com.kostadinosk.pulsemesh.ui.screens.chat.WideButton
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.BuildConfig
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/**
 * PulseMesh v2.0 Updates & Encrypted Offline Backup (.pmbackup) Sub-Screen.
 */
@Composable
fun UpdatesDataSettingsScreen(
    state: MeshUiState,
    backupStatusMessage: String,
    onCheckUpdates: () -> Unit,
    onInstallVerifiedUpdate: () -> Unit,
    onSelectUpdateFlavor: (String) -> Unit = {},
    onExportEncryptedBackup: (passphrase: String) -> Unit,
    onImportEncryptedBackup: (passphrase: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val look = chatLook()
    val lang = state.appLanguage
    var passphrase by remember { mutableStateOf("") }

    SettingsPage("updates_data_settings_screen", modifier) {
        // 1. Verified APK updater
        val activeFlavor = state.selectedUpdateFlavor.lowercase().ifBlank { BuildConfig.FLAVOR_TIER.lowercase() }
        val liteSizeText = state.availableUpdate?.liteAsset?.sizeLabel("~3.5 MB") ?: "~3.5 MB"
        val fullSizeText = state.availableUpdate?.fullAsset?.sizeLabel("~110 MB") ?: "~110 MB"
        SettingsGroup(
            title = AppStrings.tr(lang, "Updates", "Ενημερώσεις"),
            note = AppStrings.tr(
                lang,
                "Every update is checked before it is installed.",
                "Κάθε ενημέρωση ελέγχεται πριν εγκατασταθεί."
            )
        ) {
            SettingsRow(
                title = AppStrings.tr(lang, "Installed", "Εγκατεστημένη"),
                value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR_TIER})"
            )
            if (state.updateCheckStatus.isNotBlank() || state.apkUpdateInstallState.message.isNotBlank()) {
                SettingsBlock {
                    if (state.updateCheckStatus.isNotBlank()) {
                        Text(state.updateCheckStatus, color = if (state.availableUpdate != null) look.accent else look.muted, fontSize = 13.sp)
                    }
                    if (state.apkUpdateInstallState.message.isNotBlank()) {
                        Text(state.apkUpdateInstallState.message, color = look.accent, fontSize = 13.sp)
                    }
                }
            }
            SettingsAction(
                AppStrings.tr(lang, "Check for updates", "Έλεγχος για ενημερώσεις"), onCheckUpdates,
                icon = Icons.Default.Refresh
            )
            if (state.availableUpdate != null) {
                SettingsAction(
                    AppStrings.tr(lang, "Install v${state.availableUpdate.latestVersion} (${activeFlavor.uppercase()})", "Εγκατάσταση v${state.availableUpdate.latestVersion} (${activeFlavor.uppercase()})"),
                    onInstallVerifiedUpdate,
                    icon = Icons.Default.CloudDownload,
                    modifier = Modifier.testTag("updates_install_btn")
                )
            }
        }
        SettingsGroup(title = AppStrings.tr(lang, "Which version to download", "Ποια έκδοση θα κατέβει")) {
            listOf(
                Triple("lite", AppStrings.tr(lang, "Lite ($liteSizeText)", "Lite ($liteSizeText)"), AppStrings.tr(lang, "Chats and map, no calls or walkie-talkie", "Συνομιλίες και χάρτης, χωρίς κλήσεις")),
                Triple("full", AppStrings.tr(lang, "Full ($fullSizeText)", "Full ($fullSizeText)"), AppStrings.tr(lang, "Calls, walkie-talkie, better maps and camera", "Κλήσεις, ασύρματος, χάρτες και κάμερα"))
            ).forEach { (flavorKey, titleLabel, subLabel) ->
                SettingsChoiceRow(
                    title = titleLabel,
                    subtitle = subLabel,
                    selected = activeFlavor == flavorKey,
                    onSelect = { onSelectUpdateFlavor(flavorKey) },
                    modifier = Modifier.testTag("update_flavor_$flavorKey")
                )
            }
        }

        // 2. Encrypted Offline .pmbackup Export & Import
        SettingsGroup(title = AppStrings.tr(lang, "Backup", "Αντίγραφο")) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = look.accent, modifier = Modifier.size(25.dp))
                Column {
                    Text(
                        text = AppStrings.tr(lang, "Encrypted backup file", "Κρυπτογραφημένο αντίγραφο σε αρχείο"),
                        color = look.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }
            Text(
                text = AppStrings.tr(
                    lang,
                    "Your name, @username, keys, medical card, contacts, groups, chats and photos in one file. A new Android phone gets all of it back. The web app takes only your name and keys.\n\nImporting makes this phone the account in the file. Chats already here stay. Location sharing is not changed.",
                    "Το όνομα, το @username, τα κλειδιά, η ιατρική κάρτα, οι επαφές, οι ομάδες, οι συνομιλίες και οι φωτογραφίες σας σε ένα αρχείο. Ένα νέο κινητό Android τα παίρνει όλα πίσω. Η εφαρμογή web παίρνει μόνο το όνομα και τα κλειδιά.\n\nΜε την εισαγωγή αυτό το κινητό γίνεται ο λογαριασμός του αρχείου. Οι συνομιλίες που έχει μένουν. Η κοινοποίηση τοποθεσίας δεν αλλάζει."
                ),
                color = look.muted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text(AppStrings.tr(lang, "Passphrase for the file, 8 characters or more", "Φράση για το αρχείο, 8 χαρακτήρες ή περισσότεροι")) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pmbackup_passphrase_input")
            )
            if (backupStatusMessage.isNotBlank()) {
                Text(
                    text = backupStatusMessage,
                    color = look.accent,
                    fontSize = 13.sp
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { onExportEncryptedBackup(passphrase) },
                    enabled = passphrase.length >= 8,
                    shape = look.shape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("pmbackup_export_btn")
                ) {
                    Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(AppStrings.tr(lang, "Export", "Εξαγωγή"), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { onImportEncryptedBackup(passphrase) },
                    enabled = passphrase.length >= 8,
                    shape = look.shape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("pmbackup_import_btn")
                ) {
                    Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(AppStrings.tr(lang, "Import", "Εισαγωγή"), fontSize = 12.sp)
                }
            }
            }
        }
    }
}

/** Before a file of someone else, or of older keys, replaces the account of this phone. */
@Composable
fun BackupQuestionDialog(lang: String, inFile: String, here: String, onAnswer: (Boolean) -> Unit) = ChatDialog(
    title = AppStrings.tr(lang, "Replace the account of this phone?", "Αντικατάσταση του λογαριασμού αυτού του κινητού;"),
    onDismiss = { onAnswer(false) },
    modifier = Modifier.testTag("backup_question"),
    dismissText = AppStrings.tr(lang, "Cancel", "Ακύρωση"),
    confirm = {
        WideButton(AppStrings.tr(lang, "Replace", "Αντικατάσταση"), { onAnswer(true) }, Modifier.testTag("backup_question_yes"), kind = ButtonKind.RED)
    }
) {
    DialogText(
        if (inFile == here) AppStrings.tr(
            lang, "The file has other keys for $here than this phone. The keys here are replaced, and your contacts may have to check you again.",
            "Το αρχείο έχει άλλα κλειδιά για $here από αυτό το κινητό. Τα κλειδιά εδώ αντικαθίστανται και οι επαφές σας ίσως πρέπει να σας ελέγξουν ξανά."
        ) else AppStrings.tr(
            lang, "This phone is $here. The file is from $inFile. If you go on, this phone becomes $inFile, and the name and keys of $here are deleted from it.",
            "Αυτό το κινητό είναι $here. Το αρχείο είναι από $inFile. Αν συνεχίσετε, το κινητό γίνεται $inFile και το όνομα και τα κλειδιά του $here διαγράφονται από αυτό."
        )
    )
    DialogText(
        AppStrings.tr(lang, "The chats here stay. To be able to go back, cancel and export a backup of this phone first.",
            "Οι συνομιλίες εδώ μένουν. Για να μπορείτε να γυρίσετε πίσω, ακυρώστε και κάντε πρώτα εξαγωγή αντιγράφου αυτού του κινητού."
        )
    )
}

@Preview(name = "Replace the account, Greek")
@Composable
private fun PreviewBackupQuestion() {
    PulseMeshTheme(themePreset = ThemePreset.CLEAN_MESSENGER) { BackupQuestionDialog("el", "@alpha02", "@alpha01") {} }
}

@Preview(name = "Updates & Encrypted Backup", showBackground = true)
@Composable
fun PreviewUpdatesDataSettings() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            UpdatesDataSettingsScreen(
                state = MeshUiState(),
                backupStatusMessage = "Ready to export or restore .pmbackup",
                onCheckUpdates = {},
                onInstallVerifiedUpdate = {},
                onExportEncryptedBackup = {},
                onImportEncryptedBackup = {}
            )
        }
    }
}
