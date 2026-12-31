// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.servers

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.service.servers.IndependentServers
import com.kostadinosk.pulsemesh.service.servers.Mailbox
import com.kostadinosk.pulsemesh.service.servers.NostrEvent
import com.kostadinosk.pulsemesh.service.servers.ServerContact
import com.kostadinosk.pulsemesh.service.servers.ServerLetter
import com.kostadinosk.pulsemesh.service.servers.ServerSettings
import com.kostadinosk.pulsemesh.service.servers.ServerState
import com.kostadinosk.pulsemesh.service.servers.serverUrlOrNull
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The independent servers without the rest of the app, against relays that are down, lie, lose, repeat, flood and send junk. */
@RunWith(RobolectricTestRunner::class)
class IndependentServersTest {
    private val day = Mailbox.DAY_MS
    private val base get() = ApplicationProvider.getApplicationContext<Application>()
    private val relays = List(3) { FakeRelay() }
    private val phones = CopyOnWriteArrayList<Phone>()
    private var number = 0

    /** One end: its keys and what the app around it would keep. */
    internal inner class Phone(name: String, val context: Application = SecondPhone(base, name)) : IndependentServers.App {
        var keys = TacticalE2eeManager.generateKeyPair()
        val id get() = TacticalE2eeManager.derive64BitNodeId(keys.publicKeyBase64)
        val friends = CopyOnWriteArrayList<Phone>()
        val waiting = ConcurrentHashMap<String, WireMeshPacket>()
        val got = CopyOnWriteArrayList<WireMeshPacket>()
        val accepted = CopyOnWriteArrayList<String>()
        val tooLarge = CopyOnWriteArrayList<String>()
        val again = CopyOnWriteArrayList<String>()
        val preKeys = CopyOnWriteArrayList<String>()
        @Volatile var isSaving = false
        @Volatile var clockShift = 0L
        lateinit var servers: IndependentServers

        fun start(urls: List<String> = relays.map { it.url }): Phone {
            ServerSettings(context).apply { this.servers = urls; isEnabled = true }
            servers = IndependentServers(context, this, { System.currentTimeMillis() + clockShift })
            phones += this
            return this
        }

        fun online(isOn: Boolean = true) = apply { servers.setInternet(isOn) }

        fun send(to: Phone, text: String, type: String = "E2EE_DM"): String {
            val packet = WireMeshPacket(
                packetId = "m${++number}", srcNodeId = id, srcCallsign = "Alpha", dstNodeId = to.id, type = type, payload = text,
                lat = 37.98, lng = 23.72, battery = 50, srcUsername = "alpha_user", timestamp = System.currentTimeMillis() + number
            )
            if (type == "E2EE_DM") waiting[packet.packetId] = packet
            servers.offer(packet)
            return packet.packetId
        }

        val texts get() = got.map { it.payload.removePrefix("PMDR3:") }

        override fun publicKey() = keys.publicKeyBase64
        override fun privateKeys() = listOf(keys.privateKeyBase64)
        override fun contacts() = friends.map { ServerContact(it.id, it.keys.publicKeyBase64) }
        override fun contactOf(id: String) = contacts().firstOrNull { it.id == id }
        override fun isWaiting(packetId: String) = waiting.containsKey(packetId)
        override fun waitingPackets() = waiting.values.toList()
        override fun preKey() = "prekey of $id"
        override fun onPreKey(contact: ServerContact, preKey: String) { preKeys += preKey }
        override fun encryptAgain(contact: ServerContact, packetId: String) { again += packetId }
        override fun onAccepted(packetId: String) { accepted += packetId }
        override fun onTooLarge(packetId: String) { tooLarge += packetId }
        override fun deliver(packet: WireMeshPacket) { got += packet }
        override fun savesPower() = isSaving
    }

    @After
    fun stop() {
        phones.forEach { it.servers.close() }
        relays.forEach { it.goDown() }
    }

