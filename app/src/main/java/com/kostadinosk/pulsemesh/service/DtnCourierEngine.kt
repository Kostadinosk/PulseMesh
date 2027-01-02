// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.content.Context
import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import com.kostadinosk.pulsemesh.data.db.DatabaseFactory
import com.kostadinosk.pulsemesh.data.db.DtnBundleEntity
import com.kostadinosk.pulsemesh.data.db.DtnDao
import com.kostadinosk.pulsemesh.model.Waiting
import com.kostadinosk.pulsemesh.util.SentRecords
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Windowed Time-Bucket DTN Reconciliation Summary (v2.1.8 Task 6).
 *
 * Replaces the saturating 256-byte Bloom filter (~45% FP at 1,000 bundles, ~96% FP at 3,000 bundles)
 * with order-independent per-bucket SHA-256 XOR digests:
 * 1) Peers exchange compact bucket digests (`{"v":2,"buckets":[{"b":<bucket>,"c":<count>,"h":<hex>}]}`).
 * 2) Only buckets whose digest differs exchange exact bundle IDs -> 0% false positives and guaranteed
 *    100% convergence even when nodes hold 3,000 and 4,000+ bundles.
 */
object DtnWindowedSummary {
    const val VERSION = 2
    const val DEFAULT_BUCKET_MS = 10L * 60L * 1000L // 10-minute time buckets

    data class BucketDigest(
        val bucketId: Long,
        val count: Int,
        val digestHex: String
    )

    data class BundleSummaryItem(
        val packetId: String,
        val createdAtMs: Long
    )

    fun bucketForTimestamp(createdAtMs: Long, bucketMs: Long = DEFAULT_BUCKET_MS): Long =
        (createdAtMs.coerceAtLeast(0L)) / bucketMs.coerceAtLeast(1L)

    fun computeBucketDigests(
        items: Collection<BundleSummaryItem>,
        bucketMs: Long = DEFAULT_BUCKET_MS
    ): Map<Long, BucketDigest> {
        val xorByBucket = HashMap<Long, ByteArray>()
        val countByBucket = HashMap<Long, Int>()
        val md = MessageDigest.getInstance("SHA-256")

        for (item in items) {
            val id = item.packetId.trim()
            if (id.isEmpty()) continue
            val b = bucketForTimestamp(item.createdAtMs, bucketMs)
            val hash16 = md.digest(id.toByteArray(Charsets.UTF_8)).copyOf(16)
            val acc = xorByBucket.getOrPut(b) { ByteArray(16) }
            for (i in 0 until 16) {
                acc[i] = (acc[i].toInt() xor hash16[i].toInt()).toByte()
            }
            countByBucket[b] = (countByBucket[b] ?: 0) + 1
        }

        val out = LinkedHashMap<Long, BucketDigest>()
        for (b in xorByBucket.keys.sorted()) {
            val hex = xorByBucket[b]!!.joinToString("") { "%02x".format(it) }
            out[b] = BucketDigest(b, countByBucket[b] ?: 0, hex)
        }
        return out
    }

    fun toWireJson(digests: Map<Long, BucketDigest>): String {
        val arr = org.json.JSONArray()
        for (d in digests.values) {
            arr.put(JSONObject().apply {
                put("b", d.bucketId)
                put("c", d.count)
                put("h", d.digestHex)
            })
        }
        return JSONObject().apply {
            put("v", VERSION)
            put("buckets", arr)
        }.toString()
    }

