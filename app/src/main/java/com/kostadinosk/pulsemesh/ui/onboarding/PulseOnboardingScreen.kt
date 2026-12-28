// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.InteractiveMapAreaSelectorDialog
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.HardwareCapabilityDetector
import com.kostadinosk.pulsemesh.util.HardwareCapabilityReport
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

enum class OnboardingTrack {
    CHOOSER,
    FAST_3_STEP,
    CUSTOM_5_STEP
}

/**
 * PulseMesh v2.0 Dual-Track Onboarding:
 * - Step 0: Choose Fast Setup (3 steps, <30s) OR Custom Field-Ready Setup (5 steps, adds Offline Map + ICE Card).
 * - Powered by runtime HardwareCapabilityDetector (accurate device/codename/SoC & OEM battery tips).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PulseOnboardingScreen(
    state: MeshUiState,
    onUpdateCallsign: (String) -> Unit,
    onReserveUsername: (username: String, passphrase: String) -> Unit,
    onRequestPermissions: () -> Unit,
    onDownloadMapRegion: (lat: Double, lon: Double, radiusKm: Double, label: String) -> Unit,
    onSaveIceInfo: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onFinish: () -> Unit,
    onAuthenticateUsername: ((username: String, secret: String, isLoginMode: Boolean, onResult: (Boolean, String) -> Unit) -> Unit)? = null,
    onCheckUsername: (suspend (String) -> Boolean?)? = null
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val context = LocalContext.current
    val lang = state.appLanguage

    // Fast setup starts right away: one screen fewer. The full field-ready setup is a link on step 1.
    var track by remember { mutableStateOf(OnboardingTrack.FAST_3_STEP) }
    var stepIndex by remember { mutableIntStateOf(1) } // 1..3 (fast) or 1..5 (custom)
    var callsignInput by remember(state.operatorCallsign) { mutableStateOf(state.operatorCallsign) }
    var usernameInput by remember(state.claimedUsername) { mutableStateOf(state.claimedUsername) }
    var passphraseInput by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var isLoginMode by remember { mutableStateOf(false) }
    var authErrorMsg by remember { mutableStateOf("") }
    var iceInput by remember(state.iceMedicalInfo) { mutableStateOf(state.iceMedicalInfo) }
    var showMapSelector by remember { mutableStateOf(false) }

    val totalSteps = if (track == OnboardingTrack.CUSTOM_5_STEP) 5 else 3

    Surface(
        color = p.background,
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .testTag("pulse_onboarding_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "PulseMesh v${com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME}",
                        color = tokens.accentPrimary,
                        fontFamily = tokens.labelFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = if (track == OnboardingTrack.CHOOSER) {
                            AppStrings.tr(lang, "Choose Your Setup", "Επιλέξτε Ρύθμιση")
                        } else {
                            AppStrings.tr(lang, "Step $stepIndex of $totalSteps", "Βήμα $stepIndex από $totalSteps")
                        },
                        color = p.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp
                    )
                }
                TextButton(
                    onClick = onFinish,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_skip_btn")
                ) {
                    Text(
                        AppStrings.tr(lang, "Skip", "Παράλειψη"),
                        color = p.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (track != OnboardingTrack.CHOOSER) {
                LinearProgressIndicator(
                    progress = { stepIndex.toFloat() / totalSteps.toFloat() },
                    color = tokens.accentPrimary,
                    trackColor = p.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(tokens.pillShape)
                )
            }

            when {
                track == OnboardingTrack.CHOOSER -> {
                    Text(
                        text = AppStrings.tr(
                            lang,
                            "Start chatting off-grid in under 30 seconds, or complete the full field-ready setup with offline maps and emergency medical info.",
                            "Ξεκινήστε εκτός δικτύου σε λιγότερο από 30 δευτερόλεπτα ή ολοκληρώστε την πλήρη ρύθμιση πεδίου με χάρτες εκτός σύνδεσης και κάρτα ICE."
                        ),
                        color = p.textSecondary,
                        fontSize = 13.sp
                    )

                    OnboardingTrackCard(
                        title = AppStrings.tr(lang, "Fast Setup (Recommended)", "Γρήγορη Ρύθμιση (Προτείνεται)"),
                        badge = AppStrings.tr(lang, "3 STEPS • <30s", "3 ΒΗΜΑΤΑ • <30δ"),
                        description = AppStrings.tr(
                            lang,
                            "1. Pick Callsign + optional @username\n2. Grant Radio Permissions + Auto-Detected Hardware check\n3. Quick QR / NFC Pair or jump straight into Chats",
                            "1. Επιλογή Callsign + προαιρετικό @username\n2. Άδειες Ραδιοσυχνοτήτων + Αυτόματη ανίχνευση συσκευής\n3. Γρήγορη σύζευξη QR/NFC ή είσοδος στα Chats"
                        ),
                        icon = Icons.Default.Bolt,
                        accent = tokens.accentPrimary,
                        onClick = {
                            track = OnboardingTrack.FAST_3_STEP
                            stepIndex = 1
                        },
                        tag = "onboarding_track_fast"
                    )

                    OnboardingTrackCard(
                        title = AppStrings.tr(lang, "Custom Field-Ready Setup", "Πλήρης Ρύθμιση Πεδίου"),
                        badge = AppStrings.tr(lang, "5 STEPS • EXPEDITION", "5 ΒΗΜΑΤΑ • ΕΚΣΤΡΑΤΕΙΑ"),
                        description = AppStrings.tr(
                            lang,
                            "Includes everything in Fast Setup PLUS:\n4. Download Offline Map Region for zero-signal navigation\n5. Configure ICE Emergency Medical Card & Safety check-in",
                            "Περιλαμβάνει τη Γρήγορη Ρύθμιση ΚΑΙ:\n4. Λήψη Περιοχής Χάρτη Εκτός Σύνδεσης\n5. Κάρτα Έκτακτης Ανάγκης ICE & ρυθμίσεις ασφάλειας"
                        ),
                        icon = Icons.Default.Tune,
                        accent = tokens.accentSecondary,
                        onClick = {
                            track = OnboardingTrack.CUSTOM_5_STEP
                            stepIndex = 1
                        },
                        tag = "onboarding_track_custom"
                    )

                    // Compact auto-detected hardware preview right on Step 0
                    state.hardwareReport?.let { hw ->
                        HardwareSummaryCard(lang = state.appLanguage, hw = hw, onOpenBatterySettings = {
                            HardwareCapabilityDetector.launchOemBatterySettings(context, hw.batteryBypassGuide)
                        })
                    }
                }

                stepIndex == 1 -> {
                    // Step 1: Callsign + Optional (Recommended) @username
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pulseSurfaceCard()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = tokens.accentPrimary)
                            Text(
                                text = AppStrings.tr(lang, "Your Identity", "Η Ταυτότητά σας"),
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        OutlinedTextField(
                            value = callsignInput,
                            onValueChange = { callsignInput = it },
                            label = { Text(AppStrings.tr(lang, "Callsign / Display Name", "Όνομα / Callsign")) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_callsign_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                false to AppStrings.tr(lang, "Sign Up", "Εγγραφή"),
                                true to AppStrings.tr(lang, "Log In", "Σύνδεση")
                            ).forEach { (loginOpt, label) ->
                                val selected = isLoginMode == loginOpt
                                Surface(
                                    color = if (selected) tokens.accentPrimary.copy(alpha = 0.2f) else p.surfaceVariant,
                                    shape = tokens.pillShape,
                                    border = BorderStroke(1.dp, if (selected) tokens.accentPrimary else p.border),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(tokens.pillShape)
                                        .clickable {
                                            isLoginMode = loginOpt
                                            authErrorMsg = ""
                                        }
                                        .testTag(if (loginOpt) "onboarding_mode_login" else "onboarding_mode_signup")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (selected) tokens.accentPrimary else p.textSecondary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = if (isLoginMode) {
                                AppStrings.tr(
                                    lang,
                                    "Log in to your existing @username account to restore your node ID, contacts, and E2EE keys.",
                                    "Συνδεθείτε στον υπάρχοντα λογαριασμό @username για επαναφορά ταυτότητας και κλειδιών E2EE."
                                )
                            } else {
                                AppStrings.tr(
                                    lang,
                                    "Optional: Sign up for a new @username account, or leave blank to continue off-grid.",
                                    "Προαιρετικό: Εγγραφείτε για νέο @username ή αφήστε το κενό για συνέχεια εκτός δικτύου."
                                )
                            },
                            color = p.textSecondary,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = usernameInput,
                            onValueChange = {
                                usernameInput = it.filter { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' }.take(24)
                                authErrorMsg = ""
                            },
                            label = {
                                Text(
                                    if (isLoginMode) {
                                        AppStrings.tr(lang, "@username", "@username")
                                    } else {
                                        AppStrings.tr(lang, "@username (Optional)", "@username (Προαιρετικό)")
                                    }
                                )
                            },
                            prefix = { Text("@") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_username_input")
                        )
                        if (!isLoginMode && onCheckUsername != null && usernameInput.isNotBlank() &&
                            !usernameInput.equals(state.claimedUsername, ignoreCase = true)
                        ) {
                            // null = checking or unknown, true = free, false = taken
                            var availability by remember(usernameInput) { mutableStateOf<Boolean?>(null) }
                            var checked by remember(usernameInput) { mutableStateOf(false) }
                            var alternatives by remember(usernameInput) { mutableStateOf<List<String>>(emptyList()) }
                            val problem = com.kostadinosk.pulsemesh.mesh.UsernameRules.problem(usernameInput)
                            LaunchedEffect(usernameInput) {
                                if (problem != null) return@LaunchedEffect
                                kotlinx.coroutines.delay(500)
                                availability = onCheckUsername(usernameInput)
                                checked = true
                                if (availability == false) {
                                    alternatives = com.kostadinosk.pulsemesh.mesh.UsernameRules
                                        .suggestions(usernameInput, 5)
                                        .filter { onCheckUsername(it) == true }
                                        .take(3)
                                }
                            }
                            val (msg, col) = when {
                                problem != null -> AppStrings.tr(lang, "Use at least 3 letters or numbers.", "Χρησιμοποιήστε τουλάχιστον 3 γράμματα ή αριθμούς.") to p.textSecondary
                                !checked -> AppStrings.tr(lang, "Checking...", "Έλεγχος...") to p.textSecondary
                                availability == true -> AppStrings.tr(lang, "@${usernameInput.lowercase()} is available.", "Το @${usernameInput.lowercase()} είναι διαθέσιμο.") to p.emerald
                                availability == false -> AppStrings.tr(lang, "@${usernameInput.lowercase()} is taken. Try one of these:", "Το @${usernameInput.lowercase()} είναι πιασμένο. Δοκιμάστε:") to p.red
                                else -> AppStrings.tr(lang, "Cannot check right now (offline?). You can still try to claim it.", "Δεν γίνεται έλεγχος τώρα (εκτός δικτύου;). Μπορείτε να το δοκιμάσετε.") to p.textSecondary
                            }
                            Text(text = msg, color = col, fontSize = 12.sp, modifier = Modifier.testTag("onboarding_username_status"))
                            if (availability == false && alternatives.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    alternatives.forEach { alt ->
                                        AssistChip(
                                            onClick = { usernameInput = alt },
                                            label = { Text("@$alt", fontSize = 12.sp) },
                                            modifier = Modifier.testTag("onboarding_username_suggestion")
                                        )
                                    }
                                }
                            }
                        }
                        val cleanTypedUser = usernameInput.trim()
                        val isUnchangedClaimedAccount = !isLoginMode &&
                            state.claimedUsername.isNotBlank() &&
                            cleanTypedUser.equals(state.claimedUsername, ignoreCase = true) &&
                            state.hasAccountPin &&
                            passphraseInput.isEmpty()
                        if ((cleanTypedUser.isNotEmpty() || isLoginMode) && !isUnchangedClaimedAccount) {
                            OutlinedTextField(
                                value = passphraseInput,
                                onValueChange = {
                                    passphraseInput = it.take(128)
                                    authErrorMsg = ""
                                },
                                label = {
                                    Text(
                                        if (isLoginMode) {
                                            AppStrings.tr(
                                                lang,
                                                "Passphrase (12+ chars), Legacy Secret, or PMRK-... Key",
                                                "Κωδικός (12+ χαρ.) ή κλειδί PMRK-..."
                                            )
                                        } else {
                                            AppStrings.tr(
                                                lang,
                                                "Required: Strong Passphrase (12+ chars, non-numeric)",
                                                "Απαιτείται: Ισχυρός Κωδικός (12+ χαρ., όχι μόνο αριθμοί)"
                                            )
                                        }
                                    )
                                },
                                visualTransformation = if (showPassphrase) {
                                    androidx.compose.ui.text.input.VisualTransformation.None
                                } else {
                                    androidx.compose.ui.text.input.PasswordVisualTransformation()
                                },
                                trailingIcon = {
                                    androidx.compose.material3.IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                        Icon(
                                            imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (showPassphrase) AppStrings.tr(lang, "Hide passphrase", "Απόκρυψη φράσης πρόσβασης") else AppStrings.tr(lang, "Show passphrase", "Εμφάνιση φράσης πρόσβασης")
                                        )
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("onboarding_username_secret_input")
                            )
                            val secretValid = if (isLoginMode) {
                                com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidLegacyAccountSecret(passphraseInput) ||
                                    passphraseInput.trim().startsWith("PMRK-", ignoreCase = true)
                            } else {
                                com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidVaultPassphrase(passphraseInput)
                            }
                            if (cleanTypedUser.isNotEmpty() && cleanTypedUser.length < 3) {
                                Text(
                                    text = AppStrings.tr(
                                        lang,
                                        "Username must be at least 3 characters AND protected with a 12+ character passphrase.",
                                        "Το @username πρέπει να έχει τουλάχιστον 3 χαρακτήρες και κωδικό 12+ χαρακτήρων."
                                    ),
                                    color = tokens.statusWarning,
                                    fontSize = 11.sp
                                )
                            } else if (cleanTypedUser.length >= 3 && !secretValid) {
                                Text(
                                    text = if (isLoginMode) {
                                        AppStrings.tr(
                                            lang,
                                            "Enter your passphrase or PMRK-... Recovery Key to log in to @$cleanTypedUser.",
                                            "Εισάγετε τον κωδικό ή το κλειδί PMRK-... για σύνδεση στο @$cleanTypedUser."
                                        )
                                    } else {
                                        AppStrings.tr(
                                            lang,
                                            "Create a strong passphrase of at least 12 characters (not only digits) to sign up @$cleanTypedUser, or clear @username to continue off-grid.",
                                            "Ορίστε ισχυρό κωδικό τουλάχιστον 12 χαρακτήρων για εγγραφή του @$cleanTypedUser."
                                        )
                                    },
                                    color = tokens.statusWarning,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        if (authErrorMsg.isNotBlank()) {
                            Text(
                                text = authErrorMsg,
                                color = tokens.statusDanger,
                                fontSize = 11.sp,
                                modifier = Modifier.testTag("onboarding_auth_error")
                            )
                        }
                    }
                }

                stepIndex == 2 -> {
                    // Step 2: Permissions + Accurate Auto-Detected Hardware & OEM Battery Bypass
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pulseSurfaceCard()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = tokens.accentPrimary)
                            Text(
                                text = AppStrings.tr(lang, "Radio Permissions & Device Check", "Άδειες Ραδιοσυχνοτήτων & Έλεγχος Συσκευής"),
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Text(
                            text = if (state.hasRequiredPermissions) {
                                AppStrings.tr(lang, "Bluetooth, Nearby Wi-Fi, Location, and Audio permissions are granted.", "Οι άδειες Bluetooth, Wi-Fi, Τοποθεσίας και Ήχου είναι ενεργές.")
                            } else {
                                AppStrings.tr(lang, "PulseMesh uses Bluetooth LE, Wi-Fi Direct, and optional Location strictly locally for peer-to-peer mesh discovery.", "Το PulseMesh χρησιμοποιεί Bluetooth LE, Wi-Fi Direct και Τοποθεσία αποκλειστικά τοπικά για ανίχνευση κόμβων.")
                            },
                            color = p.textSecondary,
                            fontSize = 12.sp
                        )
                        if (state.hasRequiredPermissions) {
                            Surface(
                                color = tokens.statusOnline.copy(alpha = 0.14f),
                                shape = tokens.buttonShape,
                                border = BorderStroke(1.dp, tokens.statusOnline.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = AppStrings.tr(lang, "Permissions granted", "Οι άδειες δόθηκαν"),
                                        tint = tokens.statusOnline,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = AppStrings.tr(lang, "Permissions Active", "Άδειες Ενεργές"),
                                        color = p.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        } else {
                            Button(
                                onClick = onRequestPermissions,
                                shape = tokens.buttonShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = tokens.accentPrimary,
                                    contentColor = Color.Black
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text(
                                    text = AppStrings.tr(lang, "Grant Mesh Permissions", "Χορήγηση Αδειών Mesh"),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    state.hardwareReport?.let { hw ->
                        HardwareSummaryCard(lang = state.appLanguage, hw = hw, onOpenBatterySettings = {
                            HardwareCapabilityDetector.launchOemBatterySettings(context, hw.batteryBypassGuide)
                        })
                    }
                }

                track == OnboardingTrack.CUSTOM_5_STEP && stepIndex == 3 -> {
                    // Step 3 (Custom): Offline Map Area Download
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pulseSurfaceCard()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Map, contentDescription = null, tint = tokens.accentSecondary)
                            Text(
                                text = AppStrings.tr(lang, "Offline Map Region", "Περιοχή Χάρτη Εκτός Σύνδεσης"),
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Text(
                            text = AppStrings.tr(
                                lang,
                                "Pre-cache your city, trail, or region now so Tactical Map 2.0 works completely offline. You can also import .mbtiles or .pmtiles later.",
                                "Αποθηκεύστε τον χάρτη της περιοχής σας τώρα ώστε να λειτουργεί 100% εκτός σύνδεσης."
                            ),
                            color = p.textSecondary,
                            fontSize = 12.sp
                        )
                        OutlinedButton(
                            onClick = { showMapSelector = true },
                            shape = tokens.buttonShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(AppStrings.tr(lang, "Select & Download Offline Area", "Επιλογή & Λήψη Περιοχής"))
                        }
                    }
                }

                track == OnboardingTrack.CUSTOM_5_STEP && stepIndex == 4 -> {
                    // Step 4 (Custom): ICE Emergency Medical Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pulseSurfaceCard()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.HealthAndSafety, contentDescription = null, tint = tokens.statusDanger)
                            Text(
                                text = AppStrings.tr(lang, "ICE Emergency Card", "Κάρτα Έκτακτης Ανάγκης ICE"),
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Text(
                            text = AppStrings.tr(
                                lang,
                                "Optional medical notes (blood type, allergies, emergency contact) attached only when you trigger SOS.",
                                "Προαιρετικά ιατρικά στοιχεία (ομάδα αίματος, αλλεργίες, επαφή) που στέλνονται μόνο σε SOS."
                            ),
                            color = p.textSecondary,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = iceInput,
                            onValueChange = { iceInput = it },
                            label = { Text(AppStrings.tr(lang, "Blood Type, Allergies, ICE Contact", "Ομάδα Αίματος, Αλλεργίες, Επαφή")) },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                else -> {
                    // Final Step (Step 3 in Fast, Step 5 in Custom): Quick Pair & Enter Chats
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pulseSurfaceCard(accentBorder = tokens.statusOnline.copy(alpha = 0.5f))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = tokens.statusOnline)
                            Text(
                                text = AppStrings.tr(lang, "Ready to Mesh", "Έτοιμοι για Σύνδεση"),
                                color = p.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Text(
                            text = AppStrings.tr(
                                lang,
                                "Your end-to-end encryption keys and hardware radios are active. Scan a friend's QR code now or jump straight into Chats.",
                                "Τα κλειδιά κρυπτογράφησης end-to-end και τα ραδιοσυστήματα είναι ενεργά. Σαρώστε QR φίλου τώρα ή μπείτε στα Chats."
                            ),
                            color = p.textSecondary,
                            fontSize = 12.sp
                        )
                        OutlinedButton(
                            onClick = onOpenQrScanner,
                            shape = tokens.buttonShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(AppStrings.tr(lang, "Scan Peer or Group QR", "Σάρωση QR Κόμβου ή Ομάδας"))
                        }
                    }
                }
            }

            if (track == OnboardingTrack.FAST_3_STEP && stepIndex == 1) {
                TextButton(
                    onClick = { track = OnboardingTrack.CUSTOM_5_STEP },
                    modifier = Modifier.fillMaxWidth().testTag("onboarding_track_custom")
                ) {
                    Text(
                        AppStrings.tr(lang, "Want offline maps and an emergency card too? Use the full setup", "Θέλετε και χάρτες εκτός σύνδεσης και κάρτα ICE; Πλήρης ρύθμιση"),
                        fontSize = 12.sp
                    )
                }
            }
            if (track != OnboardingTrack.CHOOSER) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (stepIndex > 1) OutlinedButton(
                        onClick = { stepIndex-- },
                        shape = tokens.buttonShape,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(AppStrings.tr(lang, "Back", "Πίσω"))
                    }
                    val cleanStep1Username = usernameInput.trim()
                    val unchangedExistingUser = !isLoginMode &&
                        state.claimedUsername.isNotBlank() &&
                        cleanStep1Username.equals(state.claimedUsername, ignoreCase = true) &&
                        state.hasAccountPin &&
                        passphraseInput.isEmpty()
                    val step1SecretReady = if (isLoginMode) {
                        com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidLegacyAccountSecret(passphraseInput) ||
                            passphraseInput.trim().startsWith("PMRK-", ignoreCase = true)
                    } else {
                        com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidVaultPassphrase(passphraseInput)
                    }
                    val step1NeedsAuth = stepIndex == 1 && !unchangedExistingUser && (isLoginMode || cleanStep1Username.isNotEmpty())
                    val step1CanAdvance = if (stepIndex != 1) {
                        true
                    } else if (step1NeedsAuth) {
                        !state.isReservingUsername && cleanStep1Username.length >= 3 && step1SecretReady
                    } else {
                        true
                    }
                    Button(
                        enabled = step1CanAdvance,
                        onClick = {
                            if (stepIndex == 1) {
                                if (callsignInput.isNotBlank()) onUpdateCallsign(callsignInput.trim())
                                if (step1NeedsAuth) {
                                    authErrorMsg = ""
                                    if (onAuthenticateUsername != null) {
                                        onAuthenticateUsername(cleanStep1Username, passphraseInput.trim(), isLoginMode) { ok, msg ->
                                            if (ok) {
                                                authErrorMsg = ""
                                                if (stepIndex < totalSteps) stepIndex++ else onFinish()
                                            } else {
                                                authErrorMsg = msg
                                            }
                                        }
                                        return@Button
                                    } else {
                                        onReserveUsername(cleanStep1Username, passphraseInput.trim())
                                    }
                                }
                            }
                            if (track == OnboardingTrack.CUSTOM_5_STEP && stepIndex == 4 && iceInput.isNotBlank()) {
                                onSaveIceInfo(iceInput.trim())
                            }
                            if (stepIndex < totalSteps) {
                                stepIndex++
                            } else {
                                onFinish()
                            }
                        },
                        shape = tokens.buttonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = if (tokens.isDark) Color.Black else Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("onboarding_next_btn")
                    ) {
                        Text(
                            text = when {
                                stepIndex == 1 && state.isReservingUsername -> AppStrings.tr(lang, "Working...", "Περιμένετε...")
                                step1NeedsAuth && isLoginMode -> AppStrings.tr(lang, "Log In", "Σύνδεση")
                                step1NeedsAuth && !isLoginMode -> AppStrings.tr(lang, "Sign Up", "Εγγραφή")
                                stepIndex < totalSteps -> AppStrings.tr(lang, "Continue", "Συνέχεια")
                                else -> AppStrings.tr(lang, "Enter Chats", "Είσοδος στα Chats")
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    if (showMapSelector) {
        InteractiveMapAreaSelectorDialog(
            lang = state.appLanguage,
            initialLat = (state.userLatitude ?: 0.0).takeIf { it != 0.0 } ?: 37.9838,
            initialLon = (state.userLongitude ?: 0.0).takeIf { it != 0.0 } ?: 23.7275,
            onDismissRequest = { showMapSelector = false },
            onDownloadComplete = {
                showMapSelector = false
                onDownloadMapRegion(
                    (state.userLatitude ?: 0.0).takeIf { it != 0.0 } ?: 37.9838,
                    (state.userLongitude ?: 0.0).takeIf { it != 0.0 } ?: 23.7275,
                    10.0,
                    AppStrings.tr(lang, "Offline Area", "Περιοχή εκτός δικτύου")
                )
            }
        )
    }
}

@Composable
private fun OnboardingTrackCard(
    title: String,
    badge: String,
    description: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    tag: String
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pulseSurfaceCard(accentBorder = accent.copy(alpha = 0.55f))
            .clickable { onClick() }
            .padding(16.dp)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                Text(title, color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Surface(
                color = accent.copy(alpha = 0.16f),
                shape = tokens.pillShape,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
            ) {
                Text(
                    text = badge,
                    color = accent,
                    fontFamily = tokens.labelFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Text(description, color = p.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
fun HardwareSummaryCard(
    lang: String = "en",
    hw: HardwareCapabilityReport,
    onOpenBatterySettings: () -> Unit
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    var showHardwareDetails by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pulseSurfaceCard()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Memory, contentDescription = null, tint = tokens.accentSecondary, modifier = Modifier.size(18.dp))
                Column {
                    Text(
                        text = hw.resolvedMarketingName,
                        color = p.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    if (showHardwareDetails) {
                        Text(
                            text = AppStrings.tr(lang, "${hw.resolvedSocFamily} • ${hw.resolvedRegion} • codename: ${hw.deviceCodename.ifBlank { hw.model }}", "${hw.resolvedSocFamily} • ${hw.resolvedRegion} • κωδική ονομασία: ${hw.deviceCodename.ifBlank { hw.model }}"),
                            color = p.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
            TextButton(onClick = { showHardwareDetails = !showHardwareDetails }) {
                Text(
                    text = if (showHardwareDetails) AppStrings.tr(lang, "Hide", "Απόκρυψη") else AppStrings.tr(lang, "Details", "Λεπτομέρειες"),
                    color = tokens.accentPrimary,
                    fontSize = 11.sp
                )
            }
        }
        Text(
            text = AppStrings.tr(lang, "Radios: ${hw.activeHardwareSummary}", "Ραδιόφωνα: ${hw.activeHardwareSummary}"),
            color = tokens.statusOnline,
            fontFamily = tokens.labelFontFamily,
            fontSize = 11.sp
        )
        Text(
            text = if (hw.batteryBypassGuide.isIgnoringBatteryOptimizations) {
                AppStrings.tr(lang, "OEM Background Policy: ${hw.batteryBypassGuide.backgroundKillerName} (Unrestricted / Bypass Active)", "Πολιτική παρασκηνίου κατασκευαστή: ${hw.batteryBypassGuide.backgroundKillerName} (Χωρίς περιορισμούς / παράκαμψη ενεργή)")
            } else {
                AppStrings.tr(lang, "OEM Background Policy: ${hw.batteryBypassGuide.backgroundKillerName} (${com.kostadinosk.pulsemesh.util.AppStrings.status(lang, hw.batteryBypassGuide.severityLabel)})", "Πολιτική παρασκηνίου κατασκευαστή: ${hw.batteryBypassGuide.backgroundKillerName} (${com.kostadinosk.pulsemesh.util.AppStrings.status(lang, hw.batteryBypassGuide.severityLabel)})")
            },
            color = if (hw.batteryBypassGuide.isIgnoringBatteryOptimizations) tokens.statusOnline else tokens.statusWarning,
            fontSize = 11.sp
        )
        OutlinedButton(
            onClick = onOpenBatterySettings,
            shape = tokens.buttonShape,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("open_battery_bypass_settings_btn")
        ) {
            Text(
                text = if (hw.batteryBypassGuide.isIgnoringBatteryOptimizations) {
                    AppStrings.tr(lang, "Manage ${hw.batteryBypassGuide.oemName} Battery & Autostart Settings", "Ρυθμίσεις μπαταρίας και αυτόματης εκκίνησης ${hw.batteryBypassGuide.oemName}")
                } else {
                    AppStrings.tr(lang, "Open ${hw.batteryBypassGuide.oemName} Battery Bypass Settings", "Άνοιγμα ρυθμίσεων παράκαμψης μπαταρίας ${hw.batteryBypassGuide.oemName}")
                },
                fontSize = 11.sp
            )
        }
    }
}

@Preview(name = "Onboarding Track Chooser", showBackground = true)
@Composable
fun PreviewOnboardingChooser() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        PulseOnboardingScreen(
            state = MeshUiState(operatorCallsign = "Ranger-01"),
            onUpdateCallsign = {},
            onReserveUsername = { _, _ -> },
            onRequestPermissions = {},
            onDownloadMapRegion = { _, _, _, _ -> },
            onSaveIceInfo = {},
            onOpenQrScanner = {},
            onFinish = {}
        )
    }
}
