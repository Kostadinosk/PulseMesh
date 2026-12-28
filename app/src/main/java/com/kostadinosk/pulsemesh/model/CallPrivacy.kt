// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.model

import com.kostadinosk.pulsemesh.util.AppStrings

enum class CallKind {
    /** With one contact, phone to phone: sealed frames. */
    CONTACT,

    /** With one contact who uses the web app: WebRTC. */
    WEB,

    /** For everyone near. Not encrypted. */
    OPEN_GROUP
}

/** Who can listen, as the screens say it. */
enum class CallPrivacy { NONE, SETTING_UP, ENCRYPTED, OPEN_NEARBY, OPEN_ONLINE }

/** Says "encrypted" only once the keys of this call exist, or WebRTC is connected with the contact. */
fun callPrivacyOf(kind: CallKind?, hasKeys: Boolean, webConnected: Boolean, internetOn: Boolean): CallPrivacy = when (kind) {
    null -> CallPrivacy.NONE
    CallKind.CONTACT -> if (hasKeys) CallPrivacy.ENCRYPTED else CallPrivacy.SETTING_UP
    CallKind.WEB -> if (webConnected) CallPrivacy.ENCRYPTED else CallPrivacy.SETTING_UP
    CallKind.OPEN_GROUP -> openVoicePrivacy(internetOn)
}

/** Group calls and the walkie-talkie. With the internet on they also go to the online channel. */
fun openVoicePrivacy(internetOn: Boolean): CallPrivacy = if (internetOn) CallPrivacy.OPEN_ONLINE else CallPrivacy.OPEN_NEARBY

object CallTexts {
    private fun tr(lang: String, en: String, el: String) = AppStrings.tr(lang, en, el)

    fun oldPhone(lang: String, name: String) = tr(
        lang, "$name needs PulseMesh 2.5.0 or newer for encrypted calls. No sound was sent.",
        "Για κρυπτογραφημένες κλήσεις ο χρήστης $name χρειάζεται PulseMesh 2.5.0 ή νεότερο. Δεν στάλθηκε ήχος."
    )

    fun guest(lang: String) = tr(
        lang, "Private calls are not available on the hotspot page. Use the walkie-talkie or the app.",
        "Οι ιδιωτικές κλήσεις δεν είναι διαθέσιμες στη σελίδα hotspot. Χρησιμοποιήστε τον ασύρματο ή την εφαρμογή."
    )

    fun noKey(lang: String, name: String) = tr(
        lang, "No security key for $name yet. Stay in range for a moment and try again, or scan their QR code.",
        "Δεν υπάρχει ακόμη κλειδί ασφαλείας για: $name. Μείνετε για λίγο εντός εμβέλειας και δοκιμάστε ξανά ή σαρώστε τον κωδικό QR."
    )

    fun keyChanged(lang: String, name: String) = tr(
        lang, "The security key of $name changed. Check it in the chat before you call.",
        "Το κλειδί ασφαλείας άλλαξε για: $name. Ελέγξτε το στη συνομιλία πριν καλέσετε."
    )

    fun notConnected(lang: String) = tr(
        lang, "Could not make an encrypted connection. No sound was sent.",
        "Δεν έγινε κρυπτογραφημένη σύνδεση. Δεν στάλθηκε ήχος."
    )

    fun noSound(lang: String) = tr(
        lang, "No sound got through, so the call was ended. Move closer, or use the same channel key online.",
        "Ο ήχος δεν περνούσε και η κλήση τερματίστηκε. Πλησιάστε ή χρησιμοποιήστε το ίδιο κλειδί καναλιού στο διαδίκτυο."
    )

    fun endCallFirst(lang: String) = tr(
        lang, "End the call to use the walkie-talkie.", "Τερματίστε την κλήση για να χρησιμοποιήσετε τον ασύρματο."
    )

    fun of(privacy: CallPrivacy, lang: String): String = when (privacy) {
        CallPrivacy.NONE -> ""
        CallPrivacy.ENCRYPTED -> tr(lang, "Encrypted", "Κρυπτογραφημένη")
        CallPrivacy.SETTING_UP -> tr(lang, "Setting up encryption...", "Ρύθμιση κρυπτογράφησης...")
        CallPrivacy.OPEN_NEARBY -> tr(
            lang, "Not encrypted. Anyone nearby can listen.", "Χωρίς κρυπτογράφηση. Όποιος είναι κοντά μπορεί να ακούσει."
        )
        CallPrivacy.OPEN_ONLINE -> tr(
            lang, "Not encrypted. Anyone nearby, or online with this channel's key, can listen.",
            "Χωρίς κρυπτογράφηση. Μπορεί να ακούσει όποιος είναι κοντά ή έχει το κλειδί του καναλιού στο διαδίκτυο."
        )
    }
}