    fun fromWireJson(jsonStr: String): Map<Long, BucketDigest>? {
        return runCatching {
            val root = JSONObject(jsonStr)
            if (root.optInt("v", 0) != VERSION) return@runCatching null
            val arr = root.optJSONArray("buckets") ?: return@runCatching emptyMap()
            val out = LinkedHashMap<Long, BucketDigest>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val b = obj.optLong("b", -1L)
                val c = obj.optInt("c", 0)
                val h = obj.optString("h", "")
                if (b >= 0L && h.isNotBlank()) {
                    out[b] = BucketDigest(b, c, h)
                }
            }
            out
        }.getOrNull()
    }

    /** Returns bucket IDs present locally that are missing or mismatched on the remote peer. */
    fun findMismatchedBuckets(
        localDigests: Map<Long, BucketDigest>,
        remoteDigests: Map<Long, BucketDigest>
    ): Set<Long> {
        val diff = LinkedHashSet<Long>()
        for ((b, localD) in localDigests) {
            val remoteD = remoteDigests[b]
            if (remoteD == null || remoteD.count != localD.count || remoteD.digestHex != localD.digestHex) {
                diff.add(b)
            }
        }
        return diff
    }

    /** Returns exact packet IDs in `mismatchedBuckets` that are held locally but absent from `remoteIdsInBuckets`. */
    fun computeMissingIds(
        localItems: Collection<BundleSummaryItem>,
        mismatchedBuckets: Set<Long>,
        remoteIdsInBuckets: Set<String>,
        bucketMs: Long = DEFAULT_BUCKET_MS
    ): List<String> {
        if (mismatchedBuckets.isEmpty()) return emptyList()
        val missing = ArrayList<String>()
        for (item in localItems) {
            val b = bucketForTimestamp(item.createdAtMs, bucketMs)
            if (b in mismatchedBuckets && item.packetId !in remoteIdsInBuckets) {
                missing.add(item.packetId)
            }
        }
        return missing
    }
}

/**
 * Legacy 256-byte (2048-bit, 3 SHA-256 sub-hashes) Bloom Filter retained ONLY for 1-release
 * compatibility with pre-v2.1.8 peers. New sync uses [DtnWindowedSummary].
 */
class DtnBloomFilter(private val bits: ByteArray = ByteArray(BLOOM_BYTES)) {

    init {
        require(bits.size == BLOOM_BYTES) { "Bloom filter must be exactly $BLOOM_BYTES bytes" }
    }

    fun add(packetId: String) {
        val id = packetId.trim()
        if (id.isEmpty()) return
        for (idx in hashIndices(id)) {
            bits[idx ushr 3] = (bits[idx ushr 3].toInt() or (1 shl (idx and 7))).toByte()
        }
    }

    fun mightContain(packetId: String): Boolean {
        val id = packetId.trim()
        if (id.isEmpty()) return false
        for (idx in hashIndices(id)) {
            if ((bits[idx ushr 3].toInt() and (1 shl (idx and 7))) == 0) return false
        }
        return true
    }

    fun toBase64(): String = Base64.encodeToString(bits, Base64.NO_WRAP)

    companion object {
        const val BLOOM_BYTES = 256
        const val BLOOM_BITS = BLOOM_BYTES * 8 // 2048 bits

        fun fromBase64(rawB64: String): DtnBloomFilter? {
            return runCatching {
                val decoded = Base64.decode(rawB64.trim(), Base64.DEFAULT)
                if (decoded.size != BLOOM_BYTES) null else DtnBloomFilter(decoded)
            }.getOrNull()
        }

        private fun hashIndices(packetId: String): IntArray {
            val digest = MessageDigest.getInstance("SHA-256").digest(packetId.toByteArray(Charsets.UTF_8))
            val bb = ByteBuffer.wrap(digest)
            val h1 = bb.int and 0x7FFFFFFF
            val h2 = bb.int and 0x7FFFFFFF
            val h3 = bb.int and 0x7FFFFFFF
            return intArrayOf(
                h1 % BLOOM_BITS,
                h2 % BLOOM_BITS,
                h3 % BLOOM_BITS
            )
        }
    }
}

