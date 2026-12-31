// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import com.kostadinosk.pulsemesh.ui.screens.map.hasPosition
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.AppStrings
import java.util.Locale

/**
 * Asks before the exact position goes into this chat, as a normal message: encrypted like the others there.
 * It is a choice for one message, so it does not depend on the location sharing setting.
 */
@Composable
internal fun SharePositionDialog(
    language: String, latitude: Double?, longitude: Double?,
    /** False when the position is the last known one. */
    isFresh: Boolean,
    /** Everyone nearby can read this chat. */
    isPublic: Boolean,
    onSend: (String) -> Unit, onDismiss: () -> Unit
) {
    fun tr(en: String, el: String) = AppStrings.tr(language, en, el)
    val place = if (!hasPosition(latitude, longitude)) null else String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (place == null) tr("Your location is not known yet", "Η θέση σας δεν είναι γνωστή ακόμα")
                else tr("Send your exact location?", "Αποστολή της ακριβούς θέσης σας;")
            )
        },
        text = {
            Text(
                if (place == null) tr(
                    "Turn on location on this phone and open the map once. Then try again.",
                    "Ενεργοποιήστε την τοποθεσία στο κινητό και ανοίξτε μία φορά τον χάρτη. Μετά δοκιμάστε ξανά."
                ) else listOfNotNull(
                    place,
                    if (isFresh) null else tr("This is the last known position. It may be old.", "Αυτή είναι η τελευταία γνωστή θέση. Μπορεί να είναι παλιά."),
                    if (isPublic) tr("Everyone nearby can read this chat.", "Όλοι όσοι είναι κοντά μπορούν να διαβάσουν αυτή τη συνομιλία.")
                    else tr("It goes only into this chat, as a message.", "Στέλνεται μόνο σε αυτή τη συνομιλία, ως μήνυμα.")
                ).joinToString("\n\n")
            )
        },
        confirmButton = {
            if (place != null) TextButton(
                onClick = { onSend(tr("My location: $place", "Η θέση μου: $place")) }, modifier = Modifier.testTag("share_position_send")
            ) { Text(tr("Send", "Αποστολή")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (place == null) tr("Close", "Κλείσιμο") else tr("Cancel", "Άκυρο")) }
        }
    )
}

@Preview(name = "Send my location")
@Composable
private fun PreviewSharePosition() = PulseMeshTheme { SharePositionDialog("en", 37.98381, 23.72754, false, false, {}, {}) }
