// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kostadinosk.pulsemesh.util.DevicePreferences

/**
 * 100% FOSS Android UnifiedPush BroadcastReceiver (zero FCM / zero Google Play Services).
 *
 * Receives distributor registration endpoints (`NEW_ENDPOINT`), wakeup pings (`MESSAGE`),
 * and unregistration events (`UNREGISTERED` / `REGISTRATION_FAILED`) from any user-installed
 * UnifiedPush distributor (e.g. ntfy, NextPush, Sunup).
 */
class UnifiedPushReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
        const val ACTION_REGISTRATION_FAILED = "org.unifiedpush.android.connector.REGISTRATION_FAILED"
        const val ACTION_UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
        const val ACTION_MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
        const val ACTION_REGISTER_DISTRIBUTOR = "org.unifiedpush.android.distributor.REGISTER"

        const val EXTRA_ENDPOINT = "endpoint"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_BYTES_MESSAGE = "bytesMessage"
        const val EXTRA_APPLICATION = "application"

        @Volatile
        var onWakeupPingReceived: (() -> Unit)? = null

        @Volatile
        var onEndpointChanged: ((String) -> Unit)? = null

        fun requestRegistration(context: Context, distributorPackage: String, instanceToken: String = "pulsemesh-default") {
            val intent = Intent(ACTION_REGISTER_DISTRIBUTOR).apply {
                setPackage(distributorPackage)
                putExtra(EXTRA_APPLICATION, context.packageName)
                putExtra(EXTRA_TOKEN, instanceToken)
            }
            runCatching { context.sendBroadcast(intent) }
        }
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val prefs = DevicePreferences(context)
        when (intent.action) {
            ACTION_NEW_ENDPOINT -> {
                val endpoint = intent.getStringExtra(EXTRA_ENDPOINT)?.trim().orEmpty()
                if (endpoint.startsWith("https://")) {
                    prefs.unifiedPushEndpoint = endpoint
                    onEndpointChanged?.invoke(endpoint)
                }
            }
            ACTION_UNREGISTERED, ACTION_REGISTRATION_FAILED -> {
                prefs.unifiedPushEndpoint = ""
                onEndpointChanged?.invoke("")
            }
            ACTION_MESSAGE -> {
                // Blind wakeup signal: triggers authenticated inbox fetch from active relay.
                onWakeupPingReceived?.invoke()
            }
        }
    }
}
