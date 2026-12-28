// Copyright (c) 2026 Konstantinos Kourtis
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
