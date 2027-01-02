// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.mesh.UsernameRules
import com.kostadinosk.pulsemesh.ui.components.BigButton
import com.kostadinosk.pulsemesh.ui.components.ForgotPassphraseSheet
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.components.InteractiveMapAreaSelectorDialog
import com.kostadinosk.pulsemesh.ui.components.LinkButton
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.components.RoundButton
import com.kostadinosk.pulsemesh.ui.components.SegmentedControl
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.components.LookField
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.util.HardwareCapabilityDetector
import com.kostadinosk.pulsemesh.util.HardwareCapabilityReport
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

private enum class Page { LANGUAGE, WELCOME, NAME, PERMISSIONS, MAP, CARD, READY }

private val FastPages = listOf(Page.NAME, Page.PERMISSIONS, Page.READY)
private val FullPages = listOf(Page.NAME, Page.PERMISSIONS, Page.MAP, Page.CARD, Page.READY)

/** The name of a phone where nobody chose one yet. */
private const val UNNAMED = "Operator"

/**
 * The first start: the language, a welcome page, then a name with an optional username (or the login of one), the permissions, and
 * the way to the first chat. The full setup adds an offline map and the emergency card.
 */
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
    onResetPassphrase: com.kostadinosk.pulsemesh.ui.components.ResetPassphrase? = null,
    onAuthenticateUsername: ((username: String, secret: String, isLoginMode: Boolean, onResult: (Boolean, String) -> Unit) -> Unit)? = null,
    onCheckUsername: (suspend (String) -> Boolean?)? = null,
    /** With it the setup starts by asking for the language. */
    onSelectLanguage: ((String) -> Unit)? = null
) = ChatTypography {
    val look = chatLook()
    val lang = state.appLanguage

    var isFull by rememberSaveable { mutableStateOf(false) }
    // Before the steps come the language (-1) and the welcome page (0).
    val firstStep = if (onSelectLanguage == null) 0 else -1
    var step by rememberSaveable { mutableIntStateOf(firstStep) }
    var isLogin by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable(state.operatorCallsign) { mutableStateOf(state.operatorCallsign.takeUnless { it == UNNAMED }.orEmpty()) }
    var username by rememberSaveable(state.claimedUsername) { mutableStateOf(state.claimedUsername) }
    var passphrase by remember { mutableStateOf("") }
    var authError by remember { mutableStateOf("") }
    var isForgotOpen by remember { mutableStateOf(false) }
    var card by rememberSaveable(state.iceNotes) { mutableStateOf(state.iceNotes) }
    var showMapSelector by remember { mutableStateOf(false) }

    val pages = if (isFull) FullPages else FastPages
    val page = when {
        step < 0 -> Page.LANGUAGE
        step == 0 -> Page.WELCOME
        else -> pages[step - 1]
    }
    val next: () -> Unit = { if (step < pages.size) step++ else onFinish() }
    val start = { full: Boolean, login: Boolean ->
        isFull = full
        isLogin = login
        step = 1
    }
    BackHandler(enabled = step > firstStep) { step-- }

    Box(Modifier.fillMaxSize().chatBackground(look).testTag("pulse_onboarding_screen")) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            // One page that scrolls when it has to, with its buttons at the bottom of the screen when it has not.
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .verticalScroll(remember(step) { ScrollState(0) })
                    .heightIn(min = maxHeight)
                    .padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 14.dp)
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (step > firstStep) RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, tr(lang, "Back", "Πίσω"), { step-- }, Modifier.testTag("onboarding_back_btn"))
                    Text(
                        text = if (step > 0 && androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) tr(lang, "$step of ${pages.size}", "$step από ${pages.size}")
                        else if (step > 0) tr(lang, "Step $step of ${pages.size}", "Βήμα $step από ${pages.size}")
                        else "PulseMesh v${com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME}",
                        color = look.muted, fontSize = 15.sp, maxLines = 2, modifier = Modifier.weight(1f)
                    )
                    if (page != Page.LANGUAGE) LinkButton(tr(lang, "Skip", "Παράλειψη"), onFinish, Modifier.testTag("onboarding_skip_btn"))
                }
                when (page) {
                    Page.LANGUAGE -> LanguagePage {
                        onSelectLanguage?.invoke(it)
                        step = 0
                    }
                    Page.WELCOME -> WelcomePage(lang, start)
                    Page.NAME -> {
                        val account = AccountInput(state, username.trim(), passphrase, isLogin)
                        NamePage(
                            state = state, account = account, name = name, onName = { name = it },
                            username = username,
                            onUsername = {
                                username = it.filter { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' }.take(24)
                                authError = ""
                            },
                            passphrase = passphrase,
                            onPassphrase = {
                                passphrase = it.take(128)
                                authError = ""
                            },
                            onLoginMode = {
                                isLogin = it
                                authError = ""
                            },
                            authError = authError, onCheckUsername = onCheckUsername
                        )
                        if (isLogin && onResetPassphrase != null) {
                            LinkButton(tr(lang, "Forgot passphrase?", "Ξεχάσατε τη φράση;"), { isForgotOpen = true }, Modifier.testTag("onboarding_forgot_btn"))
                            if (isForgotOpen) ForgotPassphraseSheet(
                                lang, username.trim(), isLoggedIn = false, onResetPassphrase, { isForgotOpen = false }, { isForgotOpen = false; next() }
                            )
                        }
                        BottomButtons {
                            BigButton(
                                text = when {
                                    state.isReservingUsername -> tr(lang, "Working...", "Περιμένετε...")
                                    account.needsAuth && isLogin -> tr(lang, "Log in", "Σύνδεση")
                                    account.needsAuth -> tr(lang, "Sign up", "Εγγραφή")
                                    else -> tr(lang, "Continue", "Συνέχεια")
                                },
                                onClick = {
                                    if (name.isNotBlank()) onUpdateCallsign(name.trim())
                                    when {
                                        !account.needsAuth -> next()
                                        onAuthenticateUsername == null -> {
                                            onReserveUsername(account.username, passphrase.trim())
                                            next()
                                        }
                                        else -> {
                                            authError = ""
                                            onAuthenticateUsername(account.username, passphrase.trim(), isLogin) { ok, message ->
                                                if (ok) next() else authError = message
                                            }
                                        }
                                    }
                                },
                                main = true, enabled = account.canContinue,
                                modifier = Modifier.fillMaxWidth().testTag("onboarding_next_btn")
                            )
                        }
                    }
                    Page.PERMISSIONS -> PermissionsPage(state, onRequestPermissions, next)
                    Page.MAP -> {
                        Heading(
                            tr(lang, "Take a map with you", "Πάρτε έναν χάρτη μαζί σας"),
                            tr(
                                lang, "Download your city or trail now and the map works without internet. You can also import a map file later.",
                                "Κατεβάστε τώρα την πόλη ή τη διαδρομή σας και ο χάρτης λειτουργεί χωρίς internet. Μπορείτε να εισαγάγετε αρχείο χάρτη και αργότερα."
                            )
                        )
                        BottomButtons {
                            BigButton(tr(lang, "Choose an area", "Επιλογή περιοχής"), { showMapSelector = true }, Modifier.fillMaxWidth(), main = true)
                            LinkButton(tr(lang, "Continue", "Συνέχεια"), next, Modifier.fillMaxWidth().testTag("onboarding_next_btn"))
                        }
                    }
                    Page.CARD -> {
                        Heading(
                            tr(lang, "If you need help", "Αν χρειαστείτε βοήθεια"),
                            tr(
                                lang, "Optional. This is sent only with an SOS, and anyone with PulseMesh can read it then.",
                                "Προαιρετικό. Στέλνεται μόνο μαζί με SOS, και τότε το διαβάζει όποιος έχει PulseMesh."
                            )
                        )
                        Panel {
                            LookField(
                                label = tr(lang, "Emergency card", "Κάρτα έκτακτης ανάγκης"), value = card, onValue = { card = it }, singleLine = false,
                                hint = tr(lang, "Blood type, allergies, who to call", "Ομάδα αίματος, αλλεργίες, ποιον να καλέσουν"),
                                modifier = Modifier.testTag("onboarding_card_input")
                            )
                        }
                        BottomButtons {
                            BigButton(
                                tr(lang, "Continue", "Συνέχεια"),
                                {
                                    if (card.trim() != state.iceNotes) onSaveIceInfo(card.trim())
                                    next()
                                },
                                Modifier.fillMaxWidth().testTag("onboarding_next_btn"), main = true
                            )
                        }
                    }
                    Page.READY -> {
                        Heading(
                            tr(lang, "You are ready", "Είστε έτοιμοι"),
                            tr(
                                lang, "People near you with PulseMesh appear by themselves. To add a friend, scan the code on their phone.",
                                "Όσοι έχουν PulseMesh κοντά σας εμφανίζονται μόνοι τους. Για να προσθέσετε φίλο, σαρώστε τον κωδικό στο κινητό του."
                            )
                        )
                        BottomButtons {
                            BigButton(tr(lang, "Open chats", "Άνοιγμα μηνυμάτων"), onFinish, Modifier.fillMaxWidth().testTag("onboarding_next_btn"), main = true)
                            BigButton(tr(lang, "Scan a friend's code", "Σάρωση κωδικού φίλου"), onOpenQrScanner, Modifier.fillMaxWidth().testTag("onboarding_scan_btn"), icon = Icons.Outlined.QrCodeScanner)
                        }
                    }
                }
            }
        }
    }

    if (showMapSelector) {
        val lat = state.userLatitude?.takeIf { it != 0.0 } ?: 37.9838
        val lon = state.userLongitude?.takeIf { it != 0.0 } ?: 23.7275
        InteractiveMapAreaSelectorDialog(
            lang = lang, initialLat = lat, initialLon = lon,
            onDismissRequest = { showMapSelector = false },
            onDownloadComplete = {
                showMapSelector = false
                onDownloadMapRegion(lat, lon, 10.0, tr(lang, "Offline Area", "Περιοχή εκτός δικτύου"))
            }
        )
    }
}

