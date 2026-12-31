// Copyright (c) 2026 Konstantinos Kourtis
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

    Surface(color = Color(0xFFFF9A00), modifier = modifier.fillMaxWidth().testTag("bluetooth_off_banner")) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = AppStrings.tr(
                    lang,
                    "Bluetooth is off. Nearby phones, calls and Wi-Fi invites need it.",
                    "Το Bluetooth είναι κλειστό. Χρειάζεται για κοντινές συσκευές, κλήσεις και προσκλήσεις Wi-Fi."
                ),
                color = Color.Black,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = bluetooth.turnOn,
                colors = ButtonDefaults.buttonColors(containerColor = Color.Black, contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(30.dp).padding(start = 8.dp).testTag("bluetooth_turn_on")
            ) {
                Text(AppStrings.tr(lang, "Turn on", "Άνοιγμα"), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
