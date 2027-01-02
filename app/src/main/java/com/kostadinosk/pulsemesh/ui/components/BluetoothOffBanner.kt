// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.util.AppStrings

/** Whether Bluetooth is off, and the system question that turns it on. */
class BluetoothSwitch(val isOff: Boolean, val turnOn: () -> Unit)

@Composable
fun rememberBluetoothSwitch(): BluetoothSwitch {
    val context = LocalContext.current
    val adapter = remember {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }
    if (adapter == null) return remember { BluetoothSwitch(false) {} } // no Bluetooth hardware: nothing to switch on

    var isOn by remember { mutableStateOf(runCatching { adapter.isEnabled }.getOrDefault(true)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val state = intent?.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                isOn = state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_TURNING_ON
            }
        }
        context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        isOn = runCatching { adapter.isEnabled }.getOrDefault(true)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isOn = runCatching { adapter.isEnabled }.getOrDefault(isOn)
    }
    return BluetoothSwitch(!isOn) { runCatching { enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } }
}

/**
 * Shown while Bluetooth is off on every tab but the chat list, whose [ReachRow] says it. Finding nearby phones, calls,
 * off-grid mode and the Wi-Fi Direct invite all start from Bluetooth, and without this banner they just look broken.
 */
@Composable
fun BluetoothOffBanner(bluetooth: BluetoothSwitch, lang: String, modifier: Modifier = Modifier) {
    if (!bluetooth.isOff) return

    val look = chatLook()
    val turnOn = @Composable { LinkButton(AppStrings.tr(lang, "Turn on", "Άνοιγμα"), bluetooth.turnOn, Modifier.testTag("bluetooth_turn_on")) }
    // With large text the button goes under the words.
    val isLarge = LocalDensity.current.fontScale > 1.3f
    ChatTypography {
        Column(modifier.padding(horizontal = PanelMargin, vertical = 6.dp).fillMaxWidth().raised(look, look.rowShape).testTag("bluetooth_off_banner")) {
            SheetRow(
                Icons.Outlined.BluetoothDisabled, AppStrings.tr(lang, "Bluetooth is off", "Το Bluetooth είναι κλειστό"),
                note = AppStrings.tr(lang, "Needed for calls and phones near you", "Χρειάζεται για κλήσεις και κοντινά κινητά"), tint = look.amber
            ) { if (!isLarge) turnOn() }
            if (isLarge) turnOn()
        }
    }
}

@Preview(name = "Bluetooth off")
@Composable
private fun PreviewBluetoothOff() = PulseMeshTheme { BluetoothOffBanner(BluetoothSwitch(true) {}, "en") }