    private fun pair(): Pair<Phone, Phone> {
        val a = Phone("a")
        val b = Phone("b")
        a.friends += b
        b.friends += a
        return a to b
    }

    private fun until(what: String, seconds: Int = 20, isTrue: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!isTrue()) {
            assertTrue("Not in time: $what", System.nanoTime() < end)
            Thread.sleep(20)
        }
    }

    private fun messagesAt(relay: FakeRelay) = relay.stored.size

    @Test
    fun `a message goes to three servers, arrives once and is sent only once a server has it`() {
        val (a, b) = pair()
        relays.forEach { it.goDown() }
        a.start().online()
        val id = a.send(b, "PMDR3:hello")
        until("tried") { a.servers.state.value.servers.all { it.state == ServerState.UNREACHABLE } }
        assertEquals(emptyList<String>(), a.accepted)

        relays.forEach { it.comeBack() }
        until("accepted") { id in a.accepted }
        until("three copies") { relays.all { r -> messagesAt(r) >= 2 } }
        relays.forEach { it.givesTwice = true }
        b.start().online()
        until("arrived") { b.texts == listOf("hello") }
        relays.forEach { it.replayAll() }
        Thread.sleep(500)
        assertEquals(listOf("hello"), b.texts)
        val packet = b.got.single()
        assertEquals(id, packet.packetId)
        assertEquals(a.id, packet.srcNodeId)
        assertEquals(a.keys.publicKeyBase64, packet.senderPubKey)
        assertNull(packet.lat)
        assertNull(packet.battery)
        assertEquals("", packet.srcUsername)
        assertTrue("the prekey came along", b.preKeys.contains("prekey of ${a.id}"))
    }

    @Test
    fun `a server sees neither who nor what`() {
        val (a, b) = pair()
        a.start().online()
        a.send(b, "PMDR3:the secret text")
        until("stored") { messagesAt(relays[0]) >= 2 }
        val all = relays.flatMap { it.received }.joinToString("\n")
        for (word in listOf("secret", "PMDR3", "Alpha", "alpha_user", "E2EE_DM", "37.98", "PulseMesh", "Android", a.id.drop(2), b.id.drop(2), a.keys.publicKeyBase64, b.keys.publicKeyBase64)) {
            assertFalse("$word is visible", all.contains(word, ignoreCase = true))
        }
        val events = relays[0].stored
        assertEquals("a new key for each event", events.size, events.map { it.pubkey }.toSet().size)
        val now = System.currentTimeMillis() / 1000
        assertTrue("the time is blurred into the past", events.all { it.createdAt in now - 6 * 3600 - 5..now })
        assertTrue(events.all { it.tag("expiration")!!.toLong() == it.createdAt + 9 * 86_400 })
    }

    @Test
    fun `nothing connects while the internet, the switch or the contacts are missing`() {
        val (a, b) = pair()
        a.start()
        a.send(b, "PMDR3:x")
        Thread.sleep(400)
        a.servers.setEnabled(false)
        a.online()
        Thread.sleep(400)
        a.friends.clear()
        a.servers.setEnabled(true)
        Thread.sleep(400)
        assertEquals(0, relays.sumOf { it.connections.get() })

        a.friends += b
        a.online()
        until("connected") { relays.all { it.openClients == 1 } }
        a.online(false)
        until("all closed") { relays.all { it.openClients == 0 } }
        val before = relays.sumOf { it.connections.get() }
        a.send(b, "PMDR3:y")
        Thread.sleep(2_500)
        assertEquals("no new connection", before, relays.sumOf { it.connections.get() })
    }

    @Test
    fun `only sealed packets for a contact leave`() {
        val (a, b) = pair()
        a.start().online()
        until("announced") { relays.all { messagesAt(it) == 1 } }
        fun packet(type: String, payload: String, dst: String = b.id, id: String = "p${++number}", group: String = "") = a.servers.offer(
            WireMeshPacket(packetId = id, srcNodeId = a.id, srcCallsign = "Alpha", dstNodeId = dst, type = type, payload = payload, groupId = group)
                .also { a.waiting[it.packetId] = it }
        )
        for (type in listOf("CHAT", "SOS", "SOS_CLEAR", "GPS_BEACON", "HEARTBEAT", "GROUP_CHAT", "GROUP_INVITE", "CALL_RING", "CALL_AUDIO", "FILE_CHUNK", "KEY_ANNOUNCE", "TYPING_START")) {
            packet(type, "PMDR3:x")
        }
        packet("E2EE_DM", "plain text")
        packet("E2EE_DM", "E2EE_ECDH_V2:x")
        packet("E2EE_DM", "PMDR2:x")
        packet("E2EE_DM", "PMDR3:x", dst = "ALL")
        packet("E2EE_DM", "PMDR3:x", dst = "0x1111222233334444")
        packet("MSG_CHANGE", "PMDR3:x", group = "g")
        packet("CHAT_ACK", "m1", id = "ack_m1_1_2")
        Thread.sleep(700)
        assertEquals("only the prekey of before", listOf(1, 1, 1), relays.map { messagesAt(it) })
        packet("CHAT_ACK", "m1", id = "ack_m1_1_2_p" + "ab".repeat(16))
        until("a proven receipt goes") { relays.all { messagesAt(it) == 2 } }
    }

    @Test
    fun `two servers that lose, refuse or say nothing do not stop a message`() {
        val (a, b) = pair()
        relays[0].isSilent = true
        relays[1].refuses = "blocked: no"
        b.start().online()
        a.start().online()
        val id = a.send(b, "PMDR3:one")
        until("arrived over the third") { b.texts == listOf("one") }
        until("accepted by it") { id in a.accepted }
        assertEquals(0, relays[1].stored.size)
        relays[1].refuses = null
    }

    @Test
    fun `a message without a receipt is sent again after a day, in case the server lost it`() {
        val (a, b) = pair()
        relays.forEach { it.losesEvents = true }
        a.start().online()
        val id = a.send(b, "PMDR3:lost")
        until("they said yes") { id in a.accepted }
        relays.forEach { it.losesEvents = false }
        a.servers.close()
        a.clockShift = day + 60_000
        a.start().online()
        b.clockShift = a.clockShift
        b.start().online()
        until("arrived") { "lost" in b.texts }
        assertFalse("stays while no receipt came", a.waiting.isEmpty())
    }

    @Test
    fun `after a week off everything comes in the order it was written, also from a server that shuffles and gives little`() {
        val (a, b) = pair()
        relays.forEach { it.pageSize = 7; it.isShuffling = true }
        a.clockShift = -6 * day
        a.start().online()
        val texts = (1..30).map { "t$it" }
        texts.forEach { a.send(b, "PMDR3:$it") }
        until("stored", 60) { relays.all { it.stored.size >= 31 } }
        b.start().online()
        until("all arrived", 60) { b.got.size >= 30 }
        assertEquals(texts, b.texts)
        // The app ends and starts again: nothing comes twice.
        Thread.sleep(1_500)
        b.servers.close()
        b.got.clear()
        b.start().online()
        until("connected") { b.servers.state.value.servers.all { it.state == ServerState.CONNECTED } }
        Thread.sleep(700)
        assertEquals(emptyList<String>(), b.texts)
    }

    @Test
    fun `what waits is still sent after the app was ended`() {
        val (a, b) = pair()
        relays.forEach { it.goDown() }
        a.start().online()
        a.servers.offer(WireMeshPacket("ack_m9_x_p" + "cd".repeat(16), a.id, "Alpha", b.id, "CHAT_ACK", "m9"))
        Thread.sleep(1_500)
        a.servers.close()
        relays.forEach { it.comeBack() }
        a.start().online()
        b.start().online()
        until("receipt arrived") { b.got.any { it.type == "CHAT_ACK" && it.payload == "m9" } }
    }

    @Test
    fun `a third party cannot read, inject, replay or change anything`() {
        val (a, b) = pair()
        val stranger = Phone("c")
        a.start().online()
        b.start().online()
        a.send(b, "PMDR3:real")
        until("arrived") { b.texts == listOf("real") }
        val seen = relays[0].stored.toList()
        val random = SecureRandom()
        val now = System.currentTimeMillis() / 1000
        val strangeSecret = TacticalE2eeManager.computeEcdhSharedSecret(stranger.keys.privateKeyBase64, b.keys.publicKeyBase64)
        for (event in seen) {
            // Reading with every key a stranger can make.
            for (offset in -1L..1L) assertNull(Mailbox.of(strangeSecret, a.keys.publicKeyBase64, Mailbox.dayOf(System.currentTimeMillis()) + offset).open(event.content))
            val tag = event.tag("x")!!
            // The same envelope in a new event, one with a changed byte, one of their own, and an event with a wrong signature.
            relays[0].post(NostrEvent.create(now, event.kind, listOf(listOf("x", tag)), event.content, random))
            val changed = event.content.replaceRange(30, 31, if (event.content[30] == 'A') "B" else "A")
            relays[0].post(NostrEvent.create(now, event.kind, listOf(listOf("x", tag)), changed, random))
            val own = Mailbox.of(strangeSecret, stranger.keys.publicKeyBase64, Mailbox.dayOf(System.currentTimeMillis()))
                .seal(ServerLetter.write(WireMeshPacket("evil", a.id, "Alpha", b.id, "E2EE_DM", "PMDR3:evil")).put("at", now * 1000).toString().toByteArray(), random)!!
            relays[0].post(NostrEvent.create(now, event.kind, listOf(listOf("x", tag)), own, random))
            relays[0].post(NostrEvent(event.id, event.pubkey, event.createdAt, event.kind, event.tags, own, event.sig))
        }
        a.send(b, "PMDR3:real2")
        until("goes on") { b.texts.contains("real2") }
        assertEquals(listOf("real", "real2"), b.texts)
        assertEquals("nothing of it came back to its sender", emptyList<String>(), a.texts)
    }

    @Test
    fun `a server that sends junk is left alone for an hour and holds nobody up`() {
        val (a, b) = pair()
        relays[0].junk = List(12) { "nonsense $it" }
        relays[1].junk = listOf("[".repeat(5_000), "[\"EVENT\",\"%SUB%\",{}]", "[\"EVENT\",\"other\",{\"kind\":1}]", "[\"OK\",5]", "[\"NOTICE\",\"[[[[[[[[\"]")
        b.start().online()
        until("noticed") { b.servers.state.value.servers.first().state == ServerState.MISBEHAVED }
        a.start().online()
        a.send(b, "PMDR3:still here")
        until("arrived") { "still here" in b.texts }
        val before = relays[0].connections.get()
        b.online(false)
        until("off") { b.servers.state.value.servers.all { it.state == null } }
        b.online()
        until("on") { b.servers.state.value.servers[2].state == ServerState.CONNECTED }
        until("a restart does not help it") { b.servers.state.value.servers.first().state == ServerState.MISBEHAVED }
        // Only the other phone may have asked it meanwhile.
        assertTrue(relays[0].connections.get() - before <= 1)
    }

    @Test
    fun `what a stranger posts under a tag is not blamed on an honest server`() {
        val (a, b) = pair()
        a.start(listOf(relays[0].url)).online()
        a.send(b, "PMDR3:one")
        until("stored") { relays[0].stored.size >= 2 }
        val real = relays[0].stored.first()
        val random = SecureRandom()
        val now = System.currentTimeMillis() / 1000
        val x = listOf("x", real.tag("x")!!)
        fun odd(tags: List<List<String>>, content: String = "AAAA", at: Long = now) = NostrEvent.create(at, real.kind, tags, content, random)
        fun post() = repeat(12) {
            relays[0].post(odd(listOf(x, listOf("expiration", "1")), at = now + 30 * 86_400))
            relays[0].post(odd(listOf(x), content = "A".repeat(Mailbox.MAX_CONTENT + 4)))
            relays[0].post(odd(listOf(x), content = "A".repeat(200_000)))
            relays[0].post(odd(listOf(x) + List(40) { listOf("t", "$it") }))
            relays[0].post(odd(listOf(x + List(20) { "v$it" })))
            relays[0].post(odd(listOf(listOf("x", "other"), x)))
            relays[0].post(odd(listOf(x, listOf("expiration", "1")), content = "\u0001 \" \uD83D"))
        }
        post()
        relays[0].pageSize = 20
        b.start(listOf(relays[0].url)).online()
        until("what was there arrived") { b.texts == listOf("one") }
        post()
        a.send(b, "PMDR3:two")
        until("what is new arrived") { b.texts == listOf("one", "two") }
        assertEquals(ServerState.CONNECTED, b.servers.state.value.servers.single().state)
        assertEquals("never connected anew", 2, relays[0].connections.get())
    }

    @Test
    fun `a stranger who fills one second does not hide what is older`() {
        val (a, b) = pair()
        a.start(listOf(relays[0].url)).online()
        a.send(b, "PMDR3:under it")
        until("stored") { relays[0].stored.size >= 2 }
        val real = relays[0].stored.first()
        val random = SecureRandom()
        val at = System.currentTimeMillis() / 1000 + 60
        relays[0].pageSize = 50
        repeat(300) { relays[0].stored += NostrEvent.create(at, real.kind, real.tags, "AAAA", random) }
        b.start(listOf(relays[0].url)).online()
        until("arrived") { b.texts == listOf("under it") }
        assertEquals(ServerState.CONNECTED, b.servers.state.value.servers.single().state)
    }

    @Test
    fun `a flood ends the connection`() {
        val (a, b) = pair()
        b.start(listOf(relays[0].url)).online()
        until("connected") { b.servers.state.value.servers.single().state == ServerState.CONNECTED }
        repeat(6_100) { relays[0].sendRaw("[\"NOTICE\",\"$it\"]") }
        until("cut") { b.servers.state.value.servers.single().state == ServerState.MISBEHAVED }
        until("closed") { relays[0].openClients == 0 }
        assertEquals(emptyList<String>(), a.accepted)
    }

    @Test
    fun `a frame that is too long ends the connection`() {
        val (_, b) = pair()
        b.start(listOf(relays[0].url)).online()
        until("connected") { b.servers.state.value.servers.single().state == ServerState.CONNECTED }
        relays[0].sendRaw("[\"NOTICE\",\"" + "x".repeat(3_000_000) + "\"]")
        until("cut") { b.servers.state.value.servers.single().state == ServerState.MISBEHAVED }
    }

    @Test
    fun `a server that never says it is done still delivers`() {
        val (a, b) = pair()
        a.start(listOf(relays[0].url)).online()
        a.send(b, "PMDR3:slow")
        until("stored") { relays[0].stored.size >= 2 }
        relays[0].neverEnds = true
        b.start(listOf(relays[0].url)).online()
        until("arrived", 40) { b.texts == listOf("slow") }
    }

    @Test
    fun `a message that is too large waits and says so`() {
        val (a, b) = pair()
        a.start().online()
        b.start().online()
        val id = a.send(b, "PMDR3:" + "x".repeat(50_000))
        until("said") { a.tooLarge == listOf(id) }
        val large = "y".repeat(40_000)
        a.send(b, "PMDR3:$large")
        until("the next step fits") { b.texts == listOf(large) }
        assertFalse(id in a.accepted)
        assertTrue("it still waits for another way", a.waiting.containsKey(id))
    }

    @Test
    fun `a message made without a signed prekey waits for one`() {
        val (a, b) = pair()
        a.start().online()
        val id = a.send(b, "PMDR2:weak")
        Thread.sleep(500)
        assertEquals(emptyList<String>(), a.accepted)
        b.start().online()
        until("made again") { a.again == listOf(id) }
        assertTrue(b.texts.isEmpty())
    }

    @Test
    fun `messages of someone who is no contact are not even asked for`() {
        val (a, b) = pair()
        a.start().online()
        a.send(b, "PMDR3:before")
        until("stored") { relays.all { it.stored.size >= 2 } }
        b.friends.clear()
        b.friends += Phone("d")
        b.start().online()
        until("connected") { b.servers.state.value.servers.all { it.state == ServerState.CONNECTED } }
        Thread.sleep(500)
        assertEquals(emptyList<String>(), b.texts)
    }

    @Test
    fun `saving power, it asks and leaves`() {
        val (a, b) = pair()
        a.start().online()
        a.send(b, "PMDR3:waiting")
        until("stored") { relays.all { it.stored.size >= 2 } }
        b.isSaving = true
        b.start().online()
        until("arrived") { b.texts == listOf("waiting") }
        until("rests") { b.servers.state.value.servers.all { it.state == ServerState.RESTING } }
        // Something to send wakes it.
        b.send(a, "PMDR3:answer")
        until("answered") { a.texts == listOf("answer") }
    }

    @Test
    fun `a wipe leaves nothing on the phone`() {
        val (a, b) = pair()
        a.start(relays.map { it.url } + "wss://mine.example.org").online()
        a.send(b, "PMDR3:x")
        until("stored") { relays.all { it.stored.size >= 2 } }
        Thread.sleep(1_500)
        val data = a.context.getSharedPreferences("pulsemesh_servers_data", 0)
        assertTrue(data.all.isNotEmpty())
        assertTrue("closed with the key of the phone", data.all.values.all { it.toString().startsWith("KSGCM1:") })
        a.servers.wipe(withSettings = true)
        assertEquals(emptyMap<String, Any>(), data.all)
        assertEquals(emptyMap<String, Any>(), a.context.getSharedPreferences("pulsemesh_servers", 0).all)
        until("disconnected") { relays.all { it.openClients == 0 } }
        until("the switch is back") { a.servers.state.value.isEnabled == ServerSettings.ENABLED_BY_DEFAULT }
        Thread.sleep(1_500)
        assertEquals("nothing is written afterwards", emptyMap<String, Any>(), data.all)
        // Who ruled out the PulseMesh server is not connected to it by a wipe.
        a.servers.setPulseMeshServerOff(true)
        a.servers.wipe(withSettings = true)
        assertTrue(ServerSettings(a.context).isPulseMeshServerOff)
    }

    @Test
    fun `the switch is off by default and addresses are checked`() {
        assertFalse(ServerSettings(SecondPhone(base, "fresh")).isEnabled)
        assertEquals("wss://relay.example.org", serverUrlOrNull(" WSS://Relay.Example.org/ "))
        assertEquals("wss://relay.example.org", serverUrlOrNull("relay.example.org:443"))
        assertEquals("wss://relay.example.org:7000/inbox", serverUrlOrNull("wss://relay.example.org:7000/inbox/"))
        for (bad in listOf("", "wss://", "http://a.org", "ws://a.org", "wss://user:pw@a.org", "wss://a.org:0", "wss://a.org:99999", "wss://a.org/x y", "wss://a.org/\r\nX: 1", "wss://nodots", "wss://${ServerSettings.PULSEMESH_HOST}")) {
            assertNull(bad, serverUrlOrNull(bad))
        }
        for (url in ServerSettings.DEFAULT_SERVERS) assertEquals(url, serverUrlOrNull(url))
        assertTrue(ServerSettings.DEFAULT_SERVERS.size >= ServerSettings.WANTED_COPIES)
    }
}
