// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** The kind of the events this app makes: a number of the range that servers store (NIP-01), not used by another app we know. */
internal const val SERVER_EVENT_KIND = 4477
internal const val MAILBOX_TAG = "x"

/** An envelope that a contact made: it was in their mailbox, signed, and opened with the key of that mailbox. */
internal class OpenedEnvelope(val contact: ServerContact, val contentHash: String, val inner: ServerLetter)

/** What to ask a server for. [mailboxes]: by tag. A new [id] says that something in it changed. */
internal class SyncPlan(val id: String, val sinceSec: Long, val mailboxes: Map<String, Pair<ServerContact, Mailbox>>)

enum class ServerState { CONNECTING, CONNECTED, RESTING, UNREACHABLE, REFUSES, MISBEHAVED }

/**
 * The connection to one server: keeps it open, asks for the mailboxes and checks what comes. The server is not
 * trusted: it can be slow, lie, repeat, reorder, flood or send junk, and then only loses its own connection.
 */
internal class ServerLink(private val address: ServerAddress, private val owner: Owner, private val random: SecureRandom) {
    interface Owner {
        fun nowMs(): Long
        fun plan(url: String): SyncPlan
        fun isKnownContent(hash: String): Boolean
        fun onEnvelopes(envelopes: List<OpenedEnvelope>)
        fun onAnswer(url: String, eventId: String, isAccepted: Boolean, reason: String)
        fun onReady(url: String)
        fun onLost(url: String)
        /** All that [planId] asks for was read up to [upToMs]. */
        fun onRead(url: String, planId: String, upToMs: Long)
        fun onState()
        /** True if the phone saves power and nothing waits to be sent. */
        fun mayRest(url: String): Boolean
        fun blockedUntilMs(url: String): Long
        fun block(url: String, untilMs: Long)
    }

    val url = address.url

    @Volatile
    var state = ServerState.CONNECTING
        private set(value) {
            if (field == value) return
            field = value
            owner.onState()
        }

    @Volatile
    private var isStopped = false

    @Volatile
    private var isRestarting = false

    @Volatile
    private var session: Session? = null
    private val pause = Object()
    private val thread = Thread({ run() }, "server-link").apply { isDaemon = true }

    val isReady: Boolean get() = session?.isReady == true

    fun start() = thread.start()

    fun stop() {
        isStopped = true
        session?.close()
        wake()
    }

    /** Connects anew, for a changed plan. */
    fun restart() {
        isRestarting = true
        session?.close()
        wake()
    }

    /** Ends a rest, because there is something to send. A server that failed keeps its waiting time. */
    fun wake() = synchronized(pause) { pause.notifyAll() }

    /** False if this cannot go out now. */
    fun publish(event: NostrEvent): Boolean = session?.takeIf { it.isReady }?.queue("[\"EVENT\",${event.toJson()}]") == true

    /** The server did not answer in time. */
    fun drop() {
        session?.close()
    }

    private fun run() {
        var backoffMs = FIRST_BACKOFF_MS
        while (!isStopped) {
            val blockedMs = owner.blockedUntilMs(url) - owner.nowMs()
            if (blockedMs > 0) {
                state = ServerState.MISBEHAVED
                rest(minOf(blockedMs, BLOCK_MS)) { isStopped }
                continue
            }
            isRestarting = false
            if (state != ServerState.UNREACHABLE) state = ServerState.CONNECTING
            val current = Session()
            session = current
            // Stopped between the check above and now: the session was not there to be closed.
            if (isStopped) break
            val end = current.run()
            session = null
            owner.onLost(url)
            if (isStopped) break
            when (end) {
                End.RESTED -> {
                    backoffMs = FIRST_BACKOFF_MS
                    state = ServerState.RESTING
                    rest(REST_MS) { isStopped || isRestarting || !owner.mayRest(url) }
                }
                End.MISBEHAVED -> owner.block(url, owner.nowMs() + BLOCK_MS)
                End.LOST -> if (!isRestarting) {
                    if (current.livedMs() > STABLE_MS) backoffMs = FIRST_BACKOFF_MS
                    if (state != ServerState.REFUSES) state = ServerState.UNREACHABLE
                    rest(backoffMs + random.nextInt((backoffMs / 2).toInt())) { isStopped || isRestarting }
                    backoffMs = minOf(backoffMs * 2, MAX_BACKOFF_MS)
                }
            }
        }
    }