/**
 * Room-backed Epidemic / Bloom-Filter DTN Store-and-Forward Courier Engine.
 *
 * Replaces the 50-packet SharedPreferences list with:
 * - Up to 5,000 bundles / 20 MB storage cap (configurable)
 * - Priority scheduling (`SOS > GROUP_INVITE > E2EE_DM / GROUP_CHAT > CHAT`)
 * - 256-byte Bloom-filter summary exchange on peer/island reconnection (`DTN_BLOOM_SYNC`)
 * - Custody acknowledgments (`DTN_CUSTODY_ACK`) and automatic TTL expiration pruning
 */
class DtnCourierEngine(context: Context) {

    private val appContext = context.applicationContext
    private val db = DatabaseFactory.getDatabase(appContext)
    private val dtnDao: DtnDao = db.dtnDao()

    /** What is kept of sent messages after their copy is gone. */
    val sent = SentRecords(appContext)

    companion object {
        const val DEFAULT_TTL_MS = 72L * 60L * 60L * 1000L // 72 hours
        const val DEFAULT_MAX_BYTES = 20L * 1024L * 1024L // 20 MB
        const val DEFAULT_MAX_BUNDLES = 5000

        private const val INVITE_PRIORITY = 3

        /** The priority of a copy that was confirmed without proof. It goes last and does not stay long. */
        const val UNPROVEN_PRIORITY = -1
        const val UNPROVEN_TTL_MS = 60L * 60L * 1000L
        const val MAX_UNPROVEN_PER_CONTACT = 3

        /** How many edits and unsends go ahead of the messages that wait, so that messages still get through. */
        private const val MAX_CHANGES_AHEAD = 12

        private val PUBLIC_DESTINATIONS = setOf("ALL", "BROADCAST", "ENC_TACNET")

        /** In the stored copy only: the message that an edit or unsend of this phone is about. */
        private const val ABOUT = "about"

        /** In the stored copy only: whom a group packet of this phone still waits for. */
        private const val WAIT = "wait"

        fun priorityFor(packet: WireMeshPacket): Int {
            return when (packet.type.uppercase()) {
                "SOS" -> 4
                "GROUP_INVITE" -> INVITE_PRIORITY
                "E2EE_DM", "GROUP_CHAT" -> 2
                "CHAT" -> 1
                else -> 0
            }
        }
    }

    @Synchronized
    fun enqueueBundle(
        packet: WireMeshPacket,
        ttlMs: Long = DEFAULT_TTL_MS,
        priority: Int = priorityFor(packet),
        maxBytes: Long = DEFAULT_MAX_BYTES,
        maxCount: Int = DEFAULT_MAX_BUNDLES,
        about: String = "",
        waiting: Waiting? = null
    ) {
        if (packet.packetId.isBlank() || packet.payload.isBlank()) return
        val existing = dtnDao.getById(packet.packetId)
        // What is known about who has confirmed it stays when it is queued again.
        val known = existing?.let { decrypt(it) }?.waiting
        val wireJsonPlain = storedJson(packet, about, known ?: waiting)
        val storedWire = seal(wireJsonPlain)
        val now = System.currentTimeMillis()
        var expiresAt = if (ttlMs > 0L) now + ttlMs else 0L
        var rank = priority
        // Sending it again does not make an unproven receipt forgotten.
        existing?.takeIf { it.priority == UNPROVEN_PRIORITY || known != null }?.let {
            rank = it.priority
            expiresAt = it.expiresAtMs
        }
        val entity = DtnBundleEntity(
            packetId = packet.packetId,
            srcId = packet.srcNodeId,
            dstId = packet.dstNodeId,
            packetType = packet.type,
            wireJson = storedWire,
            priority = rank,
            createdAtMs = packet.timestamp.takeIf { it > 0L } ?: now,
            expiresAtMs = expiresAt,
            hopCount = packet.hops,
            custodyAcked = false,
            sizeBytes = wireJsonPlain.toByteArray(Charsets.UTF_8).size
        )
        // Of the states of a group only the newest one for each member is kept.
        if (packet.type == "GROUP_INVITE" && waiting != null) replaceOlderStates(packet, waiting)
        dtnDao.upsert(entity)
        pruneExpiredAndEnforceCap(maxBytes = maxBytes, maxCount = maxCount, nowMs = now)
    }

