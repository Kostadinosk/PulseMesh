// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import java.util.Locale

/**
 * Bilingual UI localization helper for English (`en`) and Greek (`el`).
 * Resolves standard Android `strings.xml` / `values-el/strings.xml` resources at runtime
 * via a locale-overridden configuration context without restarting the Activity.
 */
object AppStrings {
    fun tr(lang: String, en: String, el: String): String =
        if (lang.equals("el", ignoreCase = true)) el else en

    fun resolve(
        context: Context,
        lang: String,
        @StringRes resId: Int,
        vararg formatArgs: Any
    ): String {
        val targetLang = if (lang.equals("el", ignoreCase = true)) "el" else "en"
        val localizedContext = runCatching {
            val cfg = Configuration(context.resources.configuration)
            cfg.setLocale(Locale(targetLang))
            context.createConfigurationContext(cfg)
        }.getOrDefault(context)
        return runCatching {
            if (formatArgs.isEmpty()) localizedContext.getString(resId)
            else localizedContext.getString(resId, *formatArgs)
        }.getOrElse {
            runCatching {
                if (formatArgs.isEmpty()) context.getString(resId)
                else context.getString(resId, *formatArgs)
            }.getOrDefault("")
        }
    }

    /** Greek for enum labels that live in the model layer (theme, battery, lock and location options). */
    fun option(lang: String, english: String): String = tr(lang, english, optionsEl[english] ?: english)

    private val optionsEl = mapOf(
        "Off" to "Κλειστό",
        "Immediate" to "Άμεσα",
        "1 Minute" to "1 λεπτό",
        "5 Minutes" to "5 λεπτά",
        "System" to "Σύστημα",
        "Dark" to "Σκούρο",
        "Light" to "Φωτεινό",
        "OFF" to "ΚΛΕΙΣΤΟ",
        "COARSE" to "ΚΑΤΑ ΠΡΟΣΕΓΓΙΣΗ",
        "EXACT" to "ΑΚΡΙΒΗΣ",
        "Expedition" to "Εκστρατεία",
        "Balanced" to "Ισορροπημένο",
        "Turbo" to "Turbo",
        "Maximum battery endurance: 4s/26s duty-cycled BLE, on-demand Wi-Fi multicast, no sustained WakeLock" to "Μέγιστη αυτονομία: BLE σε κύκλους 4s/26s, Wi-Fi multicast κατ' απαίτηση, χωρίς μόνιμο WakeLock",
        "Recommended default: 6s/12s duty-cycled BLE, Wi-Fi-only multicast, 15s burst WakeLocks" to "Προτεινόμενη προεπιλογή: BLE σε κύκλους 6s/12s, multicast μόνο σε Wi-Fi, σύντομα WakeLock 15s",
        "Lowest latency continuous scan and active multicast lock while screen off or plugged in" to "Συνεχής σάρωση με τη μικρότερη καθυστέρηση και ενεργό multicast lock με σβηστή οθόνη ή σε φόρτιση",
        "Translucent layered glass, specular rims & adaptive tint" to "Διάφανο γυαλί σε στρώσεις, λαμπερά περιγράμματα και προσαρμοστική απόχρωση",
        "Modern Material 3 Expressive tactical" to "Σύγχρονο τακτικό Material 3 Expressive",
        "Minimal everyday messaging clarity" to "Λιτή καθαρότητα για καθημερινά μηνύματα",
        "High-density tactical console & telemetry" to "Πυκνή τακτική κονσόλα και τηλεμετρία",
        "Luminous crystal glass & aqua highlights" to "Φωτεινό κρυστάλλινο γυαλί με γαλαζοπράσινες λάμψεις"
    )

    /**
     * Greek for fixed status lines that stay English in state, because code compares them or they are defaults.
     * Lines with values in them are translated where they are built. Unknown text is shown as it is.
     */
    fun status(lang: String, english: String): String = tr(lang, english, statusEl[english] ?: english)

