// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.EncryptedPayload
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.ui.screens.fileNotice
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import java.security.MessageDigest
import java.util.Collections
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a browser types into the hotspot page, and files in #TacNet-Encrypted, never go on air in clear. */
@RunWith(RobolectricTestRunner::class)
class PortalSecrecyTest : PeerIdentityTestBase() {

    private val secret = "the meeting is at the north gate"
    private val wire = Collections.synchronizedList(mutableListOf<WireMeshPacket>())

    private fun tapped(): MeshViewModel = newViewModel().also { vm -> vm.packetTapForTest = { wire += it } }

    private fun MeshViewModel.typeInPortal(threadId: String, text: String = secret, id: String = "web_1") {
        val guest = browser("0x5555666677778888")
        handleWebSubmittedPacket(
            WebSubmittedPacket(
                packetId = id, clientNodeId = guest.id, callsign = "Guest", publicKeyBase64 = guest.pk,
                threadId = threadId, dstNodeId = "", type = "CHAT", text = text, payload = "", lat = null, lng = null,
                waypointTitle = "", waypointType = "", waypointLat = null, waypointLng = null
            )
        )
        idle()
    }

    private fun assertNotReadable() {
        for (p in wire.toList()) assertFalse("'$secret' is on the air: $p", p.toString().contains(secret))
    }

    private fun open(payload: String) = payload.split(":").let {
        TacticalE2eeManager.decrypt(EncryptedPayload(it[1], it[2], it[3], it[4]), "TACNET_SHARED_SECRET_KEY_001")
    }

    @Test
    fun aPortalMessageToTheEncryptedChannelIsNotReadableOnAir() {
        val vm = tapped()
        wire.clear()

        vm.typeInPortal("channel_encrypted")

        val sent = wire.single { it.type == "CHAT" }
        assertEquals("ENC_TACNET", sent.dstNodeId)
        assertTrue(sent.payload, sent.payload.startsWith("ENC:"))
        assertEquals(secret, open(sent.payload))
        assertNotReadable()
        assertTrue(vm.getPendingDtnPacketsSnapshot().none { it.payload.contains(secret) })
    }

    @Test
    fun aPortalMessageToAGroupIsNotReadableOnAirAndWithoutTheKeyNothingGoesOut() {
        val vm = tapped()
        val b = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        val me = vm.uiState.value.localNodeId
        vm.prefs.saveGroupAesKey("g1", key)
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(b.id, me), groupKeyBase64 = key)))
        wire.clear()

        vm.typeInPortal("group_g1")

        assertEquals(secret, TacticalE2eeManager.decryptWithGroupKey(wire.single { it.type == "GROUP_CHAT" }.payload, key))
        assertNotReadable()

        wire.clear()
        vm.typeInPortal("group_unknown", id = "web_2")
        assertTrue(wire.toList().toString(), wire.none { it.type == "GROUP_CHAT" || it.type == "CHAT" })
        assertNotReadable()
    }

    @Test
    fun aPortalMessageToThePublicChannelStaysPublic() {
        val vm = tapped()
        wire.clear()

        vm.typeInPortal("channel_primary")

        val sent = wire.single { it.type == "CHAT" }
        assertEquals("ALL", sent.dstNodeId)
        assertEquals(secret, sent.payload)
    }

    @Test
    fun aFileForTheEncryptedChannelIsRefusedBeforeAnythingLeaves() {
        for (language in listOf("en" to "File not sent", "el" to "Το αρχείο δεν στάλθηκε")) {
            val vm = tapped()
            vm.toggleInternetEnabled(false)
            vm.setAppLanguage(language.first)
            wire.clear()

            vm.sendFileAttachment("channel_encrypted", "plans.txt", "text/plain", secret.toByteArray())
            idle()
            Thread.sleep(300)
            idle()

            assertTrue(wire.toList().toString(), wire.none { it.type.startsWith("FILE_") || it.type == "CHAT" })
            assertTrue(vm.persistentChatManager.getPacketsForThread("channel_encrypted").none { it.attachmentName == "plans.txt" })
            assertTrue(vm.uiState.value.dmSecurityErrorBanner, vm.uiState.value.dmSecurityErrorBanner.startsWith(language.second))
        }
    }

    @Test
    fun aClearFileThatArrivesInTheEncryptedChannelSaysSo() {
        val vm = tapped()
        val b = phone()
        val data = "hi".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val offer = JSONObject().put("tid", "t1").put("threadId", "channel_encrypted").put("name", "a.txt")
            .put("mime", "text/plain").put("size", data.size).put("chunks", 1).put("chunkSize", 512).put("sha256", sha)
        val chunk = JSONObject().put("tid", "t1").put("idx", 0).put("total", 1)
            .put("data", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP))

        vm.receive(packet(b, "FILE_OFFER", offer.toString(), pk = ""), packet(b, "FILE_CHUNK", chunk.toString(), pk = ""))

        val entry = vm.persistentChatManager.getPacketsForThread("channel_encrypted").single { it.attachmentName == "a.txt" }
        assertEquals("Not encrypted", fileNotice(entry, "en"))
    }
}
