// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.os.Looper
import com.kostadinosk.pulsemesh.viewmodel.BackupPlace
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.exportBackupFile
import com.kostadinosk.pulsemesh.viewmodel.importBackupFile
import java.io.ByteArrayOutputStream
import org.robolectric.Shadows

/** Where a test keeps a backup file. */
class MemoryFile(var bytes: ByteArray = ByteArray(0)) {
    var isDeleted = false
    val place = BackupPlace(
        write = {
            object : ByteArrayOutputStream() {
                override fun close() {
                    bytes = toByteArray()
                }
            }
        },
        read = { bytes.inputStream() },
        delete = { isDeleted = true }
    )
}

fun waitFor(what: String, seconds: Int = 60, isDone: () -> Boolean) {
    val end = System.currentTimeMillis() + seconds * 1000L
    while (!isDone()) {
        check(System.currentTimeMillis() < end) { "Still waiting: $what" }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }
}

private fun result(seconds: Int, onWait: () -> Unit = {}, start: ((Boolean, String) -> Unit) -> Unit): Pair<Boolean, String> {
    var result: Pair<Boolean, String>? = null
    start { isDone, message -> result = isDone to message }
    waitFor("the backup", seconds) { onWait(); result != null }
    return result!!
}

fun MeshViewModel.export(file: MemoryFile, passphrase: String) = export(file.place, passphrase)

fun MeshViewModel.export(place: BackupPlace, passphrase: String, seconds: Int = 60) =
    result(seconds) { exportBackupFile(place, passphrase, it) }

fun MeshViewModel.import(file: MemoryFile, passphrase: String, mayReplace: Boolean = true) = import(file.place, passphrase, mayReplace = mayReplace)

fun MeshViewModel.import(place: BackupPlace, passphrase: String, seconds: Int = 60, mayReplace: Boolean = true) =
    result(seconds, { uiState.value.backupQuestion?.answer?.invoke(mayReplace) }) { importBackupFile(place, passphrase, it) }
