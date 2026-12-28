// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.PulseMeshWebServer
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.buildWebPortalStateJsonImpl
import com.kostadinosk.pulsemesh.viewmodel.mayBrowserUse
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReviewFixesTest : PeerIdentityTestBase() {

    private val typed = "meet at 37.9838, 23.7275"
    private val redacted = "meet at Location not shared"

    private fun MeshViewModel.chat(id: String) =
        persistentChatManager.getPacketsForThread("channel_primary").filter { it.id.startsWith(id) }.map { it.content }

    private fun meshAndRoom(p: Phone): Pair<WireMeshPacket, WireMeshPacket> {
        val mesh = packet(p, "CHAT", typed, id = "n1").copy(sourceTransport = "BLE 1M")
        return mesh to mesh.copy(payload = redacted, sourceTransport = "HYBRID CELL", hops = 1)
    }

    @Test
    fun `the room copy without coordinates is not a second message and is not relayed`() {
        val vm = newViewModel()
        val (mesh, room) = meshAndRoom(phone())
        vm.receive(mesh)
        val relayed = vm.relayedPacketIds.size
        vm.receive(room)
        assertEquals(listOf(typed), vm.chat("n1"))
        assertEquals(relayed, vm.relayedPacketIds.size)
    }

    @Test
    fun `an unsigned copy cannot write coordinates into a message that has none`() {
        val vm = newViewModel()
        val (mesh, room) = meshAndRoom(phone())
        vm.receive(room, mesh)
        assertEquals(listOf(redacted), vm.chat("n1"))
    }

    @Test
    fun `a contact is not taken over with its public key, a guest comes back`() {
        val vm = newViewModel()
        val contact = browser("0x00C0FFEE1234AAAA")
        vm.prefs.offerPeerPublicKey(contact.id, contact.pk)
        assertFalse(vm.mayBrowserUse(contact.id, contact.pk))
        val guest = browser("0x00C0FFEE1234BBBB")
        ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("pm_portal_guests", Context.MODE_PRIVATE)
            .edit().putString("00C0FFEE1234BBBB", "x").commit()
        vm.prefs.offerPeerPublicKey(guest.id, guest.pk)
        assertTrue(vm.mayBrowserUse(guest.id, guest.pk))
    }

    private fun web(type: String, session: String, id: String) = WebSubmittedPacket(
        packetId = id, clientNodeId = "0x00C0FFEE1234000$session", sessionKey = session, callsign = "Guest$session",
        publicKeyBase64 = "", threadId = "channel_primary", dstNodeId = "ALL", type = type, text = "help", payload = "help",
        lat = null, lng = null, waypointTitle = "", waypointType = "RALLY", waypointLat = null, waypointLng = null
    )

    @Test
    fun `a guest's cancel clears that alert on the pages while another guest still calls`() {
        val vm = newViewModel()
        vm.handleWebSubmittedPacket(web("SOS", "1", "s1"))
        idle()
        val first = vm.buildWebPortalStateJsonImpl("").getJSONArray("sosAlarms").getJSONObject(0).getLong("at")
        Thread.sleep(5)
        vm.handleWebSubmittedPacket(web("SOS", "2", "s2"))
        idle()
        vm.handleWebSubmittedPacket(web("SOS_CLEAR", "1", "c1"))
        idle()
        val cleared = vm.buildWebPortalStateJsonImpl("").getJSONArray("sosCleared")
        assertEquals(listOf(first), (0 until cleared.length()).map { cleared.getLong(it) })
    }

    @Test
    fun `a duress wipe forgets which first messages were opened`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val marks = app.getSharedPreferences("pm_dr_opened", Context.MODE_PRIVATE)
        marks.edit().putString("marks", "abc").commit()
        val vm = newViewModel()
        idle()
        vm.setDuressPin("9999")
        assertTrue(vm.verifyOrTriggerDuressWipe("9999"))
        assertEquals("", marks.getString("marks", "").orEmpty())
    }

    @Test
    fun `the state has no direct messages of this phone or of a guest whose ID ends the same`() {
        val vm = newViewModel()
        val guest = "0x00C0FFEE1234BEEF"
        val alike = "0x11111111111" + "1BEEF"
        val other = phone()
        vm.persistentChatManager.savePacket("dm_$guest", com.kostadinosk.pulsemesh.model.MeshPacket(
            id = "secret", sourceId = other.id, destId = guest, sourceCallsign = "A",
            type = com.kostadinosk.pulsemesh.model.PacketType.TEXT, content = "secret", hops = 0, rawHexBadge = "[x]", isIncoming = true
        ))
        fun ids(client: String) = vm.buildWebPortalStateJsonImpl(client).getJSONArray("packets")
            .let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
        assertTrue("secret" in ids(guest))
        assertFalse("secret" in ids(alike))
        assertFalse("secret" in ids(vm.uiState.value.localNodeId) && vm.uiState.value.localNodeId != guest)
        vm.persistentChatManager.savePacket("dm_${other.id}", com.kostadinosk.pulsemesh.model.MeshPacket(
            id = "hosts", sourceId = other.id, destId = vm.uiState.value.localNodeId, sourceCallsign = "A",
            type = com.kostadinosk.pulsemesh.model.PacketType.TEXT, content = "hosts", hops = 0, rawHexBadge = "[x]", isIncoming = true
        ))
        assertFalse("hosts" in ids(vm.uiState.value.localNodeId))
    }

    @Test
    fun `a guest comes back after the host app restarted`() {
        // The web page's ID is made from its key, so it certifies it.
        val guest = phone()
        ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("pm_portal_guests", Context.MODE_PRIVATE)
            .edit().putString(guest.id.removePrefix("0x").uppercase(), "x").commit()
        newViewModel().prefs.offerPeerPublicKey(guest.id, guest.pk)
        val vm = newViewModel()
        assertTrue(vm.mayBrowserUse(guest.id, guest.pk))
        // The page does not send its key with a message: its token already said who it is.
        vm.handleWebSubmittedPacket(web("CHAT", "1", "back").copy(clientNodeId = guest.id))
        idle()
        assertEquals(listOf("help"), vm.chat("back"))
        assertFalse(vm.mayBrowserUse(guest.id, phone().pk))
    }

    @Test
    fun `a guest ID belongs to whoever took it first`() {
        val submitted = java.util.concurrent.CopyOnWriteArrayList<WebSubmittedPacket>()
        val server = PulseMeshWebServer(
            context = ApplicationProvider.getApplicationContext<Application>(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            buildInfoJson = { _, _ -> JSONObject() },
            buildStateJson = { cid -> JSONObject().put("cid", cid) },
            onClientRegistered = {},
            onWebPacketSubmitted = { submitted.add(it) },
            mayClaimId = { id, _ -> id != "0x0000000000005057" }
        )
        try {
            server.start("127.0.0.1")
            val deadline = System.currentTimeMillis() + 5_000
            while ((!server.isRunning() || !server.status.value.selfTestPassed) && System.currentTimeMillis() < deadline) Thread.sleep(50)
            fun call(path: String, token: String, body: String? = null): Pair<Int, JSONObject> {
                val c = URL("http://127.0.0.1:${server.status.value.port}$path").openConnection() as HttpURLConnection
                c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = c.responseCode
                return code to if (code == 200) JSONObject(c.inputStream.bufferedReader().use { it.readText() }) else JSONObject()
            }
            val join = server.getCurrentSessionToken()
            fun register(extra: String = "", id: String = "0x00C0FFEE1234BEEF", token: String = join) =
                call("/api/register", token, """{"nodeId":"$id","callsign":"Ann"$extra}""")
            val (code, first) = register()
            assertEquals(200, code)
            val secret = first.getString("clientToken")
            assertEquals(409, register().first)
            assertEquals(409, register(""","guestSecret":"wrong"""").first)
            assertEquals(secret, register(""","guestSecret":"$secret"""").second.getString("clientToken"))
            assertEquals(409, register(id = "0x0000000000005057").first)
            assertEquals("", call("/api/state?clientNodeId=0x00C0FFEE1234BEEF", join).second.getString("cid"))
            // Whoever could not get an ID can still call for help, and only for help.
            fun send(type: String) = call("/api/send", join, """{"type":"$type","srcNodeId":"0x00C0FFEE1234BEEF","sosKey":"k1","payload":"x"}""").first
            assertEquals(403, send("CHAT"))
            assertEquals(200, send("SOS"))
            assertEquals(200, send("SOS_CLEAR"))
            assertEquals(listOf("" to "join|k1", "" to "join|k1"), submitted.map { it.clientNodeId to it.sessionKey })
            // Kept over a restart of the portal.
            server.stop()
            server.start("127.0.0.1")
            val again = System.currentTimeMillis() + 5_000
            while ((!server.isRunning() || !server.status.value.selfTestPassed) && System.currentTimeMillis() < again) Thread.sleep(50)
            val next = server.getCurrentSessionToken()
            assertEquals(409, register(token = next).first)
            assertEquals(200, register(""","guestSecret":"$secret"""", token = next).first)
        } finally {
            server.stop()
        }
    }
}
