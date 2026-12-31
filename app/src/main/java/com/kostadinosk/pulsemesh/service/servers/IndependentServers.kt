// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import android.content.Context
import android.util.Log
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.service.packetCopyKey
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** One row of the settings. [state] is null while nothing connects. */
data class ServerRow(val url: String, val state: ServerState?)

data class ServersUiState(
    val isEnabled: Boolean = false,
    val isPulseMeshServerOff: Boolean = false,
    /** False while the internet is off for the whole app. */
    val isInternetOn: Boolean = false,
    val hasContacts: Boolean = false,
    /** True if there are more contacts than can be asked for: the ones talked to last come first. */
    val isOverContactLimit: Boolean = false,
    val servers: List<ServerRow> = emptyList()
)

/**
 * Private messages between two contacts over servers of others (Nostr relays), with no server of PulseMesh.
 *
 * It carries only what [ServerLetter.fit] allows. Everything here runs on one thread, [work]; each server has threads of
 * its own, so that none can hold up another. See docs/INDEPENDENT_SERVERS.md.
 */
class IndependentServers internal constructor(
    context: Context, private val app: App, @Volatile internal var clock: () -> Long = System::currentTimeMillis
) {
    /** What this needs from the rest of the app. Called on threads of this class. */
    internal interface App {
        fun publicKey(): String
        /** The key in use first, then earlier ones: a contact may not know the new one yet. */
        fun privateKeys(): List<String>
        /** Contacts the user chose and may write to, the ones talked to last first. */
        fun contacts(): List<ServerContact>
        /** Null if [id] is no such contact. */
        fun contactOf(id: String): ServerContact?
        /** True while [packetId] still waits for its recipient. */
        fun isWaiting(packetId: String): Boolean
        /** Messages that wait for their recipients. */
        fun waitingPackets(): List<WireMeshPacket>
        fun preKey(): String
        /** The first signed prekey, or another one, of [contact]. */
        fun onPreKey(contact: ServerContact, preKey: String)
        /** Makes [packetId] again, now that there is a signed prekey for it. */
        fun encryptAgain(contact: ServerContact, packetId: String)
        fun onAccepted(packetId: String)
        fun onTooLarge(packetId: String)
        fun deliver(packet: WireMeshPacket)
        fun savesPower(): Boolean
    }

    val settings = ServerSettings(context).also { it.guard() }
    private val store = ServerStore(context)
    private val random = SecureRandom()
    private val work = executor("servers-work")
    private val delivery = executor("servers-delivery")
    private val _state = MutableStateFlow(ServersUiState())
    val state: StateFlow<ServersUiState> = _state.asStateFlow()

    private val links = ConcurrentHashMap<String, ServerLink>()
    private val blocked = ConcurrentHashMap<String, Long>()
    private val secrets = ConcurrentHashMap<String, ByteArray>()

    /** By key of the copy, in the order they came. */
    private val outbox = LinkedHashMap<String, OutgoingItem>()
    private val needPreKey = LinkedHashMap<String, String>()
    /** Messages that fit no server. They go another way. */
    private val tooLarge = HashSet<String>()
    private val seen = LinkedHashSet<String>()
    private val announced = HashMap<String, Pair<String, Long>>()
    private val cursors = HashMap<String, Pair<String, Long>>()

    /** What each server was given and has not answered: event ID to item and time. */
    private val inFlight = HashMap<String, LinkedHashMap<String, Pair<String, Long>>>()
    private val pausedUntilMs = HashMap<String, Long>()
    private val recent = HashMap<String, ArrayDeque<Long>>()

    @Volatile
    private var isAllowed = false

    @Volatile
    private var isClosed = false
    @Volatile
    private var planId = ""
    private var hasContacts = false
    private var isOverLimit = false
    private var isSaveDue = false
    private var isPumpDue = false

    /** Counts wipes: what was read from a server before one is not used after it. */
    @Volatile
    private var era = 0

    private val linkOwner = object : ServerLink.Owner {
        override fun nowMs() = clock()
        override fun plan(url: String) = synchronized(cursors) { cursors[url] }.let { makePlan(it) }
        override fun isKnownContent(hash: String) = synchronized(seen) { hash in seen }
        override fun onEnvelopes(envelopes: List<OpenedEnvelope>) = receive(envelopes)
        override fun onAnswer(url: String, eventId: String, isAccepted: Boolean, reason: String) =
            post { answered(url, eventId, isAccepted, reason) }
        override fun onReady(url: String) = post { inFlight.remove(url); pump() }
        override fun onLost(url: String) = post { inFlight.remove(url) }
        override fun onRead(url: String, planId: String, upToMs: Long) {
            // After what was read has been handed over, so that nothing is skipped if the app ends in between.
            val readIn = era
            post(delivery) {
                post {
                    if (era == readIn) synchronized(cursors) { cursors[url] = planId to upToMs }
                    saveSoon()
                }
            }
        }
        override fun onState() = publishState()
        override fun mayRest(url: String) = app.savesPower() && !hasWork(url)
        override fun blockedUntilMs(url: String) = blocked[url] ?: 0L
        override fun block(url: String, untilMs: Long) { blocked[url] = untilMs }
    }

    init {
        publishState()
        post { load() }
        work.scheduleWithFixedDelay({ guarded { tick() } }, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS)
    }

    private fun executor(name: String) = ScheduledThreadPoolExecutor(1) { Thread(it, name).apply { isDaemon = true } }

    private fun guarded(task: () -> Unit) {
        try {
            task()
        } catch (e: Exception) {
            // One failed step must not end the clock of all later ones.
            Log.w(TAG, "Step failed: ${e.javaClass.name}")
        }
    }

    private fun post(on: ScheduledThreadPoolExecutor = work, task: () -> Unit) {
        try {
            on.execute { guarded(task) }
        } catch (e: RejectedExecutionException) {
            Log.d(TAG, "Closed already")
        }
    }

    // --- Switches ---------------------------------------------------------------------------------

    /** The internet switch of the app, or its automatic pause. */
    fun setInternet(isOn: Boolean) {
        isAllowed = isOn
        post { apply() }
    }

    fun setEnabled(isOn: Boolean) {
        settings.isEnabled = isOn
        post { apply() }
    }

    /** False if [text] is no address of a server, is on the list, or the list is full. */
    fun addServer(text: String): Boolean {
        val url = ServerAddress.parse(text)?.url ?: return false
        val known = settings.servers
        if (url in known || known.size >= ServerSettings.MAX_SERVERS) return false
        settings.servers = known + url
        post { apply() }
        return true
    }

    fun removeServer(url: String) {
        settings.servers = settings.servers - url
        post { apply() }
    }

    /** Only stores and guards. The caller also restarts what talks to the relay. */
    fun setPulseMeshServerOff(isOff: Boolean) {
        settings.isPulseMeshServerOff = isOff
        publishState()
    }

    /** True while the switch and the internet are on. */
    val isOn: Boolean get() = settings.isEnabled && isAllowed

    /** The app ends. */
    fun close() {
        isClosed = true
        links.values.forEach { it.stop() }
        post {
            links.clear()
            if (isSaveDue) save()
            work.shutdownNow()
            delivery.shutdownNow()
        }
    }

    /** For the emergency wipe and a deleted account. Returns once nothing is left on the phone. */
    fun wipe(withSettings: Boolean) {
        era++
        links.values.forEach { it.stop() }
        if (withSettings) settings.wipe()
        val done = java.util.concurrent.CountDownLatch(1)
        post {
            try {
                links.values.forEach { it.stop() }
                links.clear()
                outbox.clear()
                needPreKey.clear()
                tooLarge.clear()
                announced.clear()
                inFlight.clear()
                recent.clear()
                secrets.clear()
                blocked.clear()
                synchronized(seen) { seen.clear() }
                synchronized(cursors) { cursors.clear() }
                isSaveDue = false
                planId = ""
                store.wipe()
            } finally {
                done.countDown()
            }
            apply()
        }
        if (!done.await(WIPE_WAIT_MS, TimeUnit.MILLISECONDS)) store.wipe()
    }

    private fun shouldRun() = !isClosed && isAllowed && settings.isEnabled

    private fun apply() {
        if (shouldRun()) refreshPlan()
        val wanted = if (shouldRun() && hasContacts) settings.servers.mapNotNull { ServerAddress.parse(it) }.associateBy { it.url } else emptyMap()
        links.keys.filter { it !in wanted }.forEach { url ->
            links.remove(url)?.stop()
            inFlight.remove(url)
        }
        for ((url, address) in wanted) links.computeIfAbsent(url) { ServerLink(address, linkOwner, random).also { it.start() } }
        if (shouldRun()) {
            offerWaiting()
            announcePreKey()
            pump()
        }
        publishState()
    }

    private fun publishState() {
        _state.value = ServersUiState(
            isEnabled = settings.isEnabled, isPulseMeshServerOff = settings.isPulseMeshServerOff, isInternetOn = isAllowed,
            hasContacts = hasContacts, isOverContactLimit = isOverLimit,
            servers = settings.servers.map { ServerRow(it, links[it]?.state) }
        )
    }

    private fun tick() {
        if (!shouldRun()) return
        val before = planId
        refreshPlan()
        if (before != planId || links.isEmpty() && hasContacts) {
            links.values.forEach { it.restart() }
            apply()
            return
        }
        offerWaiting()
        announcePreKey()
        pump()
        if (!app.savesPower()) links.values.forEach { it.wake() }
    }

    // --- Mailboxes --------------------------------------------------------------------------------

    private fun secretWith(privateKey: String, contact: ServerContact): ByteArray? =
        secrets[contact.key + privateKey] ?: try {
            TacticalE2eeManager.computeEcdhSharedSecret(privateKey, contact.key).also { secrets[contact.key + privateKey] = it }
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }

    /** What this phone reads: who its contacts are, with which keys, and which quarter of the day it is. */
    private fun refreshPlan() {
        val contacts = app.contacts()
        val keys = app.privateKeys()
        hasContacts = contacts.isNotEmpty()
        isOverLimit = contacts.size > MAX_BOXES / DAYS.count()
        val text = contacts.take(MAX_BOXES).map { it.key }.sorted().joinToString("|") + keys.joinToString("|")
        planId = sha256(text.toByteArray(Charsets.UTF_8)).copyOf(8).toHex() + "@" + clock() / (Mailbox.DAY_MS / 4)
    }

    private fun makePlan(cursor: Pair<String, Long>?): SyncPlan {
        val now = clock()
        val id = planId
        val boxes = LinkedHashMap<String, Pair<ServerContact, Mailbox>>()
        val contacts = app.contacts()
        for (key in app.privateKeys()) for (contact in contacts) {
            if (boxes.size + DAYS.count() > MAX_BOXES) break
            val secret = secretWith(key, contact) ?: continue
            for (offset in DAYS) Mailbox.of(secret, contact.key, Mailbox.dayOf(now) + offset).let { boxes[it.tag] = contact to it }
        }
        val all = now - KEEP_MS
        // With the same contacts it goes on where it was, with room for clocks that are off and for blurred times.
        val isSame = cursor != null && cursor.first.substringBefore('@') == id.substringBefore('@')
        val since = if (isSame) maxOf(all, minOf(cursor!!.second, now) - OVERLAP_MS) else all
        return SyncPlan(id, since / 1000, boxes)
    }

    // --- Receiving --------------------------------------------------------------------------------

    private fun receive(envelopes: List<OpenedEnvelope>) {
        val readIn = era
        post(delivery) {
            for (envelope in envelopes) {
                if (era != readIn || isClosed) return@post
                if (synchronized(seen) { envelope.contentHash in seen }) continue
                hand(envelope)
                if (era != readIn) return@post
                synchronized(seen) {
                    seen += envelope.contentHash
                    while (seen.size > MAX_SEEN) seen.remove(seen.first())
                }
                post { saveSoon() }
            }
        }
    }

    private fun hand(envelope: OpenedEnvelope) {
        val contact = envelope.contact
        // Asked again: the user may have removed them, or their key changed, since the mailbox was read.
        val known = app.contacts().filter { it.key == contact.key }
        if (known.isEmpty()) return
        val letter = envelope.inner
        if (letter.preKey.isNotBlank()) {
            app.onPreKey(contact, letter.preKey)
            post { retryNeedingPreKey(contact) }
        }
        if (letter.packet.type == ServerLetter.TYPE_PREKEY) return
        slowDown(contact)
        // The envelope proves who sent this. What the packet says about its source may only choose between their own IDs.
        val claimed = letter.packet.srcNodeId
        val source = known.firstOrNull { PeerKeyPolicy.sameId(claimed, it.id) }?.id
            ?: claimed.takeIf { PeerKeyPolicy.certifies(it, contact.key) } ?: contact.id
        app.deliver(letter.packet.copy(srcNodeId = source, senderPubKey = contact.key))
    }

    /** The app drops what comes from one source too fast. After days without a connection much comes at once. */
    private fun slowDown(contact: ServerContact) {
        val times = recent.getOrPut(contact.key) { ArrayDeque() }
        while (true) {
            val now = System.nanoTime() / 1_000_000
            while (times.isNotEmpty() && now - times.first() > PACE_WINDOW_MS) times.removeFirst()
            if (times.size < PACE_COUNT) {
                times.addLast(now)
                return
            }
            Thread.sleep(PACE_WINDOW_MS - (now - times.first()) + 1)
        }
    }

    // --- Sending ----------------------------------------------------------------------------------

    /** Every packet this phone sends comes by here. Most are not for servers. */
    fun offer(packet: WireMeshPacket) {
        if (!settings.isEnabled || isClosed) return
        val fit = ServerLetter.fit(packet)
        if (fit == ServerLetter.Fit.NOT_FOR_SERVERS) return
        post { take(packet, fit) }
    }

    private fun take(packet: WireMeshPacket, fit: ServerLetter.Fit) {
        val contact = app.contactOf(packet.dstNodeId) ?: return
        if (fit == ServerLetter.Fit.NEEDS_PREKEY) {
            if (packet.type == "E2EE_DM" && needPreKey.size < MAX_NEED_PREKEY) needPreKey[packet.packetId] = contact.key
            return
        }
        val key = when (packet.type) {
            // The ID of a receipt has the time in it: a second one for the same message says nothing new.
            "CHAT_ACK", "CHAT_READ" -> "${packet.type}|${packet.payload}|${contact.key}|${packet.packetId.takeLast(32)}"
            "KEY_RESYNC" -> "${packet.type}|${packet.payload}|${contact.key}"
            else -> packetCopyKey(packet)
        }
        val now = clock()
        val old = outbox[key]
        if (old != null) {
            // Asked for again, long after it went out: the first one may be lost.
            if (packet.type != "E2EE_DM" && old.acceptedAtMs > 0 && now - old.acceptedAtMs > RECEIPT_AGAIN_MS) old.accepted.clear()
            pump()
            return
        }
        val letter = ServerLetter.write(packet)
        if (letter.toString().toByteArray(Charsets.UTF_8).size > MAX_LETTER) {
            if (packet.type == "E2EE_DM" && tooLarge.add(packet.packetId)) app.onTooLarge(packet.packetId)
            return
        }
        // Encrypted anew under the same ID: only the newer one can be opened now.
        if (packet.type == "E2EE_DM") outbox.values.removeAll { it.type == packet.type && it.packetId == packet.packetId }
        makeRoom()
        outbox[key] = OutgoingItem(key, packet.packetId, packet.type, contact, letter, now)
        saveSoon()
        // Someone who was only just added is not in the mailboxes yet.
        if (shouldRun() && links.isEmpty()) apply() else pump()
    }

    private fun makeRoom() {
        while (outbox.size >= MAX_OUTBOX) {
            val others = outbox.values.filter { it.type != "E2EE_DM" }
            val first = others.firstOrNull { it.accepted.size >= minOf(ServerSettings.WANTED_COPIES, settings.servers.size) } ?: others.firstOrNull() ?: outbox.values.first()
            outbox.remove(first.key)
        }
    }

    /** Messages from before the switch was turned on, or that made room for others. */
    private fun offerWaiting() {
        app.waitingPackets().forEach { packet ->
            val fit = ServerLetter.fit(packet)
            val isHere = packetCopyKey(packet) in outbox || packet.packetId in needPreKey || packet.packetId in tooLarge
            if (fit != ServerLetter.Fit.NOT_FOR_SERVERS && !isHere) take(packet, fit)
        }
    }

    private fun retryNeedingPreKey(contact: ServerContact) {
        needPreKey.filterValues { it == contact.key }.keys.toList().forEach { id ->
            needPreKey.remove(id)
            if (app.isWaiting(id)) app.encryptAgain(contact, id)
        }
    }

    /** Tells contacts which signed prekey to use, before the last one they know is gone. */
    private fun announcePreKey() {
        val preKey = app.preKey().ifBlank { return }
        val mark = sha256(preKey.toByteArray(Charsets.UTF_8)).copyOf(8).toHex()
        val now = clock()
        for (contact in app.contacts().take(MAX_BOXES / DAYS.count())) {
            val last = announced[contact.key]
            if (last != null && last.first == mark && now - last.second < PREKEY_AGAIN_MS) continue
            announced[contact.key] = mark to now
            val packet = WireMeshPacket(
                packetId = "spk_$mark", srcNodeId = "", srcCallsign = "", dstNodeId = contact.id, type = ServerLetter.TYPE_PREKEY,
                payload = "", timestamp = now
            )
            val key = "${packet.type}|${contact.key}"
            makeRoom()
            outbox[key] = OutgoingItem(key, packet.packetId, packet.type, contact, ServerLetter.write(packet), now)
            saveSoon()
        }
    }

    /** True once nothing more has to be done for [item]. */
    private fun isOver(item: OutgoingItem, now: Long): Boolean {
        if (now - item.sinceMs > KEEP_ITEM_MS) return true
        // Delivered another way, deleted, or too old for the app's own queue.
        if (item.type == "E2EE_DM" && !app.isWaiting(item.packetId)) return true
        // Their key changed, or the user removed them.
        return app.contactOf(item.contact.id)?.key != item.contact.key
    }

    @Volatile
    private var busyServers: Set<String> = emptySet()

    private fun hasWork(url: String) = url in busyServers

    private fun pump() {
        val now = clock()
        if (outbox.values.removeAll { isOver(it, now) }) saveSoon()
        if (!shouldRun()) return
        val busy = HashSet<String>()
        for (item in outbox.values) {
            if (item.type == "E2EE_DM" && item.acceptedAtMs > 0 && now - item.acceptedAtMs > MESSAGE_AGAIN_MS) {
                // No receipt for a day. A server can say yes and lose it, or the receipt is lost.
                item.accepted.clear()
                item.acceptedAtMs = 0
                item.event = null
            }
        }
        for ((url, link) in links) {
            val given = inFlight.getOrPut(url) { LinkedHashMap() }
            if (given.values.any { now - it.second > ANSWER_MS }) {
                given.clear()
                link.drop()
                continue
            }
            for (item in outbox.values) {
                // Every server is tried, however many have it: the contact may share only one of them with this phone.
                if (url in item.accepted || (item.refusedUntilMs[url] ?: 0L) > now) continue
                busy += url
                if (given.size >= MAX_IN_FLIGHT || !link.isReady || (pausedUntilMs[url] ?: 0L) > now) break
                val event = eventFor(item, now) ?: continue
                if (event.id in given) continue
                if (!link.publish(event)) break
                given[event.id] = item.key to now
            }
        }
        busyServers = busy
        busy.forEach { links[it]?.wake() }
        if (!isPumpDue && inFlight.values.any { it.isNotEmpty() }) {
            isPumpDue = true
            work.schedule({ guarded { isPumpDue = false; pump() } }, ANSWER_MS + 500, TimeUnit.MILLISECONDS)
        }
    }

    private fun eventFor(item: OutgoingItem, now: Long): NostrEvent? {
        item.event?.takeIf { now - item.eventAtMs in 0..EVENT_FRESH_MS }?.let { return it }
        val secret = secretWith(app.privateKeys().firstOrNull() ?: return null, item.contact) ?: return null
        val box = Mailbox.of(secret, app.publicKey(), Mailbox.dayOf(now))
        val letter = JSONObject(item.letter.toString()).put("at", now)
        if (item.type != "CHAT_ACK" && item.type != "CHAT_READ") letter.put("k", app.preKey())
        val content = box.seal(letter.toString().toByteArray(Charsets.UTF_8), random) ?: return null
        // The time that a server sees is up to six hours early. It may not be late: many refuse that.
        val createdAt = now / 1000 - random.nextInt(BLUR_SEC)
        val tags = listOf(listOf(MAILBOX_TAG, box.tag), listOf("expiration", (createdAt + KEEP_MS / 1000).toString()))
        return NostrEvent.create(createdAt, SERVER_EVENT_KIND, tags, content, random).also {
            item.event = it
            item.eventAtMs = now
        }
    }

    private fun answered(url: String, eventId: String, isAccepted: Boolean, reason: String) {
        // Only for something this server was given: an answer cannot be made up in advance.
        val key = inFlight[url]?.remove(eventId)?.first ?: return
        val item = outbox[key]
        val now = clock()
        if (item != null) {
            if (isAccepted || reason.startsWith("duplicate")) {
                item.accepted += url
                item.refusedUntilMs.remove(url)
                item.acceptedAtMs = now
                saveSoon()
                if (item.type == "E2EE_DM") app.onAccepted(item.packetId)
            } else if (reason.startsWith("rate-limited")) {
                pausedUntilMs[url] = now + RATE_PAUSE_MS
            } else {
                item.refusedUntilMs[url] = now + REFUSED_AGAIN_MS
            }
        }
        pump()
    }

    // --- Storage ----------------------------------------------------------------------------------

    private fun load() {
        val out = store.read("outbox")
        out.optJSONArray("items")?.let { items ->
            for (i in 0 until items.length()) items.optJSONObject(i)?.let { OutgoingItem.parse(it) }?.let { outbox[it.key] = it }
        }
        out.optJSONObject("needPreKey")?.let { ids -> ids.keys().forEach { needPreKey[it] = ids.optString(it) } }
        val read = store.read("read")
        synchronized(seen) { read.optString("seen").split(' ').filterTo(seen) { it.isNotBlank() } }
        read.optJSONObject("cursors")?.let { all ->
            synchronized(cursors) { all.keys().forEach { url -> cursors[url] = all.getJSONObject(url).let { it.optString("plan") to it.optLong("at") } } }
        }
        read.optJSONObject("announced")?.let { all ->
            all.keys().forEach { key -> announced[key] = all.getJSONObject(key).let { it.optString("mark") to it.optLong("at") } }
        }
    }

    private fun saveSoon() {
        if (isSaveDue) return
        isSaveDue = true
        work.schedule({ guarded { if (isSaveDue) save() } }, SAVE_DELAY_MS, TimeUnit.MILLISECONDS)
    }

    private fun save() {
        isSaveDue = false
        val items = org.json.JSONArray().apply { outbox.values.forEach { put(it.toJson()) } }
        store.write("outbox", JSONObject().put("items", items).put("needPreKey", JSONObject(needPreKey as Map<*, *>)))
        fun pairs(from: Map<String, Pair<String, Long>>, name: String) = JSONObject().apply {
            from.forEach { (key, value) -> put(key, JSONObject().put(name, value.first).put("at", value.second)) }
        }
        val hashes = synchronized(seen) { seen.joinToString(" ") }
        val read = JSONObject().put("seen", hashes).put("announced", pairs(announced, "mark"))
        synchronized(cursors) { read.put("cursors", pairs(cursors, "plan")) }
        store.write("read", read)
    }

    companion object {
        private const val TAG = "IndependentServers"
        private const val HOUR_MS = 3_600_000L

        /** A phone that was off for a week, and clocks that are a day apart. */
        private val DAYS = -8L..1L
        private const val KEEP_MS = 9 * Mailbox.DAY_MS
        private const val OVERLAP_MS = 32 * HOUR_MS
        private const val BLUR_SEC = 6 * 3600
        private const val MAX_BOXES = 1_500
        private const val MAX_SEEN = 5_000
        private const val MAX_OUTBOX = 300
        private const val MAX_NEED_PREKEY = 200
        private const val MAX_IN_FLIGHT = 8

        /** Room for the prekey and the time, which are added when it goes out. */
        private val MAX_LETTER = Mailbox.STEPS.last() - 1_024
        private const val TICK_MS = 60_000L
        private const val ANSWER_MS = 25_000L
        private const val EVENT_FRESH_MS = HOUR_MS
        private const val MESSAGE_AGAIN_MS = 24 * HOUR_MS
        private const val RECEIPT_AGAIN_MS = 12 * HOUR_MS
        private const val REFUSED_AGAIN_MS = HOUR_MS
        private const val RATE_PAUSE_MS = 60_000L
        private const val KEEP_ITEM_MS = 7 * Mailbox.DAY_MS
        private const val PREKEY_AGAIN_MS = 6 * Mailbox.DAY_MS
        private const val SAVE_DELAY_MS = 1_000L
        private const val WIPE_WAIT_MS = 3_000L
        private const val PACE_WINDOW_MS = 10_500L
        private const val PACE_COUNT = 12
    }
}
