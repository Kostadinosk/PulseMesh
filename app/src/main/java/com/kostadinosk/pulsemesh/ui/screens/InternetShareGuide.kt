// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.util.AppStrings
import kotlinx.coroutines.delay

/** True when the active network can reach the internet and is not a PulseMesh-only link. */
internal fun deviceHasLiveInternet(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}.getOrDefault(false)

private fun launchSettings(context: Context, vararg intents: Intent) {
    for (i in intents) {
        val ok = runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (ok) return
    }
}

/**
 * Guided internet sharing. Android does not let an app switch on the hotspot or share mobile data over
 * Wi-Fi Direct, so this walks the user through the system hotspot screen and checks each step live.
 */
@Composable
fun InternetShareGuideRow(lang: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var online by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = modifier.fillMaxWidth().testTag("internet_share_guide_button")) {
        Text(AppStrings.tr(lang, "SHARE MY INTERNET (GUIDE)", "ΚΟΙΝΟΧΡΗΣΗ ΙΝΤΕΡΝΕΤ (ΟΔΗΓΟΣ)"), fontSize = 10.sp)
    }
    if (!open) return
    LaunchedEffect(Unit) {
        while (true) { online = deviceHasLiveInternet(context); delay(2000) }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(AppStrings.tr(lang, "Share your internet", "Κοινοχρησία διαδικτύου")) },
        text = {
            Column {
                Text(
                    AppStrings.tr(lang,
                        "Android does not let apps turn the hotspot on for you, so we guide you through it. Only do this with people you trust.",
                        "Το Android δεν επιτρέπει στις εφαρμογές να ανοίξουν το hotspot, οπότε σας καθοδηγούμε. Μόνο με άτομα που εμπιστεύεστε."),
                    fontSize = 12.sp
                )
                Text(
                    (if (online) "✔ " else "✘ ") + AppStrings.tr(lang,
                        "1. This phone has working internet" + if (online) "" else " (connect to mobile data or Wi-Fi first)",
                        "1. Αυτό το τηλέφωνο έχει ίντερνετ" + if (online) "" else " (συνδεθείτε πρώτα σε δεδομένα ή Wi-Fi)"),
                    fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp).testTag("share_step_online")
                )
                Text(AppStrings.tr(lang, "2. Turn on the hotspot, then set a password.", "2. Ανοίξτε το hotspot και ορίστε κωδικό."),
                    fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Button(
                    onClick = {
                        launchSettings(context,
                            Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings"),
                            Intent(Settings.ACTION_WIRELESS_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                    },
                    modifier = Modifier.padding(top = 4.dp).testTag("share_open_hotspot_settings")
                ) { Text(AppStrings.tr(lang, "Open hotspot settings", "Άνοιγμα ρυθμίσεων hotspot"), fontSize = 11.sp) }
                Text(AppStrings.tr(lang, "3. On the other phone: open Wi-Fi settings and join it.", "3. Στο άλλο τηλέφωνο: ανοίξτε τις ρυθμίσεις Wi-Fi και συνδεθείτε."),
                    fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                Row(modifier = Modifier.padding(top = 4.dp)) {
                    OutlinedButton(
                        onClick = { launchSettings(context, Intent(Settings.ACTION_WIFI_SETTINGS)) },
                        modifier = Modifier.testTag("share_open_wifi_settings")
                    ) { Text(AppStrings.tr(lang, "Open Wi-Fi settings", "Ρυθμίσεις Wi-Fi"), fontSize = 11.sp) }
                }
                Text(AppStrings.tr(lang,
                    "Tip: hotspot data counts against your plan. Turn the hotspot off when you are done.",
                    "Συμβουλή: τα δεδομένα hotspot χρεώνονται στο πακέτο σας. Κλείστε το όταν τελειώσετε."),
                    fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(AppStrings.tr(lang, "Done", "Τέλος")) } }
    )
}
