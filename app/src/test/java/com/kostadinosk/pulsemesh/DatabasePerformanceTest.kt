// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.data.db.DatabaseFactory
import com.kostadinosk.pulsemesh.data.db.PulseMeshMigrations
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.PersistentChatManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DatabasePerformanceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun packet(id: String, ts: Long, text: String = "m$id") = MeshPacket(
        id = id, sourceId = "0xAA", destId = "0xBB", sourceCallsign = "Alice", type = PacketType.TEXT,
        content = text, hops = 0, rawHexBadge = "[$id]", isIncoming = true, timestamp = ts
    )

    @Test fun messageTableHasTheIndexesTheQueriesUse() {
        val db = DatabaseFactory.getDatabase(app).openHelper.writableDatabase
        val names = mutableSetOf<String>()
        db.query("PRAGMA index_list('messages')").use { while (it.moveToNext()) names += it.getString(it.getColumnIndexOrThrow("name")) }
        assertTrue("timestamp index (sort) missing: $names", "index_messages_timestamp" in names)
        assertTrue("expiresAtMs index (expiry sweep) missing: $names", "index_messages_expiresAtMs" in names)
    }

    @Test fun migrationSqlIsSafeToRunOnAnOldDatabaseAndTwice() {
        val old = SQLiteDatabase.create(null)
        old.execSQL("CREATE TABLE messages (rowid INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT, threadId TEXT, timestamp INTEGER, expiresAtMs INTEGER)")
        old.execSQL("INSERT INTO messages (id, threadId, timestamp, expiresAtMs) VALUES ('a','t',1,0)")
        repeat(2) { PulseMeshMigrations.V2_INDEX_STATEMENTS.forEach { old.execSQL(it) } }
        val names = mutableSetOf<String>()
        old.rawQuery("PRAGMA index_list('messages')", null).use { while (it.moveToNext()) names += it.getString(1) }
        assertTrue("index_messages_timestamp" in names && "index_messages_expiresAtMs" in names)
        old.rawQuery("SELECT COUNT(*) FROM messages", null).use { it.moveToFirst(); assertEquals("rows must survive", 1, it.getInt(0)) }
        assertEquals(2, PulseMeshMigrations.ALL.first().endVersion)
    }

    @Test fun lastPacketIsTheNewestAndMissingThreadIsNull() {
        val chat = PersistentChatManager(app)
        val t = "dm_perf_${System.nanoTime()}"
        chat.savePacket(t, packet("p1_$t", 1_000))
        chat.savePacket(t, packet("p2_$t", 2_000))
        assertEquals("p2_$t", chat.getLastPacket(t)?.id)
        assertNull(chat.getLastPacket("dm_nobody_${System.nanoTime()}"))
    }

    @Test fun usernameClaimsSeeNewSavesAfterBeingCached() {
        val p = DevicePreferences(app)
        fun claim(u: String, node: String) = UsernameClaimRecord(
            username = u, displayName = u, nodeId = node, publicKeyBase64 = "", saltHex = "00", claimedAt = 1L
        )
        p.saveUsernameClaim(claim("alice", "0xA001"))
        assertNotNull(p.findUsernameClaimByNodeId("0xA001"))
        assertNotNull(p.findUsernameClaimByNodeId("0xA001")) // served from the parsed cache
        p.saveUsernameClaim(claim("bobby", "0xB002"))
        assertEquals("bobby", p.findUsernameClaimByNodeId("0xB002")?.username)
    }
}
