// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.servers

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.PeerIdentityTestBase
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.servers.Mailbox
import com.kostadinosk.pulsemesh.service.servers.NostrEvent
import com.kostadinosk.pulsemesh.service.servers.ServerSettings
import com.kostadinosk.pulsemesh.testPhone
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.NetworkGuard
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.ServersAction
import com.kostadinosk.pulsemesh.viewmodel.onServersAction
import com.kostadinosk.pulsemesh.viewmodel.wipeForDuress
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** Two whole apps that know each other from a scanned code and have nothing between them but three relays. */
@RunWith(RobolectricTestRunner::class)
class ServersEndToEndTest : PeerIdentityTestBase() {
    private val relays = List(3) { FakeRelay() }
    private val firstApp get() = ApplicationProvider.getApplicationContext<Application>()
    private val secondApp by lazy { SecondPhone(firstApp) }
    private val opened = mutableListOf<MeshViewModel>()

    @After
    fun stopServers() {
        opened.forEach { it.independentServers.close() }
        relays.forEach { it.goDown() }
        DevicePreferences.testRelayUrl = null
        NetworkGuard.refusedHost = ""
    }

    /** The app starts on [app]. It is offline until [online]. */
    private fun open(app: Application): MeshViewModel {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = NetworkCapabilities(cm.getNetworkCapabilities(cm.activeNetwork))
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        ServerSettings(app).apply { servers = relays.map { it.url }; isEnabled = true }
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().putBoolean("is_internet_enabled", false).commit()
        return testPhone(app).also { opened += it; idle() }
    }

    private fun MeshViewModel.online(isOn: Boolean = true) {
        _uiState.update { it.copy(isInternetEnabled = isOn) }
        idle()
    }

    private fun MeshViewModel.end() {
        online(false)
        independentServers.close()
        Thread.sleep(300)
    }

    private fun MeshViewModel.scans(other: MeshViewModel) {
        val spk = other.prefs.getActiveSignedPreKey()!!
        val (ok, text) = handleQrPairingAction(
            QrPairingAction.AddContact(
                nodeId = other.prefs.nodeId, callsign = "Friend", publicKeyBase64 = other.prefs.ecPublicKey,
                spkId = spk.spkId, spkPublicKeyBase64 = spk.publicKeyBase64, spkSignatureBase64 = spk.signatureBase64,
                pairLinkSecret = other.prefs.getOrCreateLocalPairLinkSecret()
            )
        )
        assertTrue(text, ok)
        // Scanned long ago: nobody is near.
        peersBackingMap.clear()
        _uiState.update { cur -> cur.copy(nodes = cur.nodes.filter { it.isSelf }, activePeerCount = 0) }
        idle()
    }

    private fun until(what: String, seconds: Int = 30, isTrue: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (true) {
            idle()
            if (isTrue()) return
            assertTrue("Not in time: $what", System.nanoTime() < end)
            Thread.sleep(25)
        }
    }

    private fun MeshViewModel.threadWith(other: MeshViewModel) = "dm_" + prefs.peerIds.uiIdOf(other.prefs.nodeId)
    private fun MeshViewModel.statusOf(other: MeshViewModel, text: String) =
        persistentChatManager.getPacketsForThread(threadWith(other)).first { !it.isIncoming && it.content == text }.deliveryStatus

    @Test
    fun `two phones talk both ways with one relay down, days apart, over a restart, and nobody else gets in`() {
        val a = open(firstApp)
        var b = open(secondApp)
        assertNotEquals(a.prefs.ecPublicKey, b.prefs.ecPublicKey)
        a.scans(b)
        b.scans(a)
        relays[2].goDown()
        relays[1].givesTwice = true

        // Five days ago, while the other phone was off.
        a.independentServers.clock = { System.currentTimeMillis() - 5 * Mailbox.DAY_MS }
        a.online()
        a.sendMessageInThread(a.threadWith(b), "first secret")
        a.sendMessageInThread(a.threadWith(b), "second secret")
        assertEquals("not sent before a relay has it", "QUEUED", a.statusOf(b, "first secret"))
        until("on its way") { a.statusOf(b, "first secret") == "RELAYED" && a.statusOf(b, "second secret") == "RELAYED" }
        assertEquals(emptyList<String>(), b.allIncomingDms())

        // Now the other phone comes back, and the first one goes on in the present.
        b.online()
        until("both arrived") { b.allIncomingDms().size >= 2 }
        assertEquals(setOf("first secret", "second secret"), b.allIncomingDms().toSet())
        a.online(false)
        a.independentServers.clock = { System.currentTimeMillis() }
        a.online()
        until("the receipts came back") { a.statusOf(b, "first secret") == "RECEIVED" && a.statusOf(b, "second secret") == "RECEIVED" }

        b.sendMessageInThread(b.threadWith(a), "answer secret")
        until("answered") { a.allIncomingDms() == listOf("answer secret") }
        until("confirmed") { b.statusOf(a, "answer secret") == "RECEIVED" }

        // The second app ends and starts again. A message is written while it is away.
        b.end()
        a.sendMessageInThread(a.threadWith(b), "third secret")
        until("stored") { a.statusOf(b, "third secret") == "RELAYED" }
        b = open(secondApp)
        b.online()
        until("third arrived") { "third secret" in b.allIncomingDms() }
        until("third confirmed") { a.statusOf(b, "third secret") == "RECEIVED" }

        attack(a, b)
        b.sendMessageInThread(b.threadWith(a), "last secret")
        until("still works") { "last secret" in a.allIncomingDms() }
        until("still confirmed") { b.statusOf(a, "last secret") == "RECEIVED" }
        assertEquals(listOf("first secret", "second secret", "third secret"), b.allIncomingDms().sorted())
        assertEquals(listOf("answer secret", "last secret"), a.allIncomingDms().sorted())

        // What the relays were ever told.
        val told = relays.flatMap { it.received }.joinToString("\n")
        for (vm in listOf(a, b)) {
            for (word in listOf(vm.prefs.nodeId.removePrefix("0x"), vm.prefs.ecPublicKey, vm.prefs.operatorCallsign, "secret", "PMDR3", "PKT#")) {
                assertFalse("$word is visible", word.isNotBlank() && told.contains(word, ignoreCase = true))
            }
        }
    }

