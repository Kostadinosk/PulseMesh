// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.cancel

private val made = CopyOnWriteArrayList<MeshViewModel>()

/**
 * A phone for one test. Its timers (ringing, recording a message) run on real threads: left alive, they fire while
 * Robolectric takes Android down and the error fails a later test. A class that uses this ends with [stopTestPhones].
 */
fun testPhone(app: Application) = MeshViewModel(app).also { made += it }

fun stopTestPhones() {
    made.forEach { it.viewModelScope.cancel() }
    made.clear()
}