    private val statusEl = mapOf(
        "HOTSPOT: OFF" to "HOTSPOT: ΚΛΕΙΣΤΟ",
        "HOTSPOT: LINKED" to "HOTSPOT: ΣΥΝΔΕΘΗΚΕ",
        "HOTSPOT: STARTING..." to "HOTSPOT: ΕΚΚΙΝΗΣΗ...",
        "HOTSPOT: SCANNING PEERS..." to "HOTSPOT: ΑΝΑΖΗΤΗΣΗ ΣΥΣΚΕΥΩΝ...",
        "HOTSPOT: HEALING..." to "HOTSPOT: ΕΠΙΔΙΟΡΘΩΣΗ...",
        "OFF" to "ΚΛΕΙΣΤΟ",
        "Contact" to "Επαφή",
        "Unknown BLE Device" to "Άγνωστη συσκευή BLE",
        "Unknown contact" to "Άγνωστη επαφή",
        "LINKED" to "ΣΥΝΔΕΘΗΚΕ",
        "STARTING..." to "ΕΚΚΙΝΗΣΗ...",
        "SCANNING PEERS..." to "ΑΝΑΖΗΤΗΣΗ ΣΥΣΚΕΥΩΝ...",
        "HEALING..." to "ΕΠΙΔΙΟΡΘΩΣΗ...",
        "Swarm Hotspot Ready (UDP 45888 / TCP 45889 / NSD)" to "Το Swarm Hotspot είναι έτοιμο (UDP 45888 / TCP 45889 / NSD)",
        "Local Hotspot Idle" to "Το τοπικό Hotspot είναι ανενεργό",
        "GPS Not Locked Yet — Tap 'Request GPS' or Set Location Pin" to "Το GPS δεν έχει κλειδώσει ακόμα: πατήστε «Request GPS» ή βάλτε πινέζα",
        "IDLE — Tap 'Start Live TX Beacon' to test radio PHY" to "ΑΝΕΝΕΡΓΟ: πατήστε «Start Live TX Beacon» για δοκιμή του ραδιοφώνου",
        "Idle (USB-OTG / BLE)" to "Ανενεργό (USB-OTG / BLE)",
        "Download Cancelled" to "Η λήψη ακυρώθηκε",
        "STANDBY • READY TO TRANSMIT" to "ΑΝΑΜΟΝΗ • ΕΤΟΙΜΟ ΓΙΑ ΜΕΤΑΔΟΣΗ",
        "Ready — Tap 'Run Mesh Link Sweep' to probe peer RTT, SNR & DTN status." to "Έτοιμο: πατήστε «Run Mesh Link Sweep» για έλεγχο RTT, SNR και DTN των κόμβων.",
        "Ready to beam cached map tiles over local mesh" to "Έτοιμο για αποστολή αποθηκευμένων πλακιδίων χάρτη μέσω mesh",
        "Smart Link-Cost Router Active (Wi-Fi/NAN < L2CAP < GATT < Relay)" to "Ενεργή έξυπνη δρομολόγηση (Wi-Fi/NAN < L2CAP < GATT < Relay)",
        "Aggressive background kill" to "Επιθετικός τερματισμός στο παρασκήνιο",
        "Moderate background kill" to "Μέτριος τερματισμός στο παρασκήνιο",
        "Very aggressive background kill" to "Πολύ επιθετικός τερματισμός στο παρασκήνιο",
        "Standard" to "Κανονική"
    )

    fun weatherTrendLabel(lang: String, rawLabel: String): String {
        if (!lang.equals("el", ignoreCase = true)) return rawLabel
        return when (rawLabel.uppercase()) {
            "STORM WARNING" -> "ΠΡΟΕΙΔΟΠΟΙΗΣΗ ΚΑΤΑΙΓΙΔΑΣ"
            "FALLING" -> "ΠΤΩΣΗ"
            "RISING" -> "ΑΝΟΔΟΣ"
            "STABLE" -> "ΣΤΑΘΕΡΟΣ"
            "UNAVAILABLE" -> "ΜΗ ΔΙΑΘΕΣΙΜΟ"
            else -> rawLabel
        }
    }
}

/** [AppStrings.tr] for services, which have no screen state: the app's saved language switch. */
internal fun Context.say(en: String, el: String): String = AppStrings.tr(DevicePreferences(this).appLanguage, en, el)
