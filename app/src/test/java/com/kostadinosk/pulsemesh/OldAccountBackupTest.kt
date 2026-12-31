// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The account backup that 2.4.9 left on the relay, restored by a login in this version. */
@RunWith(RobolectricTestRunner::class)
class OldAccountBackupTest : LocalRelayTestBase() {
    private val start = System.currentTimeMillis() - 3_600_000L

    private fun entry(id: String, text: String, at: Long, incoming: Boolean, peer: String) = MeshPacket(
        id = id, sourceId = if (incoming) peer else "0x1", destId = if (incoming) "0x1" else peer,
        sourceCallsign = if (incoming) "Alpha" else "Me (Self)", type = PacketType.TEXT, content = text, hops = 0,
        rawHexBadge = "[$id | DOUBLE RATCHET E2EE]", isIncoming = incoming, timestamp = at
    )

    /** buildEncryptedAccountSnapshotJsonImpl of 2.4.9 (cfd09d6), word for word but for the threads as a parameter. */
    private fun MeshViewModel.snapshotOf249(maxJsonChars: Int, allThreads: Map<String, List<MeshPacket>>): String {
        val root = JSONObject()
        root.put("v", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("settings", JSONObject().apply {
            put("appTheme", prefs.appTheme.name)
            put("meshChannel", prefs.meshChannel)
            put("meshPassphrase", prefs.meshPassphrase)
            put("isSimpleMode", prefs.isSimpleMode)
            put("isHotspotAutoPopupEnabled", prefs.isHotspotAutoPopupEnabled)
            put("autoCheckInIntervalMin", prefs.autoCheckInIntervalMin)
            put("isSpokenCallerIdEnabled", prefs.isSpokenCallerIdEnabled)
            put("locationShareMode", prefs.locationShareMode.name)
            put("broadcastCoarseLocationInBle", prefs.broadcastCoarseLocationInBle)
            put("internetGatewayBridgeEnabled", prefs.internetGatewayBridgeEnabled)
            put("usernameRelayUrl", prefs.usernameRelayUrl)
            put("lastUsernameInboxCursor", prefs.lastUsernameInboxCursor)
            put("encryptionKeyEpoch", prefs.encryptionKeyEpoch)
            put("operatorCallsign", uiState.value.operatorCallsign)
        })
        root.put("knownClaims", JSONArray().apply { prefs.getAllKnownUsernameClaims().forEach { put(it.toPublicWireJson()) } })
        // 2.4.9 keeps the keys of contacts under the last four characters of their IDs.
        root.put("peerPublicKeys", JSONObject().apply { prefs.getAllPeerPublicKeys().forEach { (id, key) -> put(id.takeLast(4), key) } })
        root.put("groups", JSONArray().apply {
            for (grp in prefs.loadMeshGroups()) put(JSONObject().apply {
                put("groupId", grp.groupId)
                put("groupName", grp.groupName)
                put("memberIdsCsv", grp.memberIds.joinToString(","))
                put("createdAt", grp.createdAt)
                if (grp.groupKeyBase64.isNotBlank()) put("groupKeyBase64", grp.groupKeyBase64)
            })
        })
        fun serializeThreads(maxPerThread: Int, stripHugeMedia: Boolean): JSONObject {
            val threadsObj = JSONObject()
            for ((threadId, packets) in allThreads) {
                val arr = JSONArray()
                for (pkt in packets.take(maxPerThread)) {
                    val content = if (stripHugeMedia && pkt.content.length > 16_000 &&
                        (pkt.content.startsWith("[[PM_IMAGE]]:") ||
                            pkt.content.startsWith("[[PM_AUDIO]]:") ||
                            pkt.content.startsWith("[[PM_VOICEDROP]]:"))
                    ) {
                        "[Media attachment omitted to fit encrypted sync quota]"
                    } else {
                        pkt.content
                    }
                    arr.put(JSONObject().apply {
                        put("id", pkt.id)
                        put("sourceId", pkt.sourceId)
                        put("destId", pkt.destId)
                        put("sourceCallsign", pkt.sourceCallsign)
                        put("type", pkt.type.name)
                        put("content", content)
                        put("hops", pkt.hops)
                        if (pkt.rssiDbm != null) put("rssiDbm", pkt.rssiDbm)
                        put("transport", pkt.transport)
                        put("rawHexBadge", pkt.rawHexBadge)
                        put("isIncoming", pkt.isIncoming)
                        put("timestamp", pkt.timestamp)
                        put("isDelivered", pkt.isDelivered)
                        if (pkt.ackedByCallsign.isNotBlank()) put("ackedByCallsign", pkt.ackedByCallsign)
                    })
                }
                threadsObj.put(threadId, arr)
            }
            return threadsObj
        }
        root.put("threads", serializeThreads(maxPerThread = 200, stripHugeMedia = false))
        var out = root.toString()
        if (out.length > maxJsonChars) {
            root.put("threads", serializeThreads(maxPerThread = 120, stripHugeMedia = true))
            out = root.toString()
        }
        if (out.length > maxJsonChars) {
            root.put("threads", serializeThreads(maxPerThread = 45, stripHugeMedia = true))
            out = root.toString()
        }
        return out
    }

    /** What the login brings to a new phone, for the chat of [perChat] messages, each of [length] characters. */
    private fun loginAfter249(perChat: Int, length: Int, photo: String? = null): Pair<Map<String, String>, MeshViewModel> {
        val friend = phone()
        val thread = "dm_${friend.short}"
        val old = newViewModel().enter("carol", isLogin = false)
        old.receive(announce(friend))
        val group = old.createMeshGroup("Rescue team", listOf(friend.id))
        // In memory 2.4.9 has the newest 200 of a chat, the newest first.
        fun chat(peer: String) = (perChat downTo 1).map { entry("m$it", "$it ".padEnd(length, 'x'), start + it, it % 2 == 0, peer) }.take(200)
        val first = photo?.let { listOf(entry("photo", it, start + 9_000, true, friend.short)) }.orEmpty()
        val threads = mapOf(thread to first + chat(friend.short), "group_${group.groupId}" to chat(friend.short), "channel_primary" to chat("0x4444"))
        val json = old.snapshotOf249(450_000, threads)
        backups["carol"] = TacticalE2eeManager.encryptAccountBackup(json, old.prefs.ecPrivateKey, old.prefs.accountSaltHex)
        assertTrue("the relay takes it", backups.getValue("carol").length in 1..524_288)
        val key = old.prefs.ecPrivateKey
        setUp()
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
        newViewModel().enter("carol", isLogin = true)
        val vm = newViewModel()
        assertEquals(key, vm.prefs.ecPrivateKey)
        assertEquals(friend.pk, vm.prefs.getPeerPublicKey(friend.id))
        assertEquals(group.groupKeyBase64, vm.prefs.loadMeshGroups().single().groupKeyBase64)
        val all = vm.persistentChatManager.storedThreadIds()
        assertEquals("one chat with the friend", 1, all.count { it.startsWith("dm_") && it.endsWith(friend.id.takeLast(4)) })
        for (id in listOf("group_${group.groupId}", "channel_primary")) assertNotNull(vm.persistentChatManager.getPacket(id, "m$perChat"))
        val chat = all.single { it.startsWith("dm_") && it.endsWith(friend.id.takeLast(4)) }
        return vm.persistentChatManager.getPacketsForThreadPaged(chat, 1_000, 0).associate { it.id to it.content } to vm
    }

    @Test
    fun `everything that 2_4_9 saved comes back`() {
        val (small, _) = loginAfter249(perChat = 60, length = 40, photo = "[[PM_IMAGE]]:" + "a".repeat(100_000))
        assertEquals(61, small.size)
        assertEquals("[[PM_IMAGE]]:" + "a".repeat(100_000), small["photo"])
        assertEquals("60 ".padEnd(40, 'x'), small["m60"])
    }

    @Test
    fun `2_4_9 saved at most the newest 200, 120 or 45 messages of a chat`() {
        assertEquals((301..500).map { "m$it" }.toSet(), loginAfter249(perChat = 500, length = 40).first.keys)
        emptyRelay()
        val (medium, _) = loginAfter249(perChat = 500, length = 700, photo = "[[PM_IMAGE]]:" + "a".repeat(100_000))
        assertEquals((382..500).map { "m$it" }.toSet() + "photo", medium.keys)
        assertEquals("[Media attachment omitted to fit encrypted sync quota]", medium["photo"])
        emptyRelay()
        assertEquals((456..500).map { "m$it" }.toSet(), loginAfter249(perChat = 500, length = 1_500).first.keys)
    }

    private fun emptyRelay() {
        users.clear()
        backups.clear()
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
    }
}
