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

    @Test fun relayedStatusNeverOverridesReceivedOrRead() {
        val chat = PersistentChatManager(app)
        val t = "dm_relay_${System.nanoTime()}"
        fun out(id: String, status: String, delivered: Boolean = false) =
            packet(id, 1_000).copy(isIncoming = false, deliveryStatus = status, isDelivered = delivered)
        chat.savePacket(t, out("q_$t", "QUEUED"))
        chat.savePacket(t, out("s_$t", "SENT"))
        chat.savePacket(t, out("r_$t", "RECEIVED", delivered = true))
        chat.savePacket(t, out("k_$t", "READ", delivered = true))
        assertTrue(chat.markPacketRelayed("q_$t"))
        assertTrue(chat.markPacketRelayed("s_$t"))
        assertEquals(false, chat.markPacketRelayed("r_$t"))
        assertEquals(false, chat.markPacketRelayed("k_$t"))
        assertEquals(false, chat.markPacketRelayed("q_$t"))
        val byId = chat.getPacketsForThread(t).associate { it.id to it.deliveryStatus }
        assertEquals("RELAYED", byId["q_$t"])
        assertEquals("RELAYED", byId["s_$t"])
        assertEquals("RECEIVED", byId["r_$t"])
        assertEquals("READ", byId["k_$t"])
    }

    @Test fun mergeThreadMovesHistoryIntoOneChatOldestFirst() {
        val chat = PersistentChatManager(app)
        val a = "dm_merge_a_${System.nanoTime()}"
        val b = "dm_merge_b_${System.nanoTime()}"
        chat.savePacket(a, packet("m1_$a", 1_000))
        chat.savePacket(b, packet("m2_$a", 2_000))
        chat.savePacket(b, packet("m3_$a", 3_000))
        assertEquals(1, chat.mergeThread(a, b) { true })
        assertEquals(listOf("m3_$a", "m2_$a", "m1_$a"), chat.getPacketsForThread(b).map { it.id })
        assertNull(chat.getLastPacket(a))
        // a fresh manager reads the same history from the database
        assertEquals(3, PersistentChatManager(app).getPacketsForThread(b).size)
    }

    @Test fun mergeThreadKeepsWhatItCannotRead() {
        val chat = PersistentChatManager(app)
        val a = "dm_locked_a_${System.nanoTime()}"
        val b = "dm_locked_b_${System.nanoTime()}"
        chat.savePacket(a, packet("m1_$a", 1_000))
        chat.savePacket(a, packet("m2_$a", 2_000))
        // Stored under a key that the keystore no longer opens.
        val dao = DatabaseFactory.getDatabase(app).messageDao()
        dao.upsert(dao.getOneInThread(a, "m1_$a")!!.copy(content = "KSGCM1:AAAA"))
        val reopened = PersistentChatManager(app)

        assertEquals(1, reopened.mergeThread(a, b) { true })

        assertEquals(listOf("m2_$a"), reopened.getPacketsForThread(b).map { it.id })
        assertEquals(listOf("m1_$a"), dao.getThreadMessagesDesc(a).map { it.id })
        assertEquals("KSGCM1:AAAA", dao.getThreadMessagesDesc(a).single().content)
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
