// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.util.AppStrings

/**
 * Forgotten passphrase, with the Recovery Key: logs in with it and then sets [newPassphrase]. The Recovery Key stays valid.
 * There is no way without the key or a phone that is still logged in, because the relay only has closed vaults.
 */
internal fun MeshViewModel.resetForgottenPassphrase(username: String, recoveryKey: String, newPassphrase: String, onResult: (Boolean, String) -> Unit) {
    val lang = uiState.value.appLanguage
    // Checked before logging in, so that a bad new passphrase does not leave the job half done.
    if (!TacticalE2eeManager.isValidVaultPassphrase(newPassphrase.trim())) {
        onResult(false, AppStrings.tr(lang, "The new passphrase needs at least 12 characters, not only digits.", "Η νέα φράση θέλει τουλάχιστον 12 χαρακτήρες, όχι μόνο αριθμούς."))
        return
    }
    claimOrRecoverUsername(username, pin = "", recoveryKeyInput = recoveryKey.trim(), isRecoveryMode = true) { isIn, message ->
        if (!isIn) onResult(false, message)
        else upgradeAccountVaultPassphraseImpl(newPassphrase, { ok, why ->
            onResult(
                ok,
                if (ok) why else AppStrings.tr(
                    lang, "You are logged in, but the passphrase is still the old one. $why Try again in Settings, Profile.",
                    "Συνδεθήκατε, αλλά ισχύει ακόμη η παλιά φράση. $why Δοκιμάστε ξανά στις Ρυθμίσεις, Προφίλ."
                )
            )
        })
    }
}

/**
 * Forgotten passphrase on a phone that is still logged in, which has the account's key. Who forgot one may have lost the
 * other, so there is a new Recovery Key too, and the old one ends.
 */
internal fun MeshViewModel.setNewPassphraseHere(newPassphrase: String, onResult: (Boolean, String) -> Unit) =
    upgradeAccountVaultPassphraseImpl(newPassphrase, onResult, isNewRecoveryKey = true)