    private fun replaceOlderStates(packet: WireMeshPacket, waiting: Waiting) {
        for ((other, older) in waitingBundles()) {
            if (other.type != "GROUP_INVITE" || other.groupId != packet.groupId || other.packetId == packet.packetId) continue
            val left = older.without(waiting.all)
            if (left != older) setWaiting(other.packetId, left)
        }
    }

    private fun storedJson(packet: WireMeshPacket, about: String, waiting: Waiting?): String {
        val plain = serializeWirePacket(packet)
        if (about.isBlank() && waiting == null) return plain
        val json = JSONObject(plain)
        if (about.isNotBlank()) json.put(ABOUT, about)
        if (waiting != null) json.put(WAIT, waiting.toJson())
        return json.toString()
    }

    private fun seal(json: String): String =
        if (DatabaseFactory.requiresFieldEncryption()) KeystoreMasterKeyManager.wrapString(appContext, json) else json

    private fun rewrite(entity: DtnBundleEntity, packet: WireMeshPacket, about: String, waiting: Waiting?) {
        val json = storedJson(packet, about, waiting)
        dtnDao.upsert(entity.copy(wireJson = seal(json), sizeBytes = json.toByteArray(Charsets.UTF_8).size))
    }

    /** The queued copy with this ID, and whom it waits for if it is a group packet of this phone. */
    @Synchronized
    fun queued(packetId: String): Pair<WireMeshPacket, Waiting?>? =
        dtnDao.getById(packetId)?.let { decrypt(it) }?.let { it.packet to it.waiting }

    /** All queued packets that wait for members of a group. */
    @Synchronized
    fun waitingBundles(nowMs: Long = System.currentTimeMillis()): List<Pair<WireMeshPacket, Waiting>> =
        dtnDao.getActiveBundlesPrioritized(nowMs).mapNotNull { decrypt(it) }
            .mapNotNull { bundle -> bundle.waiting?.let { bundle.packet to it } }

    /**
     * Changes whom the queued copy waits for, in one step: receipts can arrive together. [initial] counts for a copy
     * that has no list yet.
     */
    @Synchronized
    fun updateWaiting(packetId: String, initial: Waiting? = null, change: (Waiting) -> Waiting) {
        val known = dtnDao.getById(packetId)?.let { decrypt(it) } ?: return
        val next = change(known.waiting ?: initial ?: return)
        if (next != known.waiting) setWaiting(packetId, next)
    }

    /** Without reading the copy. */
    @Synchronized
    fun isQueued(packetId: String): Boolean = dtnDao.getById(packetId) != null

    /** A copy that waits for nobody goes. One for which only unproven receipts are missing is kept like any such copy. */
    private fun setWaiting(packetId: String, waiting: Waiting, nowMs: Long = System.currentTimeMillis()) {
        val bundle = dtnDao.getById(packetId)?.let { decrypt(it) } ?: return
        // One without anyone to wait for is kept: a message written while this phone was alone in the group.
        if (waiting.isDone && waiting.all.isNotEmpty()) {
            handleCustodyAck(packetId)
            return
        }
        rewrite(bundle.entity, bundle.packet, bundle.about, waiting)
        if (waiting.isOnlyUnproven) dtnDao.getById(packetId)?.let { demote(it, nowMs) }
    }

    /** The same message under another key: it waits as long, and for the same members. */
    @Synchronized
    fun replaceQueued(packet: WireMeshPacket) {
        val bundle = dtnDao.getById(packet.packetId)?.let { decrypt(it) } ?: return
        rewrite(bundle.entity, packet, bundle.about, bundle.waiting)
    }

