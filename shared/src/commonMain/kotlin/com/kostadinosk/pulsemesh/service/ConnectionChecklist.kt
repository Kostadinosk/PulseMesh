// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

/**
 * Turns the raw [ConnectionDoctorSnapshot] into plain-language checks with a fix hint,
 * so a non-technical user sees green, amber or red steps instead of a log.
 */
object ConnectionChecklist {
    enum class Status { OK, WARN, FAIL }

    data class Step(val label: String, val status: Status, val hint: String)

    fun build(s: ConnectionDoctorSnapshot, lang: String = "en"): List<Step> {
        fun t(en: String, el: String) = if (lang.equals("el", ignoreCase = true)) el else en
        val steps = ArrayList<Step>()
        steps += Step(
            t("Bluetooth is on", "Το Bluetooth είναι ανοιχτό"),
            if (s.bleEnabled) Status.OK else Status.FAIL,
            if (s.bleEnabled) "" else t("Turn Bluetooth on in your phone's quick settings.", "Ανοίξτε το Bluetooth από τις γρήγορες ρυθμίσεις του τηλεφώνου.")
        )
        steps += Step(
            t("Permissions allowed", "Οι άδειες έχουν δοθεί"),
            if (s.blePermissionsOk) Status.OK else Status.FAIL,
            if (s.blePermissionsOk) "" else t("Open Android Settings, Apps, PulseMesh, Permissions. Allow Nearby devices and Location.", "Ανοίξτε Ρυθμίσεις Android, Εφαρμογές, PulseMesh, Άδειες. Επιτρέψτε Κοντινές συσκευές και Τοποθεσία.")
        )
        steps += Step(
            t("Other phones can see you", "Τα άλλα τηλέφωνα σας βλέπουν"),
            if (s.bleAdvertising) Status.OK else Status.FAIL,
            if (s.bleAdvertising) "" else t("Not broadcasting (${s.lastAdvertiseFailureLabel}). Turn Bluetooth off and on, then reopen the app.", "Δεν γίνεται εκπομπή (${s.lastAdvertiseFailureLabel}). Κλείστε και ανοίξτε το Bluetooth και ανοίξτε ξανά την εφαρμογή.")
        )
        steps += Step(
            t("Looking for phones", "Αναζήτηση τηλεφώνων"),
            if (s.bleScanning) Status.OK else Status.WARN,
            if (s.bleScanning) "" else t("Scanning is paused to save battery. It restarts in a few seconds.", "Η σάρωση έχει παύσει για εξοικονόμηση μπαταρίας. Ξεκινά ξανά σε λίγα δευτερόλεπτα.")
        )
        steps += Step(
            t("A phone is nearby", "Υπάρχει τηλέφωνο κοντά"),
            if (s.scanResultsTotal60s > 0) Status.OK else Status.WARN,
            if (s.scanResultsTotal60s > 0) "" else t("No PulseMesh phone seen in the last minute. Open PulseMesh on the other phone and move within a few metres.", "Δεν φάνηκε τηλέφωνο με PulseMesh το τελευταίο λεπτό. Ανοίξτε το PulseMesh στο άλλο τηλέφωνο και πλησιάστε σε λίγα μέτρα.")
        )
        val linked = s.connectedGattLinks + s.connectedL2capLinks > 0
        steps += Step(
            t("Connected", "Συνδεδεμένο"),
            if (linked) Status.OK else Status.WARN,
            if (linked) "" else t("Not connected yet. Keep both phones close with the app open.", "Δεν έχει γίνει σύνδεση ακόμη. Κρατήστε τα δύο τηλέφωνα κοντά με την εφαρμογή ανοιχτή.")
        )
        if (linked) {
            steps += Step(
                t("Fast link for calls", "Γρήγορη σύνδεση για κλήσεις"),
                if (s.connectedL2capLinks > 0) Status.OK else Status.WARN,
                if (s.connectedL2capLinks > 0) "" else t("Using the slower link, so voice calls may be choppy.", "Χρησιμοποιείται η πιο αργή σύνδεση, οπότε οι κλήσεις μπορεί να κόβονται.")
            )
        }
        if (s.activeHandshakes == 0 && s.blacklistedMacs > 0) {
            steps += Step(
                t("Some phones are blocked", "Ορισμένα τηλέφωνα είναι αποκλεισμένα"),
                Status.WARN,
                t("${s.blacklistedMacs} phone(s) failed security checks and are blocked for a few minutes.", "${s.blacklistedMacs} τηλέφωνο(α) απέτυχαν στους ελέγχους ασφαλείας και αποκλείονται για λίγα λεπτά.")
            )
        }
        steps += when (s.activeWifiLink) {
            "AWARE" -> Step(t("Calls use Wi-Fi Aware", "Οι κλήσεις χρησιμοποιούν Wi-Fi Aware"), Status.OK, "")
            "WIFI" -> Step(t("Calls use Wi-Fi Direct or hotspot", "Οι κλήσεις χρησιμοποιούν Wi-Fi Direct ή hotspot"), Status.OK, "")
            else -> Step(
                t("Wi-Fi link for calls", "Σύνδεση Wi-Fi για κλήσεις"),
                Status.WARN,
                t("No Wi-Fi link yet, so calls use Bluetooth only. A call tries Wi-Fi Aware first, then Wi-Fi Direct.", "Δεν υπάρχει ακόμη σύνδεση Wi-Fi, οπότε οι κλήσεις χρησιμοποιούν μόνο Bluetooth. Μια κλήση δοκιμάζει πρώτα Wi-Fi Aware και μετά Wi-Fi Direct.")
            )
        }
        steps += Step(
            "Wi-Fi Aware",
            if (s.wifiAwareAvailable) Status.OK else Status.WARN,
            if (s.wifiAwareAvailable) "" else t("Not available on this phone. This is normal; Wi-Fi Direct and hotspot are used instead.", "Δεν υπάρχει σε αυτό το τηλέφωνο. Είναι φυσιολογικό, χρησιμοποιούνται Wi-Fi Direct και hotspot.")
        )
        return steps
    }
}
