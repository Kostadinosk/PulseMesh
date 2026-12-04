// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

/**
 * Turns the raw [ConnectionDoctorSnapshot] into plain-language checks with a fix hint,
 * so a non-technical user sees green, amber or red steps instead of a log.
 */
object ConnectionChecklist {
    enum class Status { OK, WARN, FAIL }

    data class Step(val label: String, val status: Status, val hint: String)

    fun build(s: ConnectionDoctorSnapshot): List<Step> {
        val steps = ArrayList<Step>()
        steps += Step(
            "Bluetooth is on",
            if (s.bleEnabled) Status.OK else Status.FAIL,
            if (s.bleEnabled) "" else "Turn Bluetooth on in your phone's quick settings."
        )
        steps += Step(
            "Permissions allowed",
            if (s.blePermissionsOk) Status.OK else Status.FAIL,
            if (s.blePermissionsOk) "" else "Open Android Settings, Apps, PulseMesh, Permissions. Allow Nearby devices and Location."
        )
        steps += Step(
            "Other phones can see you",
            if (s.bleAdvertising) Status.OK else Status.FAIL,
            if (s.bleAdvertising) "" else "Not broadcasting (${s.lastAdvertiseFailureLabel}). Turn Bluetooth off and on, then reopen the app."
        )
        steps += Step(
            "Looking for phones",
            if (s.bleScanning) Status.OK else Status.WARN,
            if (s.bleScanning) "" else "Scanning is paused to save battery. It restarts in a few seconds."
        )
        steps += Step(
            "A phone is nearby",
            if (s.scanResultsTotal60s > 0) Status.OK else Status.WARN,
            if (s.scanResultsTotal60s > 0) "" else "No PulseMesh phone seen in the last minute. Open PulseMesh on the other phone and move within a few metres."
        )
        val linked = s.connectedGattLinks + s.connectedL2capLinks > 0
        steps += Step(
            "Connected",
            if (linked) Status.OK else Status.WARN,
            if (linked) "" else "Not connected yet. Keep both phones close with the app open."
        )
        if (linked) {
            steps += Step(
                "Fast link for calls",
                if (s.connectedL2capLinks > 0) Status.OK else Status.WARN,
                if (s.connectedL2capLinks > 0) "" else "Using the slower link, so voice calls may be choppy."
            )
        }
        if (s.activeHandshakes == 0 && s.blacklistedMacs > 0) {
            steps += Step(
                "Some phones are blocked",
                Status.WARN,
                "${s.blacklistedMacs} phone(s) failed security checks and are blocked for a few minutes."
            )
        }
        steps += when (s.activeWifiLink) {
            "AWARE" -> Step("Calls use Wi-Fi Aware", Status.OK, "")
            "WIFI" -> Step("Calls use Wi-Fi Direct or hotspot", Status.OK, "")
            else -> Step(
                "Wi-Fi link for calls",
                Status.WARN,
                "No Wi-Fi link yet, so calls use Bluetooth only. A call tries Wi-Fi Aware first, then Wi-Fi Direct."
            )
        }
        steps += Step(
            "Wi-Fi Aware",
            if (s.wifiAwareAvailable) Status.OK else Status.WARN,
            if (s.wifiAwareAvailable) "" else "Not available on this phone. This is normal; Wi-Fi Direct and hotspot are used instead."
        )
        return steps
    }
}