    /** Nothing of a group that was deleted is handed over. */
    @Synchronized
    fun removeGroup(groupId: String, nowMs: Long = System.currentTimeMillis()) {
        sent.forgetGroup(groupId)
        dtnDao.getActiveBundlesPrioritized(nowMs).mapNotNull { decrypt(it) }
            .filter { it.packet.groupId == groupId }
            .forEach { dtnDao.deleteById(it.entity.packetId) }
    }

    /** In the order in which they are handed over. */
    @Synchronized
    fun getActiveBundles(nowMs: Long = System.currentTimeMillis()): List<WireMeshPacket> {
        dtnDao.pruneExpiredOrAcked(nowMs)
        return inSendingOrder(dtnDao.getActiveBundlesPrioritized(nowMs).mapNotNull { decrypt(it) }).map { it.packet }
    }

    private class Bundle(val entity: DtnBundleEntity, val packet: WireMeshPacket, val about: String, val waiting: Waiting?)

    /**
     * SOS and group invites first. Then the edits and unsends of this phone, each behind the message it is about if
     * that is still here, so that neither waits behind old messages and no change overtakes its message. Then the
     * rest of [bundles], which come ordered by priority and age: copies confirmed without proof are last.
     */
    private fun inSendingOrder(bundles: List<Bundle>): List<Bundle> {
        val urgent = bundles.filter { it.entity.priority >= INVITE_PRIORITY }
        // Each chat has its own places, so that many changes of one do not hold back those of another.
        val ahead = bundles.filter { it.about.isNotBlank() }.groupBy { it.packet.dstNodeId.uppercase() }
            .values.flatMapTo(HashSet()) { it.takeLast(MAX_CHANGES_AHEAD) }
        val changes = bundles.filter { it in ahead }.flatMap { change ->
            bundles.filter { it.about.isBlank() && it.entity.packetId.substringBefore("~r") == change.about } + change
        }
        return (urgent + changes + bundles).distinctBy { it.entity.packetId }
    }

    @Synchronized
    fun buildWindowedSummaryJson(
        nowMs: Long = System.currentTimeMillis(),
        bucketMs: Long = DtnWindowedSummary.DEFAULT_BUCKET_MS
    ): String {
        dtnDao.pruneExpiredOrAcked(nowMs)
        val items = dtnDao.getActiveBundlesPrioritized(nowMs).map {
            DtnWindowedSummary.BundleSummaryItem(it.packetId, it.createdAtMs)
        }
        return DtnWindowedSummary.toWireJson(DtnWindowedSummary.computeBucketDigests(items, bucketMs))
    }

    @Synchronized
    fun buildBloomSyncPayload(nowMs: Long = System.currentTimeMillis()): String {
        dtnDao.pruneExpiredOrAcked(nowMs)
        val filter = DtnBloomFilter()
        for (bundle in dtnDao.getActiveBundlesPrioritized(nowMs)) {
            filter.add(bundle.packetId)
        }
        return filter.toBase64()
    }

    @Synchronized
    fun computeMissingBundlesForPeer(
        remoteBloomBase64: String,
        maxBytes: Int = 32_768,
        maxCount: Int = 24,
        nowMs: Long = System.currentTimeMillis(),
        isFor: (WireMeshPacket) -> Boolean = { true }
    ): List<WireMeshPacket> {
        val remoteFilter = DtnBloomFilter.fromBase64(remoteBloomBase64) ?: DtnBloomFilter()
        dtnDao.pruneExpiredOrAcked(nowMs)
        val active = inSendingOrder(
            dtnDao.getActiveBundlesPrioritized(nowMs)
                .filterNot { remoteFilter.mightContain(it.packetId) }
                .mapNotNull { decrypt(it) }
                .filter { isFor(it.packet) }
        )
        val out = mutableListOf<WireMeshPacket>()
        var accumulatedBytes = 0
        for (bundle in active) {
            val entity = bundle.entity
            val pkt = bundle.packet
            val nextBytes = accumulatedBytes + entity.sizeBytes.coerceAtLeast(1)
            if (out.isNotEmpty() && nextBytes > maxBytes) break
            out.add(pkt)
            accumulatedBytes = nextBytes
            if (out.size >= maxCount) break
        }
        return out
    }