    private fun rest(ms: Long, isOver: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        synchronized(pause) {
            while (!isOver()) {
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) return
                pause.wait(left)
            }
        }
    }

    private enum class End { LOST, RESTED, MISBEHAVED }

    /**
     * The mailboxes of one filter. A server gives the newest first and only so many, so older ones are asked for until
     * there is nothing new. [subscription] is what is being read now; the live one stays open for what comes later.
     */
    private class Chunk(val tags: List<String>, val live: String) {
        var subscription = live
        var pages = 0
        var isDone = false
        var hasNew = false
        /** How many events this page gave, also known ones. */
        var given = 0
        /** True if this page starts before a second that was read. */
        var isPastSecond = false
        var oldestSec = Long.MAX_VALUE
    }

    private inner class Session {
        private val connection = ServerSocketConnection(address, random)
        private val outgoing = LinkedBlockingQueue<String>(MAX_QUEUE)
        private val startedNs = System.nanoTime()
        private val startedAtMs = owner.nowMs()
        private lateinit var plan: SyncPlan
        private val chunks = HashMap<String, Chunk>()
        private val closed = HashSet<String>()
        private val handled = HashSet<String>()
        private val waiting = ArrayList<OpenedEnvelope>()
        private var isSynced = false
        /** True if the server kept something back, so that what it gave is not all. */
        private var isIncomplete = false
        private var badCount = 0
        private var messages = 0
        private var bytes = 0L
        private var windowNs = startedNs
        private var lastHeardMs = startedAtMs

        @Volatile
        private var isClosed = false

        @Volatile
        var isReady = false
            private set

        fun livedMs() = if (isSynced) (System.nanoTime() - startedNs) / 1_000_000 else 0

        fun close() {
            isClosed = true
            connection.close()
        }

        fun queue(text: String) = outgoing.offer(text)

        fun run(): End {
            var writer: Thread? = null
            try {
                connection.open()
                plan = owner.plan(url)
                writer = Thread({ write() }, "server-writer").apply { isDaemon = true; start() }
                subscribe()
                isReady = true
                if (state != ServerState.REFUSES) state = ServerState.CONNECTED
                owner.onReady(url)
                return listen()
            } catch (e: ServerSocketConnection.Misbehaved) {
                return End.MISBEHAVED
            } catch (e: IOException) {
                return End.LOST
            } catch (e: RuntimeException) {
                // Android's TLS and DNS code also fails this way. The server gets no second look for it now.
                android.util.Log.w("ServerLink", "Connection ended: ${e.javaClass.name}")
                return End.LOST
            } finally {
                isReady = false
                close()
                writer?.interrupt()
                deliver()
                if (isSynced && !isIncomplete) owner.onRead(url, plan.id, lastHeardMs)
            }
        }

        /** On its own thread: a server that does not read must hold up nothing else. */
        private fun write() {
            try {
                while (!isClosed) connection.send(outgoing.poll(1, TimeUnit.MINUTES) ?: continue)
            } catch (e: IOException) {
                close()
            } catch (e: InterruptedException) {
                close()
            }
        }

        private fun subscribe() {
            plan.mailboxes.keys.chunked(TAGS_PER_FILTER).forEachIndexed { i, tags ->
                val chunk = Chunk(tags, "m$i")
                chunks[chunk.live] = chunk
                ask(chunk, null)
            }
            if (chunks.isEmpty()) finishSync()
        }

        private fun ask(chunk: Chunk, untilSec: Long?) {
            val filter = JSONObject().put("kinds", JSONArray().put(SERVER_EVENT_KIND)).put("#$MAILBOX_TAG", JSONArray(chunk.tags))
                .put("since", plan.sinceSec).put("limit", PAGE)
            if (untilSec != null) filter.put("until", untilSec)
            queue("[\"REQ\",\"${chunk.subscription}\",$filter]")
        }

        private fun listen(): End {
            var silent = 0
            while (!isClosed) {
                val text = connection.read(if (isSynced) IDLE_MS else SYNC_MS)
                if (text == null) {
                    if (!isSynced) {
                        // It never said that this was all. What came is used, but asked for again next time.
                        deliver()
                        return End.LOST
                    }
                    if (++silent > 1) return End.LOST
                    if (owner.mayRest(url)) return End.RESTED
                    connection.ping()
                    continue
                }
                silent = 0
                lastHeardMs = owner.nowMs()
                limit(connection.lastSize)
                // Empty: it was too long to be ours, and was not kept.
                if (text.isNotEmpty()) handle(text)
                if (!isSynced && (System.nanoTime() - startedNs) / 1_000_000 > MAX_SYNC_MS) return End.LOST
                if (isSynced && owner.mayRest(url)) return End.RESTED
            }
            return End.LOST
        }

        private fun limit(length: Int) {
            val now = System.nanoTime()
            if (now - windowNs > WINDOW_NS) {
                windowNs = now
                messages = 0
                bytes = 0
            }
            if (++messages > MAX_MESSAGES || (length + bytes).also { bytes = it } > MAX_BYTES) {
                throw ServerSocketConnection.Misbehaved("Flood")
            }
        }

        private fun bad() {
            if (++badCount >= MAX_BAD) throw ServerSocketConnection.Misbehaved("Junk")
        }

        private fun handle(text: String) {
            val message = RelayMessage.parse(text) ?: return bad()
            when (message.opt(0)) {
                "EVENT" -> handleEvent(message)
                "EOSE" -> (message.opt(1) as? String)?.let { nextPage(it) }
                "OK" -> {
                    val id = message.opt(1) as? String ?: return bad()
                    val isAccepted = message.opt(2) as? Boolean ?: return bad()
                    owner.onAnswer(url, id, isAccepted, (message.opt(3) as? String).orEmpty().take(100))
                }
                // It does not let us read, for example because it wants an account.
                "CLOSED" -> chunks[message.opt(1) as? String ?: ""]?.let { chunk ->
                    state = ServerState.REFUSES
                    isIncomplete = true
                    chunk.isDone = true
                    if (chunks.values.all { it.isDone }) finishSync()
                }
                "NOTICE", "AUTH" -> Unit
                else -> bad()
            }
        }

        private fun handleEvent(message: JSONArray) {
            val subscription = message.opt(1) as? String ?: return bad()
            // Sent before the server read that this page is closed.
            if (subscription in closed) return
            val chunk = chunks[subscription] ?: return bad()
            val event = (message.opt(2) as? JSONObject)?.let { NostrEvent.parse(it) } ?: return bad()
            // Only the server can give what was not asked for.
            val box = event.tags.firstNotNullOfOrNull { row -> if (row.size >= 2 && row[0] == MAILBOX_TAG) plan.mailboxes[row[1]] else null }
            if (box == null || event.kind != SERVER_EVENT_KIND) return bad()
            // But anyone can post under a tag, and an honest server passes it on. It still counts as traffic.
            if (!event.hasOurShape() || event.createdAt > owner.nowMs() / 1000 + MAX_AHEAD_SEC) {
                chunk.given++
                if (handled.add(event.id)) {
                    chunk.hasNew = true
                    chunk.oldestSec = minOf(chunk.oldestSec, event.createdAt)
                }
                return
            }
            chunk.given++
            if (event.id in handled) return
            // Before anything that was sent is looked into.
            if (!event.isAuthentic()) return bad()
            handled += event.id
            chunk.hasNew = true
            chunk.oldestSec = minOf(chunk.oldestSec, event.createdAt)
            val hash = sha256(event.content.toByteArray(Charsets.UTF_8)).copyOf(12).toHex()
            if (owner.isKnownContent(hash)) return
            // Anyone who sees a tag can post under it. What the contact did not make does not open, and is not the server's fault.
            val letter = box.second.open(event.content)?.let { ServerLetter.parse(it, owner.nowMs()) } ?: return
            waiting += OpenedEnvelope(box.first, hash, letter)
            if (isSynced || waiting.size >= MAX_WAITING) deliver()
        }

        private fun nextPage(subscription: String) {
            val chunk = chunks[subscription] ?: return
            if (chunk.isDone || subscription != chunk.subscription) return
            if (subscription != chunk.live) {
                chunks -= subscription
                closed += subscription
                queue("[\"CLOSE\",\"$subscription\"]")
            }
            // Only known events: all of this second was read, or it has more than the server gives at once. A stranger can
            // fill a second to hide what is older, so older ones are asked for too, and a full second is not taken as read.
            val isSecondOver = !chunk.hasNew && chunk.given > 0
            if (isSecondOver && chunk.given >= FULL_SECOND) isIncomplete = true
            val untilSec = if (isSecondOver) chunk.oldestSec - 1 else chunk.oldestSec
            // Known ones again although older ones were asked for: the server does not follow the filter.
            val isStuck = isSecondOver && chunk.isPastSecond
            if (chunk.given > 0 && !isStuck && untilSec >= plan.sinceSec && chunk.pages < MAX_PAGES) {
                chunk.pages++
                chunk.hasNew = false
                chunk.given = 0
                chunk.isPastSecond = isSecondOver
                chunk.subscription = "${chunk.live}p${chunk.pages}"
                chunks[chunk.subscription] = chunk
                ask(chunk, untilSec)
                return
            }
            if (chunk.given > 0 && untilSec >= plan.sinceSec) isIncomplete = true
            chunk.isDone = true
            if (chunks.values.all { it.isDone }) finishSync()
        }

        private fun finishSync() {
            if (isSynced) return
            isSynced = true
            deliver()
            if (!isIncomplete) owner.onRead(url, plan.id, startedAtMs)
        }

        /** Oldest first: a server gives the newest first, and the ratchet follows only so many messages out of order. */
        private fun deliver() {
            if (waiting.isEmpty()) return
            owner.onEnvelopes(waiting.sortedBy { it.inner.packet.timestamp })
            waiting.clear()
        }
    }

    companion object {
        private const val FIRST_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 5 * 60_000L
        private const val STABLE_MS = 60_000L
        private const val REST_MS = 15 * 60_000L
        private const val BLOCK_MS = 60 * 60_000L
        private const val IDLE_MS = 4 * 60_000
        private const val SYNC_MS = 15_000
        private const val MAX_SYNC_MS = 120_000L
        private const val WINDOW_NS = 10 * 60_000_000_000L
        private const val MAX_MESSAGES = 6_000
        private const val MAX_BYTES = 48L * 1024 * 1024
        private const val MAX_BAD = 10
        private const val MAX_QUEUE = 64
        private const val MAX_WAITING = 1_000
        private const val MAX_PAGES = 40
        private const val PAGE = 200
        /** So many events in one second are no accident, and may be all that a server gives at once. */
        private const val FULL_SECOND = 20
        private const val MAX_AHEAD_SEC = 2 * 86_400L
        private const val TAGS_PER_FILTER = 150
    }
}
