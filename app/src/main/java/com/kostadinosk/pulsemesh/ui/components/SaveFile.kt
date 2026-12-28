// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import com.kostadinosk.pulsemesh.data.db.MediaBlobStore
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_SUGGESTED_CHARS = 100
private val MIME_TYPE = Regex("""[\w.+-]{1,60}/[\w.+-]{1,90}""")

/**
 * The bytes of a picked file. No more is read than shows that it is over the largest limit, so that the person is told
 * so, instead of the app running out of memory.
 */
internal fun readForSending(input: InputStream, limit: Long = ChunkedFileTransferManager.MAX_WIFI_BYTES): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() <= limit) {
        val count = input.read(buffer)
        if (count < 0) break
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}

/** A received file that is complete here. */
internal fun canSaveFile(packet: MeshPacket): Boolean = packet.isIncoming && !packet.isUnsent &&
    packet.content.startsWith("[[PM_FILE]]:") && packet.attachmentPath.isNotBlank()

/** The sender's name of a file, as no more than a name to offer: no folders and nothing that cannot be seen. */
internal fun suggestedFileName(name: String): String = name.substringAfterLast('/').substringAfterLast('\\')
    .filter { !it.isISOControl() && Character.getType(it).toByte() != Character.FORMAT }
    .trim().trimStart('.')
    .takeLast(MAX_SUGGESTED_CHARS)
    .ifBlank { "file" }

/**
 * Decrypts a stored file and writes it where [open] leads. The place is opened, and so emptied, only when there is
 * something to write. False if the file is not there any more.
 */
internal fun writeAttachment(context: Context, blobPath: String, open: () -> OutputStream?): Boolean {
    val bytes = MediaBlobStore(context).readDecryptedBlob(blobPath) ?: return false
    val out = open() ?: return false
    out.use { it.write(bytes) }
    return true
}

/** The system's "save as" picker, which needs no permission. */
internal class SaveDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    /** [input] is the name to offer and the type. */
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second.takeIf { MIME_TYPE.matches(it) } ?: "application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, suggestedFileName(input.first))

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

/** Asks where to save a file, and writes it there. It is decrypted only then. */
@Composable
internal fun rememberFileSaver(language: String): (MeshPacket) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Kept across a recreated activity, while the picker is open.
    var blobPath by rememberSaveable { mutableStateOf("") }
    val launcher = rememberLauncherForActivityResult(SaveDocument()) { uri ->
        val path = blobPath
        blobPath = ""
        if (uri != null && path.isNotBlank()) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    writeAttachment(context, path) { context.contentResolver.openOutputStream(uri, "wt") }
                }.getOrDefault(false)
            }
            val text = if (saved) AppStrings.tr(language, "File saved", "Το αρχείο αποθηκεύτηκε")
            else AppStrings.tr(language, "The file could not be saved", "Δεν ήταν δυνατή η αποθήκευση του αρχείου")
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }
    return { packet ->
        blobPath = packet.attachmentPath
        runCatching { launcher.launch(packet.attachmentName to packet.attachmentMime) }
            .onFailure {
                Toast.makeText(
                    context,
                    AppStrings.tr(language, "No app on this phone can save files", "Καμία εφαρμογή δεν μπορεί να αποθηκεύσει αρχεία"),
                    Toast.LENGTH_LONG
                ).show()
            }
    }
}

/** The button under a received file. Nothing for other messages. */
@Composable
internal fun SaveFileButton(packet: MeshPacket, language: String, onSave: () -> Unit, color: Color = Color.Unspecified) {
    if (!canSaveFile(packet)) return
    TextButton(
        onClick = onSave,
        colors = if (color == Color.Unspecified) ButtonDefaults.textButtonColors()
        else ButtonDefaults.textButtonColors(contentColor = color),
        modifier = Modifier.testTag("bubble_save_file_${packet.id}")
    ) {
        Icon(Icons.Default.SaveAlt, contentDescription = null)
        Text(AppStrings.tr(language, "Save file", "Αποθήκευση αρχείου"))
    }
}

@Preview(showBackground = true)
@Composable
private fun PreviewSaveFileButton() {
    SaveFileButton(
        MeshPacket(
            id = "f", sourceId = "0xA1B2", destId = "0xF0E1", sourceCallsign = "Alpha", type = PacketType.TEXT,
            content = "[[PM_FILE]]:route.gpx (4096B)", hops = 0, rawHexBadge = "[f]", isIncoming = true,
            attachmentPath = "media_blobs/x.enc", attachmentName = "route.gpx"
        ),
        "en", {}
    )
}
