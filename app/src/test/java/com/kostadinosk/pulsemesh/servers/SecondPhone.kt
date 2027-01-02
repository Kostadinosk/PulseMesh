// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.servers

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File

/** A second phone in the same test: the same Android, but its own settings, files and database. */
class SecondPhone(base: Application, private val name: String = "second") : Application() {
    init {
        attachBaseContext(object : ContextWrapper(base) {
            override fun getSharedPreferences(prefs: String, mode: Int): SharedPreferences = base.getSharedPreferences("${name}_$prefs", mode)
            override fun getFilesDir(): File = File(base.filesDir, name).apply { mkdirs() }
            override fun getCacheDir(): File = File(base.cacheDir, name).apply { mkdirs() }
            override fun getDatabasePath(db: String): File = base.getDatabasePath("${name}_$db")
        })
    }

    override fun getApplicationContext(): Context = this
}