    @Synchronized
    fun handleCustodyAck(packetId: String): Boolean {
        if (packetId.isBlank()) return false
        val updated = dtnDao.markCustodyAcked(packetId)
        val deleted = dtnDao.deleteById(packetId)
        return updated > 0 || deleted > 0
    }

    /**
     * A receipt for [packetId] arrived. One that proves who sent it ends the copy. So does any for a public message,
     * which nobody can prove. A group packet that waits for its members is not ended by one receipt. Otherwise anyone
     * can have written it: the copy stays for a short time, behind everything else, and only a few for each contact.
     */
    @Synchronized
    fun handleReceipt(packetId: String, isProven: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val entity = dtnDao.getById(packetId) ?: return
        // Nobody confirms a call for help, so no receipt without proof touches it.
        if (!isProven && entity.packetType.uppercase().startsWith("SOS")) return
        if (decrypt(entity)?.waiting != null) return
        if (isProven || entity.dstId.uppercase() in PUBLIC_DESTINATIONS) {
            handleCustodyAck(packetId)
            return
        }
        demote(entity, nowMs)
    }

    private fun demote(entity: DtnBundleEntity, nowMs: Long) {
        if (entity.priority == UNPROVEN_PRIORITY) return
        val until = nowMs + UNPROVEN_TTL_MS
        dtnDao.upsert(
            entity.copy(
                priority = UNPROVEN_PRIORITY,
                expiresAtMs = if (entity.expiresAtMs in 1 until until) entity.expiresAtMs else until
            )
        )
        dtnDao.getActiveBundlesPrioritized(nowMs)
            .filter { it.priority == UNPROVEN_PRIORITY && it.dstId.equals(entity.dstId, ignoreCase = true) }
            .sortedByDescending { it.createdAtMs }
            .drop(MAX_UNPROVEN_PER_CONTACT)
            .forEach { dtnDao.deleteById(it.packetId) }
    }

    @Synchronized
    fun getActiveCount(nowMs: Long = System.currentTimeMillis()): Int {
        dtnDao.pruneExpiredOrAcked(nowMs)
        return dtnDao.getTotalCount()
    }

    @Synchronized
    fun getTotalStoredBytes(): Long = dtnDao.getTotalStoredBytes()

    @Synchronized
    fun pruneExpiredAndEnforceCap(
        maxBytes: Long = DEFAULT_MAX_BYTES,
        maxCount: Int = DEFAULT_MAX_BUNDLES,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        var removed = dtnDao.pruneExpiredOrAcked(nowMs)
        var currentCount = dtnDao.getTotalCount()
        var currentBytes = dtnDao.getTotalStoredBytes()
        if (currentCount <= maxCount && currentBytes <= maxBytes) return removed

        val evictCandidates = dtnDao.getAllLowestPriorityFirst()
        for (candidate in evictCandidates) {
            if (currentCount <= maxCount && currentBytes <= maxBytes) break
            if (dtnDao.deleteById(candidate.packetId) > 0) {
                currentCount--
                currentBytes = (currentBytes - candidate.sizeBytes).coerceAtLeast(0L)
                removed++
            }
        }
        return removed
    }

    @Synchronized
    fun wipeAll() {
        dtnDao.deleteAll()
        sent.wipe()
    }

    private fun decrypt(entity: DtnBundleEntity): Bundle? {
        val rawJson = if (KeystoreMasterKeyManager.isWrapped(entity.wireJson)) {
            KeystoreMasterKeyManager.unwrapString(appContext, entity.wireJson) ?: return null
        } else {
            entity.wireJson
        }
        val packet = deserializeWirePacket(rawJson) ?: return null
        val json = runCatching { JSONObject(rawJson) }.getOrNull()
        return Bundle(entity, packet, json?.optString(ABOUT).orEmpty(), Waiting.fromJson(json?.optJSONObject(WAIT)))
    }

