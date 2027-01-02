// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/** Covers the whole app until the PIN or the lock of the phone opens it. */
@Composable
fun AppLockOverlay(
    hasPinConfigured: Boolean,
    biometricAvailable: Boolean,
    onUnlockWithPin: (String) -> Boolean,
    onRequestBiometric: () -> Unit,
    errorHint: String = "",
    lang: String = "en"
) = ChatTypography {
    val look = chatLook()
    var pinInput by remember { mutableStateOf("") }
    var localError by remember(errorHint) { mutableStateOf(errorHint) }

    LaunchedEffect(biometricAvailable) {
        if (biometricAvailable) {
            onRequestBiometric()
        }
    }

    Box(
        // A solid colour first: nothing of the app may show through.
        modifier = Modifier.fillMaxSize().background(look.base.last().copy(alpha = 1f)).chatBackground(look, calm = true).safeDrawingPadding().testTag("app_lock_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.size(84.dp).glossy(look, look.shape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = look.onFill, modifier = Modifier.size(40.dp))
            }
            Text(
                tr(lang, "PulseMesh is locked", "Το PulseMesh είναι κλειδωμένο"), color = look.ink, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp).semantics { heading() }
            )
            if (hasPinConfigured) {
                Panel {
                    LookField(
                        "PIN", pinInput, { pinInput = it; localError = "" }, Modifier.testTag("app_lock_pin_input"),
                        transformation = PasswordVisualTransformation(), keyboard = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                }
            }
            if (localError.isNotBlank()) {
                Text(
                    localError, color = LocalPulseTokens.current.palette.red, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            if (hasPinConfigured) {
                BigButton(
                    tr(lang, "Unlock", "Ξεκλείδωμα"),
                    {
                        if (!onUnlockWithPin(pinInput)) {
                            localError = tr(lang, "Wrong PIN. Try again.", "Λάθος PIN. Δοκιμάστε ξανά.")
                            pinInput = ""
                        }
                    },
                    Modifier.fillMaxWidth().testTag("app_lock_unlock_button"), main = true, enabled = pinInput.length >= 4
                )
            }
            if (biometricAvailable) {
                BigButton(
                    tr(lang, "Use fingerprint or phone lock", "Δακτυλικό αποτύπωμα ή κλείδωμα κινητού"), onRequestBiometric,
                    Modifier.fillMaxWidth().testTag("app_lock_biometric_button"), main = !hasPinConfigured, icon = Icons.Default.Fingerprint
                )
            }
        }
    }
}

@Preview(name = "App lock")
@Composable
private fun PreviewAppLock() = PulseMeshTheme { AppLockOverlay(true, true, { false }, {}) }

@Preview(name = "App lock, Greek")
@Composable
private fun PreviewAppLockGreek() = PulseMeshTheme { AppLockOverlay(true, false, { false }, {}, lang = "el") }