/** What the name page asks for: nothing more without a username, a passphrase with one. */
private class AccountInput(state: MeshUiState, val username: String, passphrase: String, val isLogin: Boolean) {
    private val isUnchanged = !isLogin && state.claimedUsername.isNotBlank() && state.hasAccountPin && passphrase.isEmpty() &&
        username.equals(state.claimedUsername, ignoreCase = true)
    val needsAuth = !isUnchanged && (isLogin || username.isNotEmpty())
    val isSecretReady = if (isLogin) {
        TacticalE2eeManager.isValidLegacyAccountSecret(passphrase) || passphrase.trim().startsWith("PMRK-", ignoreCase = true)
    } else TacticalE2eeManager.isValidVaultPassphrase(passphrase)
    val canContinue = !needsAuth || (!state.isReservingUsername && username.length >= 3 && isSecretReady)
}

@Composable
private fun Heading(title: String, text: String) {
    val look = chatLook()
    Column(Modifier.padding(top = 10.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = look.ink, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        Text(text, color = look.muted, fontSize = 16.sp, lineHeight = 23.sp)
    }
}

/** At the bottom of the screen, or under the page when it is longer. */
@Composable
private fun ColumnScope.BottomButtons(content: @Composable ColumnScope.() -> Unit) {
    Spacer(Modifier.height(20.dp))
    Spacer(Modifier.weight(1f))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/** The app icon: a pulse line between two phones. */
@Composable
private fun AppIcon() {
    val look = chatLook()
    Box(Modifier.padding(vertical = 12.dp).size(104.dp).glossy(look, RoundedCornerShape((look.radius + 6.dp).coerceAtMost(28.dp))), contentAlignment = Alignment.Center) {
        val color = look.onFill
        Canvas(Modifier.size(62.dp)) {
            val u = size.width / 62f
            fun at(x: Float, y: Float) = Offset((x - 23f) * u, (y - 23f) * u)
            val line = Path().apply {
                listOf(25f to 54f, 39f to 54f, 46f to 38f, 55f to 71f, 63f to 45f, 68f to 54f, 83f to 54f).forEachIndexed { i, (x, y) ->
                    at(x, y).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
                }
            }
            drawPath(line, color, style = Stroke(6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(color, 7f * u, at(29f, 54f))
            drawCircle(color, 7f * u, at(79f, 54f))
        }
    }
}

/** In both languages, because nobody chose one yet. The language of the phone comes first. */
@Composable
private fun ColumnScope.LanguagePage(onChoose: (String) -> Unit) {
    val isGreekPhone = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "el"
    val order = if (isGreekPhone) listOf("el", "en") else listOf("en", "el")
    fun title(lang: String) = tr(lang, "Choose your language", "Επιλέξτε γλώσσα")
    Spacer(Modifier.weight(1f))
    AppIcon()
    Heading(title(order[0]), title(order[1]))
    BottomButtons {
        order.forEachIndexed { index, lang ->
            BigButton(if (lang == "el") "Ελληνικά" else "English", { onChoose(lang) }, Modifier.fillMaxWidth().testTag("onboarding_language_$lang"), main = index == 0)
        }
    }
}

@Composable
private fun ColumnScope.WelcomePage(lang: String, start: (full: Boolean, login: Boolean) -> Unit) {
    Spacer(Modifier.weight(1f))
    AppIcon()
    Heading(
        tr(lang, "Talk without internet", "Μιλήστε χωρίς internet"),
        tr(
            lang, "PulseMesh sends messages straight from phone to phone, over Bluetooth and Wi-Fi. No account needed.",
            "Το PulseMesh στέλνει μηνύματα κατευθείαν από κινητό σε κινητό, με Bluetooth και Wi-Fi. Δεν χρειάζεται λογαριασμός."
        )
    )
    BottomButtons {
        BigButton(tr(lang, "Get started", "Ξεκινήστε"), { start(false, false) }, Modifier.fillMaxWidth().testTag("onboarding_track_fast"), main = true)
        BigButton(tr(lang, "Full setup with offline maps", "Πλήρης ρύθμιση με χάρτες"), { start(true, false) }, Modifier.fillMaxWidth().testTag("onboarding_track_custom"))
        LinkButton(tr(lang, "I already have a username", "Έχω ήδη όνομα χρήστη"), { start(false, true) }, Modifier.fillMaxWidth().testTag("onboarding_have_username_btn"))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NamePage(
    state: MeshUiState,
    account: AccountInput,
    name: String,
    onName: (String) -> Unit,
    username: String,
    onUsername: (String) -> Unit,
    passphrase: String,
    onPassphrase: (String) -> Unit,
    onLoginMode: (Boolean) -> Unit,
    authError: String,
    onCheckUsername: (suspend (String) -> Boolean?)?
) {
    val look = chatLook()
    val lang = state.appLanguage
    val isLogin = account.isLogin
    var showPassphrase by remember { mutableStateOf(false) }

    if (isLogin) Heading(
        tr(lang, "Welcome back", "Καλώς ήρθατε ξανά"),
        tr(lang, "Log in to get your ID, contacts and keys back on this phone.", "Συνδεθείτε για να επιστρέψουν η ταυτότητα, οι επαφές και τα κλειδιά σας σε αυτό το κινητό.")
    ) else Heading(
        tr(lang, "What should people call you?", "Πώς να σας λένε οι άλλοι;"),
        tr(lang, "This is the name others see next to your messages.", "Αυτό το όνομα βλέπουν οι άλλοι δίπλα στα μηνύματά σας.")
    )
    SegmentedControl(
        listOf(tr(lang, "New here", "Νέος χρήστης"), tr(lang, "Log in", "Σύνδεση")), if (isLogin) 1 else 0, { onLoginMode(it == 1) },
        Modifier.padding(bottom = 14.dp), segmentTag = { if (it == 1) "onboarding_mode_login" else "onboarding_mode_signup" }
    )
    Panel {
        if (!isLogin) {
            LookField(tr(lang, "Name", "Όνομα"), name, onName, Modifier.testTag("onboarding_callsign_input"))
            Hairline(18.dp)
        }
        LookField(
            if (isLogin) tr(lang, "Username", "Όνομα χρήστη") else tr(lang, "Username, optional", "Όνομα χρήστη, προαιρετικό"),
            username, onUsername, Modifier.testTag("onboarding_username_input"), prefix = "@"
        )
        if (account.needsAuth) {
            Hairline(18.dp)
            LookField(
                if (isLogin) tr(lang, "Passphrase or recovery key (PMRK-...)", "Φράση πρόσβασης ή κλειδί ανάκτησης (PMRK-...)")
                else tr(lang, "Passphrase, 12 characters or more", "Φράση πρόσβασης, 12 χαρακτήρες ή περισσότεροι"),
                passphrase, onPassphrase, Modifier.testTag("onboarding_username_secret_input"),
                transformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailing = {
                    IconButton(onClick = { showPassphrase = !showPassphrase }) {
                        Icon(
                            if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility, tint = look.muted,
                            contentDescription = if (showPassphrase) tr(lang, "Hide passphrase", "Απόκρυψη φράσης πρόσβασης") else tr(lang, "Show passphrase", "Εμφάνιση φράσης πρόσβασης")
                        )
                    }
                }
            )
        }
    }

    @Composable
    fun Note(text: String, color: androidx.compose.ui.graphics.Color = look.muted, modifier: Modifier = Modifier) =
        Text(text, color = color, fontSize = 14.sp, lineHeight = 20.sp, modifier = modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp))

    val typed = account.username
    val red = LocalPulseTokens.current.palette.red
    if (!isLogin && typed.isEmpty()) Note(
        tr(lang, "With a username, friends can find you from far away over the internet. You can add one later.", "Με όνομα χρήστη οι φίλοι σάς βρίσκουν από μακριά μέσω internet. Μπορείτε να το προσθέσετε αργότερα.")
    )
    if (!isLogin && onCheckUsername != null && typed.isNotEmpty() && !typed.equals(state.claimedUsername, ignoreCase = true)) {
        // null = checking or unknown, true = free, false = taken
        var isFree by remember(typed) { mutableStateOf<Boolean?>(null) }
        var isChecked by remember(typed) { mutableStateOf(false) }
        var others by remember(typed) { mutableStateOf<List<String>>(emptyList()) }
        val problem = UsernameRules.problem(typed)
        LaunchedEffect(typed) {
            if (problem != null) return@LaunchedEffect
            kotlinx.coroutines.delay(500)
            isFree = onCheckUsername(typed)
            isChecked = true
            if (isFree == false) others = UsernameRules.suggestions(typed, 5).filter { onCheckUsername(it) == true }.take(3)
        }
        val shown = "@${typed.lowercase()}"
        val (message, color) = when {
            problem != null -> tr(lang, "Use at least 3 letters or numbers.", "Χρησιμοποιήστε τουλάχιστον 3 γράμματα ή αριθμούς.") to look.muted
            !isChecked -> tr(lang, "Checking...", "Έλεγχος...") to look.muted
            isFree == true -> tr(lang, "$shown is available.", "Το $shown είναι διαθέσιμο.") to look.ink
            isFree == false -> tr(lang, "$shown is taken. Try one of these:", "Το $shown είναι πιασμένο. Δοκιμάστε:") to red
            else -> tr(lang, "Cannot check right now (offline?). You can still try to claim it.", "Δεν γίνεται έλεγχος τώρα (εκτός δικτύου;). Μπορείτε να το δοκιμάσετε.") to look.muted
        }
        Note(message, color, Modifier.testTag("onboarding_username_status"))
        if (isFree == false && others.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            others.forEach { other -> AssistChip({ onUsername(other) }, { Text("@$other", fontSize = 15.sp) }, Modifier.testTag("onboarding_username_suggestion")) }
        }
    }
    if (account.needsAuth && typed.length >= 3 && !account.isSecretReady) Note(
        if (isLogin) tr(lang, "Enter your passphrase or recovery key for @$typed.", "Γράψτε τη φράση πρόσβασης ή το κλειδί ανάκτησης για το @$typed.")
        else tr(
            lang, "The passphrase protects @$typed. Use at least 12 characters, not only digits. To go on without an account, clear the username.",
            "Η φράση πρόσβασης προστατεύει το @$typed. Τουλάχιστον 12 χαρακτήρες, όχι μόνο αριθμοί. Για συνέχεια χωρίς λογαριασμό, σβήστε το όνομα χρήστη."
        )
    )
    if (authError.isNotBlank()) Note(authError, red, Modifier.testTag("onboarding_auth_error"))
}

private fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun ColumnScope.PermissionsPage(state: MeshUiState, onRequest: () -> Unit, next: () -> Unit) {
    val context = LocalContext.current
    val lang = state.appLanguage
    val look = chatLook()
    // Android tells nobody when a permission changes, so look again whenever this screen comes back.
    var looks by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) looks++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var askedAt by rememberSaveable { mutableIntStateOf(-1) }
    val sdk = Build.VERSION.SDK_INT
    val isOn = remember(looks, state.hasRequiredPermissions) {
        buildMap {
            if (sdk >= Build.VERSION_CODES.S) {
                val radios = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT) +
                    if (sdk >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.NEARBY_WIFI_DEVICES) else emptyList()
                put("radios", radios.all(context::has))
            }
            put("location", context.has(Manifest.permission.ACCESS_FINE_LOCATION) || context.has(Manifest.permission.ACCESS_COARSE_LOCATION))
            put("microphone", context.has(Manifest.permission.RECORD_AUDIO))
            if (sdk >= Build.VERSION_CODES.TIRAMISU) put("notifications", context.has(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    Heading(
        tr(lang, "Let PulseMesh find phones near you", "Αφήστε το PulseMesh να βρει κινητά κοντά σας"),
        tr(lang, "Android will ask you about each of these.", "Το Android θα σας ρωτήσει για το καθένα.")
    )
    Panel {
        isOn["radios"]?.let {
            PermissionRow(Icons.Outlined.Bluetooth, tr(lang, "Nearby devices", "Κοντινές συσκευές"), tr(lang, "Sends messages over Bluetooth and Wi-Fi", "Στέλνει μηνύματα με Bluetooth και Wi-Fi"), it, lang)
            Hairline(59.dp)
        }
        PermissionRow(
            Icons.Outlined.Place, tr(lang, "Location", "Τοποθεσία"),
            if (sdk >= Build.VERSION_CODES.S) tr(lang, "Shows you on the map. Shared only if you choose, or with an SOS", "Σας δείχνει στον χάρτη. Κοινοποιείται μόνο αν το επιλέξετε ή με SOS")
            else tr(lang, "Android needs it to find phones over Bluetooth. Also shows you on the map", "Το Android τη χρειάζεται για να βρει κινητά με Bluetooth. Σας δείχνει και στον χάρτη"),
            isOn.getValue("location"), lang
        )
        Hairline(59.dp)
        PermissionRow(Icons.Outlined.Mic, tr(lang, "Microphone", "Μικρόφωνο"), tr(lang, "For calls and voice messages", "Για κλήσεις και φωνητικά μηνύματα"), isOn.getValue("microphone"), lang)
        isOn["notifications"]?.let {
            Hairline(59.dp)
            PermissionRow(Icons.Outlined.Notifications, tr(lang, "Notifications", "Ειδοποιήσεις"), tr(lang, "For new messages, calls and SOS", "Για νέα μηνύματα, κλήσεις και SOS"), it, lang)
        }
    }
    state.hardwareReport?.let { hw ->
        Spacer(Modifier.height(14.dp))
        HardwareSummaryCard(lang, hw) { HardwareCapabilityDetector.launchOemBatterySettings(context, hw.batteryBypassGuide) }
    }
    BottomButtons {
        if (isOn.values.all { it }) {
            BigButton(tr(lang, "Continue", "Συνέχεια"), next, Modifier.fillMaxWidth().testTag("onboarding_next_btn"), main = true)
        } else {
            // Android stops asking after two refusals. Then only its settings page can turn them on.
            if (askedAt in 0 until looks) BigButton(
                tr(lang, "Open Android settings", "Άνοιγμα ρυθμίσεων Android"),
                {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                Modifier.fillMaxWidth().testTag("onboarding_settings_btn"), main = true
            ) else BigButton(
                tr(lang, "Allow", "Επιτρέπω"),
                {
                    askedAt = looks
                    onRequest()
                },
                Modifier.fillMaxWidth().testTag("onboarding_allow_btn"), main = true
            )
            LinkButton(tr(lang, "Not now", "Όχι τώρα"), next, Modifier.fillMaxWidth().testTag("onboarding_next_btn"))
        }
    }
}

@Composable
private fun PermissionRow(icon: ImageVector, title: String, text: String, isOn: Boolean, lang: String) {
    val look = chatLook()
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            stateDescription = if (isOn) tr(lang, "Allowed", "Επιτρέπεται") else tr(lang, "Not allowed yet", "Δεν επιτρέπεται ακόμα")
        }.padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = look.accent, modifier = Modifier.size(23.dp))
        Column(Modifier.weight(1f).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = look.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(text, color = look.muted, fontSize = 14.sp, lineHeight = 19.sp)
        }
        if (isOn) Icon(Icons.Outlined.Check, contentDescription = null, tint = look.online, modifier = Modifier.size(24.dp))
    }
}

/** Whether the phone lets PulseMesh run in the background. What the phone is made of is behind "Details". */
@Composable
fun HardwareSummaryCard(lang: String = "en", hw: HardwareCapabilityReport, onOpenBatterySettings: () -> Unit) {
    val look = chatLook()
    val isFree = hw.batteryBypassGuide.isIgnoringBatteryOptimizations
    var showDetails by rememberSaveable { mutableStateOf(false) }
    Panel {
        PermissionRow(
            Icons.Outlined.BatteryStd, tr(lang, "Run in the background", "Λειτουργία στο παρασκήνιο"),
            if (isFree) tr(lang, "Messages arrive also when the app is closed", "Τα μηνύματα φτάνουν και με κλειστή την εφαρμογή")
            else tr(lang, "This phone may stop PulseMesh to save battery. Then messages arrive late", "Το κινητό ίσως σταματά το PulseMesh για εξοικονόμηση μπαταρίας. Τότε τα μηνύματα αργούν"),
            isFree, lang
        )
        if (showDetails) Text(
            text = listOf(
                hw.resolvedMarketingName, "${hw.resolvedSocFamily}, ${hw.resolvedRegion}, ${hw.deviceCodename.ifBlank { hw.model }}",
                hw.activeHardwareSummary, hw.batteryBypassGuide.backgroundKillerName
            ).filter { it.isNotBlank() }.joinToString("\n"),
            color = look.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(start = 59.dp, end = 18.dp, bottom = 4.dp)
        )
        FlowButtons(
            tr(lang, "Battery settings", "Ρυθμίσεις μπαταρίας"), onOpenBatterySettings,
            if (showDetails) tr(lang, "Hide details", "Απόκρυψη") else tr(lang, "Details", "Λεπτομέρειες")
        ) { showDetails = !showDetails }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowButtons(first: String, onFirst: () -> Unit, second: String, onSecond: () -> Unit) {
    FlowRow(Modifier.padding(start = 47.dp, end = 8.dp, bottom = 4.dp)) {
        LinkButton(first, onFirst, Modifier.testTag("open_battery_bypass_settings_btn"))
        LinkButton(second, onSecond, Modifier.testTag("onboarding_details_btn"))
    }
}

@Composable
private fun OnboardingPreview(lang: String) = PulseMeshTheme {
    PulseOnboardingScreen(MeshUiState(appLanguage = lang), {}, { _, _ -> }, {}, { _, _, _, _ -> }, {}, {}, {})
}

@Preview(name = "Welcome", showBackground = true)
@Composable
private fun PreviewWelcome() = OnboardingPreview("en")

@Preview(name = "Welcome, Greek", showBackground = true)
@Composable
private fun PreviewWelcomeGreek() = OnboardingPreview("el")

@Preview(name = "Language", showBackground = true)
@Composable
private fun PreviewLanguage() = PulseMeshTheme {
    PulseOnboardingScreen(MeshUiState(), {}, { _, _ -> }, {}, { _, _, _, _ -> }, {}, {}, {}, onSelectLanguage = {})
}