    private fun serializeWirePacket(pkt: WireMeshPacket): String = JSONObject().apply {
        put("packetId", pkt.packetId)
        put("srcNodeId", pkt.srcNodeId)
        put("srcCallsign", pkt.srcCallsign)
        put("dstNodeId", pkt.dstNodeId)
        put("type", pkt.type)
        put("payload", pkt.payload)
        put("ttl", pkt.ttl)
        put("hops", pkt.hops)
        if (pkt.lat != null) put("lat", pkt.lat)
        if (pkt.lng != null) put("lng", pkt.lng)
        if (pkt.altitude != null) put("alt", pkt.altitude)
        if (pkt.accuracy != null) put("acc", pkt.accuracy?.toDouble())
        if (pkt.battery != null) put("bat", pkt.battery)
        put("timestamp", pkt.timestamp)
        if (pkt.groupId.isNotBlank()) put("groupId", pkt.groupId)
        if (pkt.groupName.isNotBlank()) put("groupName", pkt.groupName)
        if (pkt.memberIdsCsv.isNotBlank()) put("memberIdsCsv", pkt.memberIdsCsv)
        if (pkt.senderPubKey.isNotBlank()) put("senderPubKey", pkt.senderPubKey)
        if (pkt.encryptedKeysJson.isNotBlank()) put("encryptedKeysJson", pkt.encryptedKeysJson)
        if (pkt.srcUsername.isNotBlank()) put("srcUsername", pkt.srcUsername)
        if (pkt.dstUsername.isNotBlank()) put("dstUsername", pkt.dstUsername)
        if (pkt.isGateway) put("isGateway", true)
        if (pkt.srcEphemeralId.isNotBlank()) put("ep", pkt.srcEphemeralId)
        if (pkt.headerSig.isNotBlank()) put("sig", pkt.headerSig)
    }.toString()

    private fun deserializeWirePacket(raw: String): WireMeshPacket? {
        return runCatching {
            val obj = JSONObject(raw)
            val id = obj.optString("packetId")
            if (id.isBlank()) return@runCatching null
            WireMeshPacket(
                packetId = id,
                srcNodeId = obj.optString("srcNodeId"),
                srcCallsign = obj.optString("srcCallsign"),
                dstNodeId = obj.optString("dstNodeId", "ALL"),
                type = obj.optString("type", "CHAT"),
                payload = obj.optString("payload"),
                ttl = obj.optInt("ttl", 7),
                hops = obj.optInt("hops", 0),
                lat = if (obj.has("lat") && !obj.isNull("lat")) obj.getDouble("lat") else null,
                lng = if (obj.has("lng") && !obj.isNull("lng")) obj.getDouble("lng") else null,
                accuracy = if (obj.has("acc") && !obj.isNull("acc")) obj.getDouble("acc").toFloat() else null,
                altitude = if (obj.has("alt") && !obj.isNull("alt")) obj.getDouble("alt") else null,
                battery = if (obj.has("bat") && !obj.isNull("bat")) obj.getInt("bat") else null,
                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                sourceTransport = "DTN COURIER",
                groupId = obj.optString("groupId", ""),
                groupName = obj.optString("groupName", ""),
                memberIdsCsv = obj.optString("memberIdsCsv", ""),
                senderPubKey = obj.optString("senderPubKey", "").ifBlank { obj.optString("pk", "") },
                encryptedKeysJson = obj.optString("encryptedKeysJson", ""),
                srcUsername = obj.optString("srcUsername", ""),
                dstUsername = obj.optString("dstUsername", ""),
                isGateway = obj.optBoolean("isGateway", false),
                srcEphemeralId = obj.optString("ep", ""),
                headerSig = obj.optString("sig", "")
            )
        }.getOrNull()
    }
}
