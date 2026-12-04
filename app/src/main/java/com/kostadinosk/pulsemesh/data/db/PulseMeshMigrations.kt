// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema migrations. They only ever add things: a failed or missing migration must never reach
 * the Full flavor's "delete the database and start again" recovery, because that erases chats.
 */
object PulseMeshMigrations {
    /** v1 -> v2: indexes for the timestamp sort and the expiry sweep. Names match Room's own. */
    val V2_INDEX_STATEMENTS = listOf(
        "CREATE INDEX IF NOT EXISTS `index_messages_timestamp` ON `messages` (`timestamp`)",
        "CREATE INDEX IF NOT EXISTS `index_messages_expiresAtMs` ON `messages` (`expiresAtMs`)"
    )

    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            V2_INDEX_STATEMENTS.forEach { db.execSQL(it) }
        }
    }

    val ALL = arrayOf(MIGRATION_1_2)
}