    /** A third party that sees all a relay has: posts it again in new events, changes it, and writes under the same tags. */
    private fun attack(a: MeshViewModel, b: MeshViewModel) {
        val random = SecureRandom()
        val keys = TacticalE2eeManager.generateKeyPair()
        val now = System.currentTimeMillis() / 1000
        for (event in relays[0].stored.toList()) {
            val tags = listOf(listOf("x", event.tag("x")!!))
            for (vm in listOf(a, b)) {
                val box = Mailbox.of(
                    TacticalE2eeManager.computeEcdhSharedSecret(keys.privateKeyBase64, vm.prefs.ecPublicKey), keys.publicKeyBase64,
                    Mailbox.dayOf(System.currentTimeMillis())
                )
                assertEquals("a stranger reads nothing", null, box.open(event.content))
                relays[0].post(NostrEvent.create(now, event.kind, tags, box.seal("{\"v\":1}".toByteArray(), random)!!, random))
            }
            relays[0].post(NostrEvent.create(now, event.kind, tags, event.content, random))
            relays[0].post(NostrEvent.create(now, event.kind, tags, event.content.reversed(), random))
        }
        relays.take(2).forEach { it.replayAll() }
        repeat(20) { idle(); Thread.sleep(50) }
    }

    @Test
    fun `without the switch nothing changes and nothing connects`() {
        val a = open(firstApp)
        val b = open(secondApp)
        a.scans(b)
        a.onServersAction(ServersAction.SetEnabled(false))
        a.online()
        a.sendMessageInThread(a.threadWith(b), "as before")
        assertEquals("SENT", a.statusOf(b, "as before"))
        repeat(10) { idle(); Thread.sleep(50) }
        assertEquals(0, relays.sumOf { it.connections.get() })
    }

    @Test
    fun `the emergency wipe ends the connections and clears what waits`() {
        val a = open(firstApp)
        val b = open(secondApp)
        a.scans(b)
        a.online()
        a.sendMessageInThread(a.threadWith(b), "x")
        until("stored") { relays.all { it.stored.isNotEmpty() } }
        a.wipeForDuress()
        until("disconnected") { relays.all { it.openClients == 0 } }
        for (file in listOf("pulsemesh_servers", "pulsemesh_servers_data")) {
            assertEquals(emptyMap<String, Any>(), firstApp.getSharedPreferences(file, Context.MODE_PRIVATE).all)
        }
    }

    @Test
    fun `do not use the PulseMesh server means no traffic to it at all`() {
        val calls = AtomicInteger()
        val relay = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            try {
                while (true) relay.accept().also { calls.incrementAndGet() }.close()
            } catch (e: IOException) {
                // The test is over.
            }
        }
        val url = "http://127.0.0.1:${relay.localPort}"
        DevicePreferences.testRelayUrl = url
        val a = open(firstApp)
        a.setUsernameRelayUrl(url)
        a._uiState.update { it.copy(claimedUsername = "alpha_user") }
        a.prefs.accountAuthToken = "token"
        a.online()
        a.meshNetworkService.refreshInternetState()
        until("the relay is used before") { calls.get() > 0 }

        a.onServersAction(ServersAction.SetPulseMeshServerOff(true))
        assertEquals("", a.prefs.usernameRelayUrl)
        assertEquals("", a.uiState.value.usernameRelayUrl)
        Thread.sleep(500)
        val before = calls.get()
        // All the ways to it: a stale address in the state, a claim, a backup, an inbox message, a restart of the service.
        a._uiState.update { it.copy(usernameRelayUrl = url) }
        a.meshNetworkService.refreshInternetState()
        a.meshNetworkService.sendDirectPacketToUsername("bob_user", packet(phone(), "E2EE_DM", "PMDR3:x"), allowDirectSend = true)
        a.refreshSignedUsernameClaimIfNeeded()
        a.syncPendingUsernameHoldIfOnline()
        a.sendMessageInThread("channel_primary", "hello")
        repeat(60) { idle(); Thread.sleep(50) }
        assertEquals(before, calls.get())
        val refused = assertThrows(IOException::class.java) { NetworkGuard.requireNonLoopback(ServerSettings.PULSEMESH_HOST) }
        assertTrue(refused.message.orEmpty(), refused.message!!.contains("switched off"))
        // It stays that way after a restart, and turning the relay on by hand takes it back.
        assertEquals("", DevicePreferences(firstApp).usernameRelayUrl)
        a.setUsernameRelayUrl(url)
        assertEquals(url, a.prefs.usernameRelayUrl)
        until("used again") { calls.get() > before }
        relay.close()
    }
}
