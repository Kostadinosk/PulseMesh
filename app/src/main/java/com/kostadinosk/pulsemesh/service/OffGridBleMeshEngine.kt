// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BleMeshTelemetry(
    val isAdvertising: Boolean = false,
    val isScanning: Boolean = false,
    val bleTxStatus: String = "BLE TX: IDLE",
    val txFramesCount: Int = 0,
    val rxFramesCount: Int = 0,
    val lastRssiDbm: Int = 0,
    val activePeersCount: Int = 0,
    val statusText: String = "BLE Mesh Ready",
    val gattAckedChunksCount: Int = 0,
    val connectedServerDeviceAddresses: List<String> = emptyList(),
    val connectedGattClientAddresses: List<String> = emptyList(),
    val isTwoWayGattSymmetric: Boolean = false,
    val activeL2capChannelsCount: Int = 0,
    val localL2capPsm: Int = 0
)

data class DecodedCafeBeacon(
    val nodeIdHex: String,
    val batteryPercent: Int,
    val flags: Int,
    val latitude: Double?,
    val longitude: Double?,
    val callsignPrefix: String,
    val callStateByte: Int = 0x00,
    val hotspotRoleByte: Int = 0x00,
    val targetNodeIdHex: String = "ALL",
    val isHotspotHost: Boolean = false,
    val isSos: Boolean = false
)

class OffGridBleMeshEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val localNodeId: () -> String,
    private val localCallsign: () -> String,
    private val getCurrentLocation: () -> Pair<Double?, Double?>,
    private val getBatteryPercent: () -> Int,
    private val getLocationAccuracy: () -> Float? = { null },
    private val getHotspotRoleByte: () -> Int = { 0 },
    private val shouldBroadcastCoarseLocation: () -> Boolean = { false },
    private val getLocationShareMode: () -> com.kostadinosk.pulsemesh.model.LocationShareMode = { com.kostadinosk.pulsemesh.model.LocationShareMode.EXACT },
    private val getBatteryProfile: () -> com.kostadinosk.pulsemesh.model.BatteryPowerProfile = { com.kostadinosk.pulsemesh.model.BatteryPowerProfile.BALANCED }
) {
    companion object {
        private const val MAX_GATT_RECONNECT_FAILURES = 8

        const val MANUFACTURER_ID_CAFE = 0xCAFE
        const val MANUFACTURER_ID_CAFF = 0xCAFF
        const val MAX_OUTGOING_GATT_CLIENTS = 7

        // Call state bits inside hotspotRoleByte (bits 1..2; Bit 0 is isHotspotHost, Bit 7 is isSos)
        const val CALL_STATE_BYTE_IDLE = 0x00
        const val CALL_STATE_BYTE_RINGING_OUTGOING = 0x01
        const val CALL_STATE_BYTE_IN_CALL_ACTIVE = 0x02
        const val CALL_STATE_BYTE_CALL_ENDED = 0x03

        val MESH_SERVICE_UUID_V2: UUID = UUID.fromString("9A4B2E10-7C3D-4F8A-B512-6E8F0C4D1A01")
        val MESH_SERVICE_PARCEL_UUID_V2: ParcelUuid = ParcelUuid(MESH_SERVICE_UUID_V2)
        val MESH_CHAR_UUID_V2: UUID = UUID.fromString("9A4B2E10-7C3D-4F8A-B512-6E8F0C4D1A02")

        // Legacy 16-bit UUIDs retained ONLY for 1-release opt-in compatibility
        val MESH_SERVICE_UUID: UUID = UUID.fromString("0000CAFE-0000-1000-8000-00805F9B34FB")
        val MESH_SERVICE_PARCEL_UUID: ParcelUuid = ParcelUuid(MESH_SERVICE_UUID)
        val VOICE_CHAR_UUID: UUID = UUID.fromString("0000CAFF-0000-1000-8000-00805F9B34FB")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

        const val EPHEMERAL_BEACON_VERSION: Byte = 0x02
        const val EPHEMERAL_BEACON_ROTATION_MS: Long = 10L * 60L * 1000L // 10 minutes
        const val EPHEMERAL_BEACON_ID_LEN: Int = 8
        const val EPHEMERAL_BEACON_TOTAL_LEN: Int = 1 + EPHEMERAL_BEACON_ID_LEN // 9 bytes
        const val SCAN_FALLBACK_TIMEOUT_MS: Long = 15_000L
        const val MAX_LEGACY_BLE_ADV_BYTES: Int = 31

        /**
         * Pure production ScanFilter builder (Task 1):
         * - ALWAYS includes `MESH_SERVICE_PARCEL_UUID_V2` so 2.2.x devices always match each other.
         * - Includes legacy `0xCAFE` / `0xCAFF` manufacturer filters only when [legacyEnabled] is true.
         */
        fun buildScanFilters(legacyEnabled: Boolean): List<ScanFilter> {
            val filters = mutableListOf(
                ScanFilter.Builder().setServiceUuid(MESH_SERVICE_PARCEL_UUID_V2).build()
            )
            if (legacyEnabled) {
                filters.add(ScanFilter.Builder().setManufacturerData(MANUFACTURER_ID_CAFE, byteArrayOf()).build())
                filters.add(ScanFilter.Builder().setManufacturerData(MANUFACTURER_ID_CAFF, byteArrayOf()).build())
            }
            return filters
        }

        fun buildScanFilterSpecs(legacyEnabled: Boolean): List<BleFilterSpec> {
            val specs = mutableListOf(BleFilterSpec(serviceUuid = MESH_SERVICE_UUID_V2))
            if (legacyEnabled) {
                specs.add(BleFilterSpec(manufacturerId = MANUFACTURER_ID_CAFE))
                specs.add(BleFilterSpec(manufacturerId = MANUFACTURER_ID_CAFF))
            }
            return specs
        }

        fun describeScanFilters(legacyEnabled: Boolean): List<String> =
            if (legacyEnabled) {
                listOf("ServiceUUID(V2)", "Mfg(0xCAFE)", "Mfg(0xCAFF)")
            } else {
                listOf("ServiceUUID(V2)")
            }

        /** Computes exact BLE 4.x legacy advertisement payload byte length for size verification. */
        fun estimateV2AdvPayloadBytes(): Int = 3 + (2 + 16) // Flags (3B) + 128-bit Service UUID (18B) = 21B
        fun estimateV2ScanResponseBytes(): Int = 2 + 16 + EPHEMERAL_BEACON_TOTAL_LEN // Service Data 128-bit UUID + 9B = 27B
        fun estimateLegacyCafeAdvBytes(payloadLen: Int = 12): Int = 3 + (2 + 2 + payloadLen) // Flags (3B) + Mfg(0xCAFE) = 19B
        fun estimateLegacyCaffScanRespBytes(payloadLen: Int = 12): Int = 2 + 2 + payloadLen // Mfg(0xCAFF) = 16B

        fun computeEphemeralBeaconEpoch(nowMs: Long = System.currentTimeMillis()): Long =
            nowMs / EPHEMERAL_BEACON_ROTATION_MS

        /**
         * Derives an 8-byte rotating ephemeral BLE identifier: `Truncate_8(HMAC-SHA256(key, "PM_BLE_EPH_V2|" || uint64_be(epoch)))`.
         * Carries zero GPS, battery, SOS, callsign, or static 16-bit node ID.
         */
        fun computeEphemeralBeaconId(beaconKeyBytes: ByteArray, epoch: Long): ByteArray {
            require(beaconKeyBytes.size >= 16) { "Beacon key must be at least 16 bytes" }
            val mac = javax.crypto.Mac.getInstance("HmacSHA256")
            mac.init(javax.crypto.spec.SecretKeySpec(beaconKeyBytes, "HmacSHA256"))
            val prefix = "PM_BLE_EPH_V2|".toByteArray(Charsets.UTF_8)
            val buf = ByteBuffer.allocate(prefix.size + 8)
            buf.put(prefix)
            buf.putLong(epoch)
            return mac.doFinal(buf.array()).copyOf(EPHEMERAL_BEACON_ID_LEN)
        }

        /**
         * Packs the minimal v2.1.8 BLE beacon: `[0x02, ...8-byte rotating HMAC ephemeral ID]` (9 bytes).
         */
        fun packMinimalEphemeralBeacon(beaconKeyBytes: ByteArray, nowMs: Long = System.currentTimeMillis()): ByteArray {
            val epoch = computeEphemeralBeaconEpoch(nowMs)
            val ephId = computeEphemeralBeaconId(beaconKeyBytes, epoch)
            return ByteArray(EPHEMERAL_BEACON_TOTAL_LEN).apply {
                this[0] = EPHEMERAL_BEACON_VERSION
                System.arraycopy(ephId, 0, this, 1, EPHEMERAL_BEACON_ID_LEN)
            }
        }

        /**
         * Resolves a minimal 9-byte v2.1.8 beacon against paired peers' link secrets across
         * `(epoch - 1, epoch, epoch + 1)` to tolerate +/- 10 minutes of clock skew.
         */
        fun resolveEphemeralBeaconPeer(
            beaconPayload: ByteArray,
            pairedPeerKeys: Map<String, ByteArray>,
            nowMs: Long = System.currentTimeMillis()
        ): String? {
            if (beaconPayload.size < EPHEMERAL_BEACON_TOTAL_LEN || beaconPayload[0] != EPHEMERAL_BEACON_VERSION) {
                return null
            }
            val candidateId = beaconPayload.copyOfRange(1, EPHEMERAL_BEACON_TOTAL_LEN)
            val curEpoch = computeEphemeralBeaconEpoch(nowMs)
            val epochs = longArrayOf(curEpoch, curEpoch - 1L, curEpoch + 1L)
            for ((peerNodeId, keyBytes) in pairedPeerKeys) {
                if (keyBytes.size < 16) continue
                for (ep in epochs) {
                    val expected = computeEphemeralBeaconId(keyBytes, ep)
                    if (java.security.MessageDigest.isEqual(candidateId, expected)) {
                        return peerNodeId
                    }
                }
            }
            return null
        }

        /**
         * 3-Option Location Privacy Selector (`OFF`, `COARSE`, `EXACT`):
         * - `OFF`: returns `0.0 to 0.0` (all zero bytes in `0xCAFE` BLE beacon and `0.0, 0.0` in outgoing JSON packets).
         * - `COARSE`: rounds outgoing latitude and longitude to 2 decimal places (`round(coord * 100.0) / 100.0`, ~1.1 km grid).
         * - `EXACT`: broadcasts full 6-decimal-place hardware GPS precision (`round(coord * 1_000_000.0) / 1_000_000.0`).
         */
        fun applyLocationShareMode(
            lat: Double?,
            lon: Double?,
            mode: com.kostadinosk.pulsemesh.model.LocationShareMode
        ): Pair<Double, Double> {
            if (mode == com.kostadinosk.pulsemesh.model.LocationShareMode.OFF || lat == null || lon == null || (lat == 0.0 && lon == 0.0)) {
                return Pair(0.0, 0.0)
            }
            return when (mode) {
                com.kostadinosk.pulsemesh.model.LocationShareMode.OFF -> Pair(0.0, 0.0)
                com.kostadinosk.pulsemesh.model.LocationShareMode.COARSE -> {
                    val coarseLat = kotlin.math.round(lat * 100.0) / 100.0
                    val coarseLon = kotlin.math.round(lon * 100.0) / 100.0
                    Pair(coarseLat, coarseLon)
                }
                com.kostadinosk.pulsemesh.model.LocationShareMode.EXACT -> {
                    val exactLat = kotlin.math.round(lat * 1_000_000.0) / 1_000_000.0
                    val exactLon = kotlin.math.round(lon * 1_000_000.0) / 1_000_000.0
                    Pair(exactLat, exactLon)
                }
            }
        }

        fun prepareBeaconCoordinates(
            lat: Double?,
            lon: Double?,
            broadcastCoarseLocation: Boolean
        ): Pair<Double?, Double?> {
            if (!broadcastCoarseLocation || lat == null || lon == null || (lat == 0.0 && lon == 0.0)) {
                return Pair(null, null)
            }
            val coarseLat = kotlin.math.round(lat * 100.0) / 100.0
            val coarseLon = kotlin.math.round(lon * 100.0) / 100.0
            return Pair(coarseLat, coarseLon)
        }

        fun normalizeId(id: String): String {
            return id.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-").takeLast(4)
        }

        /**
         * Deterministic GATT Role Staggering to prevent GATT_ERROR 133 collisions when two phones discover each other simultaneously:
         * - If `myNodeId > peerNodeId`: wait `150ms` and initiate `connectGatt`.
         * - If `myNodeId < peerNodeId`: wait `1500ms` and only call `connectGatt` if the peer has not already connected to our `BluetoothGattServer`.
         */
        fun computeGattRoleStaggerDelayMs(myNodeId: String, peerNodeId: String): Long {
            val myInt = normalizeId(myNodeId).toIntOrNull(16) ?: 0
            val peerInt = normalizeId(peerNodeId).toIntOrNull(16) ?: 0
            if (myInt != 0 && peerInt != 0 && myInt != peerInt) {
                return if (myInt > peerInt) 150L else 1500L
            }
            return if (myNodeId >= peerNodeId) 150L else 1500L
        }

        /**
         * Returns true ONLY for short text & SOS packet types eligible for the API 24-28 BLE GATT fallback.
         * Large payloads, voice streams, and background beacons are never sent over GATT fallback.
         */
        fun isEligibleForGattFallback(type: String, payloadBytes: Int, sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
            if (payloadBytes > 2048) return false
            val norm = type.trim().uppercase()
            val allowedTypes = setOf("CHAT", "E2EE_DM", "SOS", "SOS_CLEAR", "KEY_ANNOUNCE", "KEY_REQ", "KEY_RESYNC", "CHAT_ACK", "CHAT_READ")
            if (norm !in allowedTypes) return false
            // GATT is the fallback for API 24-28; on API 29+ L2CAP CoC is primary unless no L2CAP channel exists yet
            return sdkInt <= Build.VERSION_CODES.P || payloadBytes <= 2048
        }

        /**
         * MTU-based binary fragmentation for BLE GATT fallback (`[0x02][msgIdHi][msgIdLo][chunkIdx][totalChunks][data]`).
         * Eliminates fixed `delay()` pacing by sizing each fragment directly to `negotiatedMtu - 3 - 5`.
         */
        fun fragmentForGattMtu(msgId: Int, payload: ByteArray, negotiatedMtu: Int): List<ByteArray> {
            val attPayloadCap = (negotiatedMtu - 3).coerceIn(20, 512)
            val headerLen = 5
            val maxDataPerChunk = (attPayloadCap - headerLen).coerceAtLeast(15)
            val totalChunks = ((payload.size + maxDataPerChunk - 1) / maxDataPerChunk).coerceAtLeast(1)
            require(totalChunks <= 255) { "Payload too large for BLE GATT MTU fragmentation" }
            val out = ArrayList<ByteArray>(totalChunks)
            for (idx in 0 until totalChunks) {
                val start = idx * maxDataPerChunk
                val end = minOf(start + maxDataPerChunk, payload.size)
                val chunkLen = end - start
                val frame = ByteArray(headerLen + chunkLen)
                frame[0] = 0x02
                frame[1] = ((msgId ushr 8) and 0xFF).toByte()
                frame[2] = (msgId and 0xFF).toByte()
                frame[3] = (idx and 0xFF).toByte()
                frame[4] = (totalChunks and 0xFF).toByte()
                if (chunkLen > 0) {
                    System.arraycopy(payload, start, frame, headerLen, chunkLen)
                }
                out.add(frame)
            }
            return out
        }

        fun reassembleGattMtuFragments(fragments: List<ByteArray>): ByteArray? {
            if (fragments.isEmpty()) return null
            val first = fragments.first()
            if (first.size < 5 || first[0] != 0x02.toByte()) return null
            val msgId = ((first[1].toInt() and 0xFF) shl 8) or (first[2].toInt() and 0xFF)
            val total = first[4].toInt() and 0xFF
            if (total <= 0 || fragments.size < total) return null
            val ordered = arrayOfNulls<ByteArray>(total)
            for (f in fragments) {
                if (f.size < 5 || f[0] != 0x02.toByte()) return null
                val fId = ((f[1].toInt() and 0xFF) shl 8) or (f[2].toInt() and 0xFF)
                val idx = f[3].toInt() and 0xFF
                val fTotal = f[4].toInt() and 0xFF
                if (fId != msgId || fTotal != total || idx !in 0 until total) return null
                ordered[idx] = f.copyOfRange(5, f.size)
            }
            val baos = java.io.ByteArrayOutputStream()
            for (part in ordered) {
                if (part == null) return null
                baos.write(part)
            }
            return baos.toByteArray()
        }

        /** Longest unfinished GATT line kept: 32768 characters at up to 3 UTF-8 bytes each. */
        private const val MAX_GATT_PARTIAL_LINE_BYTES = 3 * 32_768

        /**
         * Returns true ONLY for user-triggered packet types allowed on BLE GATT.
         * NEVER sends `HEARTBEAT`, `GPS_BEACON`, or `MUTUAL_PING` over BLE GATT!
         */
        fun isEligibleForBleGattPipe(type: String): Boolean {
            val norm = type.trim().uppercase()
            if (norm.isEmpty()) return false
            if (norm == "HEARTBEAT" || norm == "GPS_BEACON" || norm == "MUTUAL_PING") return false
            return true
        }

        fun isBlockedFakeCallsign(callsign: String): Boolean {
            val c = callsign.trim()
            if (c.isBlank() || !c.any { it.isLetterOrDigit() }) return true
            val lower = c.lowercase()
            return c.equals("Peer Node", ignoreCase = true) ||
                c.equals("Remote Operator", ignoreCase = true) ||
                c.equals("Unknown", ignoreCase = true) ||
                c.equals("Bot", ignoreCase = true) ||
                c.equals("Mesh Peer", ignoreCase = true) ||
                c.equals("Mesh Relay", ignoreCase = true) ||
                c.equals("Bravo Relay", ignoreCase = true) ||
                c.equals("Alpha Relay", ignoreCase = true) ||
                c.equals("Charlie Relay", ignoreCase = true) ||
                c.equals("Delta Relay", ignoreCase = true) ||
                c.equals("Echo Relay", ignoreCase = true) ||
                c.equals("Foxtrot Relay", ignoreCase = true) ||
                c.equals("Relay Node", ignoreCase = true) ||
                c.equals("Relay Bot", ignoreCase = true) ||
                c.equals("Squad Alpha", ignoreCase = true) ||
                c.equals("Alpha-1", ignoreCase = true) ||
                c.equals("bravo_far", ignoreCase = true) ||
                c.equals("Basecamp", ignoreCase = true) ||
                c.equals("Overwatch", ignoreCase = true) ||
                c.equals("Ghost Node", ignoreCase = true) ||
                c.equals("Sentinel", ignoreCase = true) ||
                c.equals("Valkyrie", ignoreCase = true) ||
                c.equals("Security Gateway", ignoreCase = true) ||
                c.equals("Discovered Mesh Peer", ignoreCase = true) ||
                c.equals("N/A", ignoreCase = true) ||
                c.equals("Server", ignoreCase = true) ||
                c.equals("Serve", ignoreCase = true) ||
                c.equals("Demo", ignoreCase = true) ||
                c.equals("Fake", ignoreCase = true) ||
                c.equals("Simulator", ignoreCase = true) ||
                c.equals("Emulator", ignoreCase = true) ||
                c.equals("Test", ignoreCase = true) ||
                c.equals("Test Node", ignoreCase = true) ||
                c.startsWith("Peer Node", ignoreCase = true) ||
                c.startsWith("Peer-", ignoreCase = true) ||
                c.startsWith("Peer ", ignoreCase = true) ||
                c.startsWith("Relay-", ignoreCase = true) ||
                c.startsWith("Ranger-", ignoreCase = true) ||
                c.startsWith("Remote Operator", ignoreCase = true) ||
                c.startsWith("Bot-", ignoreCase = true) ||
                c.startsWith("Phone 1", ignoreCase = true) ||
                c.startsWith("Phone 2", ignoreCase = true) ||
                c.startsWith("Phone-1", ignoreCase = true) ||
                c.startsWith("Phone-2", ignoreCase = true) ||
                lower.endsWith(" relay") ||
                lower.startsWith("phone1") ||
                lower.startsWith("phone2") ||
                lower.startsWith("server-") ||
                lower.startsWith("server ") ||
                lower.startsWith("mock") ||
                lower.contains("phone 1 serv") ||
                lower.contains("fake") ||
                lower.contains("dummy") ||
                lower.contains("simulated") ||
                c.contains("---") ||
                c.contains("———")
        }

        /**
         * Packs the proven 12-byte 0xCAFE Manufacturer Data beacon in AdvertiseData:
         * `[0x50, 0x4D, nodeIdHi, nodeIdLo, batteryPct, hotspotRoleByte, latFloat3B, lonFloat3B]`
         * - Bytes 0..1: `0x50, 0x4D` ('P', 'M')
         * - Bytes 2..3: `nodeIdHi, nodeIdLo`
         * - Byte 4: `batteryPct` (0..100)
         * - Byte 5: `hotspotRoleByte` (bits 0..1 = callStateByte, bit 4 = hotspotHost, bit 7 = isSos)
         * - Bytes 6..8: `latFloat3B` (24-bit signed fixed-point: `(lat * 40000.0).toInt()`)
         * - Bytes 9..11: `lonFloat3B` (24-bit signed fixed-point: `(lon * 40000.0).toInt()`)
         */
        fun pack12ByteCafeBeacon(
            nodeIdHex: String,
            batteryPercent: Int,
            hotspotRoleByte: Int,
            lat: Double?,
            lon: Double?
        ): ByteArray {
            val srcShort = normalizeId(nodeIdHex).toIntOrNull(16) ?: 0
            val batByte = batteryPercent.coerceIn(0, 100).toByte()
            val roleByte = (hotspotRoleByte and 0xFF).toByte()
            val lat24 = if (lat != null && lat != 0.0) {
                (lat.coerceIn(-90.0, 90.0) * 40000.0).toInt()
            } else {
                0
            }
            val lon24 = if (lon != null && lon != 0.0) {
                (lon.coerceIn(-180.0, 180.0) * 40000.0).toInt()
            } else {
                0
            }

            return byteArrayOf(
                0x50.toByte(), // Byte 0: 'P'
                0x4D.toByte(), // Byte 1: 'M'
                ((srcShort ushr 8) and 0xFF).toByte(), // Byte 2: nodeIdHi
                (srcShort and 0xFF).toByte(),          // Byte 3: nodeIdLo
                batByte,                               // Byte 4: batteryPct
                roleByte,                              // Byte 5: hotspotRoleByte
                ((lat24 ushr 16) and 0xFF).toByte(),   // Byte 6: latFloat3B[0]
                ((lat24 ushr 8) and 0xFF).toByte(),    // Byte 7: latFloat3B[1]
                (lat24 and 0xFF).toByte(),             // Byte 8: latFloat3B[2]
                ((lon24 ushr 16) and 0xFF).toByte(),   // Byte 9: lonFloat3B[0]
                ((lon24 ushr 8) and 0xFF).toByte(),    // Byte 10: lonFloat3B[1]
                (lon24 and 0xFF).toByte()              // Byte 11: lonFloat3B[2]
            )
        }

        /**
         * Packs 14-byte 0xCAFE payload for backward-compatible tests/beacons:
         * `[nodeId: 2B | battery: 1B (0..100) | flags: 1B | latMicroDeg: 4B Int | lonMicroDeg: 4B Int | callsignPrefix: 2B]`
         */
        fun pack14ByteCafePayload(
            nodeIdHex: String,
            batteryPercent: Int,
            isSos: Boolean,
            lat: Double?,
            lon: Double?,
            callsign: String
        ): ByteArray {
            val srcShort = normalizeId(nodeIdHex).toIntOrNull(16)?.toShort() ?: 0
            val batByte = batteryPercent.coerceIn(0, 100).toByte()
            val flagsByte: Byte = if (isSos) 1 else 0
            val latMicro = if (lat != null && lat != 0.0) (lat * 10_000_000.0).toInt() else 0
            val lonMicro = if (lon != null && lon != 0.0) (lon * 10_000_000.0).toInt() else 0
            val csPrefix = callsign.padEnd(2, ' ').take(2).toByteArray(Charsets.US_ASCII)

            val buffer = ByteBuffer.allocate(14)
            buffer.putShort(srcShort)
            buffer.put(batByte)
            buffer.put(flagsByte)
            buffer.putInt(latMicro)
            buffer.putInt(lonMicro)
            buffer.put(if (csPrefix.isNotEmpty()) csPrefix[0] else 'P'.code.toByte())
            buffer.put(if (csPrefix.size > 1) csPrefix[1] else 'M'.code.toByte())
            return buffer.array()
        }

        /**
         * Unpacks:
         * 1) 12-byte `[0x50, 0x4D, nodeIdHi, nodeIdLo, batteryPct, hotspotRoleByte, latFloat3B, lonFloat3B]`
         *    - Bit 0 (0x01) of hotspotRoleByte = isHotspotHost (1 = hosting Wi-Fi Direct / Local Hotspot)
         *    - Bits 1..2 (0x06) of hotspotRoleByte = callStateByte
         *    - Bit 7 (0x80) of hotspotRoleByte = isSos
         * 2) 14-byte legacy `[nodeId: 2B | battery: 1B | flags: 1B | latMicroDeg: 4B | lonMicroDeg: 4B | callsignPrefix: 2B]`
         */
        fun unpackCafePayload(mfgBytes: ByteArray): DecodedCafeBeacon? {
            if (mfgBytes.size == 12 && mfgBytes[0] == 0x50.toByte() && mfgBytes[1] == 0x4D.toByte()) {
                val srcShort = ((mfgBytes[2].toInt() and 0xFF) shl 8) or (mfgBytes[3].toInt() and 0xFF)
                val bat = (mfgBytes[4].toInt() and 0xFF).coerceIn(0, 100)
                val roleByte = mfgBytes[5].toInt() and 0xFF
                val isHost = (roleByte and 0x01) != 0
                val callState = (roleByte ushr 1) and 0x03
                val isSosFlag = (roleByte and 0x80) != 0

                val lat24 = (mfgBytes[6].toInt() shl 16) or
                    ((mfgBytes[7].toInt() and 0xFF) shl 8) or
                    (mfgBytes[8].toInt() and 0xFF)
                val lon24 = (mfgBytes[9].toInt() shl 16) or
                    ((mfgBytes[10].toInt() and 0xFF) shl 8) or
                    (mfgBytes[11].toInt() and 0xFF)

                val lat = if (lat24 != 0) lat24 / 40000.0 else null
                val lon = if (lon24 != 0) lon24 / 40000.0 else null

                return DecodedCafeBeacon(
                    nodeIdHex = "0x%04X".format(srcShort),
                    batteryPercent = bat,
                    flags = roleByte,
                    latitude = lat,
                    longitude = lon,
                    callsignPrefix = "PM",
                    callStateByte = callState,
                    hotspotRoleByte = roleByte,
                    targetNodeIdHex = "ALL",
                    isHotspotHost = isHost,
                    isSos = isSosFlag
                )
            }

            // Strict validation for legacy 14-byte PulseMesh beacons so random non-PulseMesh 0xCAFE devices never spawn fake peers
            if (mfgBytes.size != 14) return null
            val buffer = ByteBuffer.wrap(mfgBytes)
            val srcShort = buffer.short
            val batByte = buffer.get()
            val flagsByte = buffer.get()
            val latMicro = buffer.int
            val lonMicro = buffer.int
            val b0 = buffer.get()
            val b1 = buffer.get()
            val c0 = b0.toInt() and 0xFF
            val c1 = b1.toInt() and 0xFF
            if (c0 !in 0x20..0x7E || c1 !in 0x20..0x7E) return null
            val csPrefix = String(byteArrayOf(b0, b1), Charsets.US_ASCII).trim()
            if (csPrefix.isBlank() || !csPrefix.any { it.isLetterOrDigit() }) return null

            val batRaw = batByte.toInt() and 0xFF
            val flagsInt = flagsByte.toInt() and 0xFF
            if (batRaw > 100 || flagsInt > 1) return null

            val nodeIdHex = "0x%04X".format(srcShort)
            val bat = batRaw.coerceIn(0, 100)
            val lat = if (latMicro != 0) latMicro / 10_000_000.0 else null
            val lon = if (lonMicro != 0) lonMicro / 10_000_000.0 else null

            return DecodedCafeBeacon(
                nodeIdHex = nodeIdHex,
                batteryPercent = bat,
                flags = flagsInt,
                latitude = lat,
                longitude = lon,
                callsignPrefix = csPrefix,
                callStateByte = CALL_STATE_BYTE_IDLE,
                hotspotRoleByte = 0,
                targetNodeIdHex = "ALL",
                isHotspotHost = false,
                isSos = (flagsInt == 1)
            )
        }
    }

    private val advMutex = Mutex()

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter = bluetoothManager?.adapter

    private val _telemetry = MutableStateFlow(BleMeshTelemetry())
    val telemetry: StateFlow<BleMeshTelemetry> = _telemetry.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<WireMeshPacket>(
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val incomingPackets: SharedFlow<WireMeshPacket> = _incomingPackets.asSharedFlow()

    val l2capTransport = BleL2capTransport(
        scope = scope,
        bluetoothAdapterProvider = { bluetoothAdapter },
        isBleReady = { isBleHardwareReady() },
        onJsonLineReceived = { line, device ->
            handleIncomingL2capLine(line, device)
        },
        onActiveChannelsChanged = { count, psm ->
            _telemetry.update { it.copy(activeL2capChannelsCount = count, localL2capPsm = psm) }
        }
    )

    fun hasActiveL2capChannel(): Boolean = l2capTransport.hasActiveChannel()

    val seenPacketIds = BoundedPacketDedupCache(maxEntries = 4096, ttlMs = 15L * 60L * 1000L)
    var getLocalBeaconKeyBytes: () -> ByteArray = {
        val raw = ByteArray(32)
        java.security.SecureRandom().nextBytes(raw)
        raw
    }
    var getPairedPeerBeaconKeys: () -> Map<String, ByteArray> = { emptyMap() }
    var allowLegacyCafeBeaconParsing: () -> Boolean = { true }
    var compatibilityModeAdvertiseLegacy: () -> Boolean = { true }
    private val compatAdvToggle = java.util.concurrent.atomic.AtomicBoolean(false)
    val discoveredDevices = ConcurrentHashMap<String, BluetoothDevice>()
    val connectedServerDevices = ConcurrentHashMap<String, BluetoothDevice>()
    val knownPeerCallsigns = ConcurrentHashMap<String, String>()
    val knownPeerHotspotSsids = ConcurrentHashMap<String, String>()
    val peerMacByNodeId = ConcurrentHashMap<String, String>()
    val peerNodeIdByMac = ConcurrentHashMap<String, String>()
    private val retiredNodes = com.kostadinosk.pulsemesh.util.RetiredNodes()
    var isIdentitySetupInProgress: () -> Boolean = { false }

    fun markPeerRetired(oldNodeId: String) {
        val norm = normalizeId(oldNodeId)
        if (norm.isBlank()) return
        retiredNodes.retire(oldNodeId)
        val hex = "0x$norm"
        peerIsHotspotHost.remove(norm)
        peerIsHotspotHost.remove(hex)
        peerIsHotspotHost.remove(oldNodeId)
        knownPeerHotspotSsids.remove(norm)
        knownPeerHotspotSsids.remove(hex)
        knownPeerCallsigns.remove(norm)
        knownPeerCallsigns.remove(hex)
        peerLastRssi.remove(norm)
        peerLastRssi.remove(hex)
    }

    fun isPeerRetired(nodeId: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        retiredNodes.isRetired(nodeId, nowMs)

    fun endRetirement(nodeId: String) = retiredNodes.clear(nodeId)

    /** Remembers which radio address last spoke for a node. Relayed packets share one, so it proves nothing. */
    private fun recordMacForPeerNode(mac: String?, rawNodeId: String) {
        val cleanMac = mac?.trim()?.takeIf { it.isNotBlank() } ?: return
        val normNew = normalizeId(rawNodeId)
        if (normNew.isBlank() || normNew == normalizeId(localNodeId())) return
        peerNodeIdByMac[cleanMac] = normNew
        peerMacByNodeId[normNew] = cleanMac
        peerMacByNodeId["0x$normNew"] = cleanMac
    }

    private val connectedGattPeers = ConcurrentHashMap<String, BluetoothGatt>()
    val connectedGattClients = ConcurrentHashMap<String, BluetoothGatt>()
    private val gattClientLastActivityMs = ConcurrentHashMap<String, Long>()
    val peerIsHotspotHost = ConcurrentHashMap<String, Boolean>()
    val peerLastRssi = ConcurrentHashMap<String, Int>()
    val peerLastRssiByMac = ConcurrentHashMap<String, Int>()
    val peerLastBlePhy = ConcurrentHashMap<String, String>()
    val pendingGattConnects: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val gattServicesReadyPeers = ConcurrentHashMap<String, Boolean>()
    val clientNegotiatedMtuMap = ConcurrentHashMap<String, Int>()
    private val gattRxBuffers = ConcurrentHashMap<String, java.io.ByteArrayOutputStream>()
    private val lastReverseHeartbeatSentMs = ConcurrentHashMap<String, Long>()

    // Single Mutex + dedicated channels for strictly serialized BLE GATT JSON transmissions
    val gattSendMutex = Mutex()
    val gattTxMutex: Mutex get() = gattSendMutex
    val gattTxChannel = Channel<String>(capacity = 30, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    // 1-slot latest-frame buffer for VOICE packets over BLE GATT 0000CAFF
    val bleVoiceTxChannel = Channel<String>(capacity = 3, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    // File chunks wait in their own queue: they neither push out messages nor are pushed out by newer chunks.
    /** Set by the app: the whole ID behind the short one that a packet may be addressed to. */
    var fullIdOf: (String) -> String = { it }

    /** True if [dstNodeId] is at the other end of an L2CAP channel, so it needs no second copy over GATT. */
    private fun isOnL2cap(dstNodeId: String) = l2capTransport.reaches(fullIdOf(dstNodeId))

    /** Only tests set it: what is written to GATT. */
    @Volatile
    internal var gattLineTapForTest: ((String) -> Unit)? = null

    private val bulkTxChannel = Channel<String>(capacity = Channel.UNLIMITED)
    private val bulkTxPending = java.util.concurrent.atomic.AtomicInteger()

    /** File chunks that have not gone out yet. Who sends a file waits while there are some. */
    fun pendingFileFrames(): Int = bulkTxPending.get()
    private var gattTxConsumerJob: Job? = null
    private val clientDescriptorAckMap = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val clientCharWriteAckMap = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    @Volatile
    var isBleVoiceSendingNow: Boolean = false
        private set

    var onRawJsonPacketReceived: ((String) -> Unit)? = null
    var onGattPeerConnectedForKeyExchange: ((peerNodeId: String?) -> Unit)? = null
    var onPeerBleDiscovered: ((peerNodeId: String, callsign: String, rssi: Int, isHotspotHost: Boolean) -> Unit)? = null
    var onImmediatePeerRegistered: ((
        nodeId: String,
        callsign: String,
        lat: Double?,
        lng: Double?,
        battery: Int?,
        rssi: Int,
        isHotspotHost: Boolean,
        transport: String
    ) -> Unit)? = null
    var getPendingDtnJsonForPeer: ((peerNodeId: String) -> List<String>)? = null

    private var bleAdvertiser: BluetoothLeAdvertiser? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var gattServer: BluetoothGattServer? = null
    private var extendedAdvSetCallback: Any? = null
    private var codedPhyStaggerJob: Job? = null
    private var shortChatScanRespJob: Job? = null

    private var periodicBeaconJob: Job? = null
    private var scannerRestartLoopJob: Job? = null
    private var bondedDevicesJob: Job? = null
    private var isRunning = false
    private var isAdvertiserStarted = false
    private var beaconCycleCounter = 0

    @Volatile
    var localHotspotPassphrase: String = ""

    @Volatile
    var localHotspotSsid: String = ""

    var onPeerHotspotPassphraseDiscovered: ((nodeIdHex: String, ssidHint: String, passphrase: String) -> Unit)? = null

    @Volatile
    var currentCallStateByte: Int = CALL_STATE_BYTE_IDLE
        private set

    @Volatile
    var currentCallTargetNodeId: String = "ALL"
        private set

    private var callEndedResetJob: Job? = null
    private val lastPeerCallStateByte = ConcurrentHashMap<String, Int>()
    private val lastPeerCallStateEmitMs = ConcurrentHashMap<String, Long>()

    init {
        startGattTxChannelConsumer()
    }

    /**
     * Clears any queued voice frames from the outgoing BLE queue so `CALL_RING`, `CALL_ACCEPT`,
     * `CALL_END`, or `CHAT` control signals transmit immediately with zero delay.
     */
    fun clearPendingBleVoiceQueue() {
        while (bleVoiceTxChannel.tryReceive().isSuccess) {
            // Drain queued JSON BLE voice frames
        }
    }

    private fun startGattTxChannelConsumer() {
        if (gattTxConsumerJob?.isActive == true) return
        gattTxConsumerJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                // Always prioritize control/chat packets in gattTxChannel before voice frames
                val priorityControlJson = gattTxChannel.tryReceive().getOrNull()
                if (priorityControlJson != null) {
                    l2capTransport.sendJsonLine(priorityControlJson)
                    sendGattPacketSerialized(priorityControlJson)
                    continue
                }
                val voiceJson = bleVoiceTxChannel.tryReceive().getOrNull()
                if (voiceJson != null) {
                    isBleVoiceSendingNow = true
                    try {
                        // Prefer zero-chunk L2CAP CoC stream when connected; fallback to GATT 0xCAFF chunks
                        if (l2capTransport.sendJsonLine(voiceJson)) {
                            voiceFramesSentL2cap++
                        } else {
                            sendGattPacketSerialized(voiceJson)
                            voiceFramesSentGatt++
                        }
                    } finally {
                        isBleVoiceSendingNow = false
                    }
                    logVoiceStatsIfDue()
                    continue
                }
                val fileChunkJson = bulkTxChannel.tryReceive().getOrNull()
                if (fileChunkJson != null) {
                    try {
                        // L2CAP may have taken it only for someone else: then it goes over GATT too.
                        val chunk = CompactMeshProtocol.decodeLineAuto(fileChunkJson, "BLE L2CAP")
                        val isThere = chunk != null && l2capTransport.sendCompactOrJson(chunk, useCompactBinary = true) &&
                            isOnL2cap(chunk.dstNodeId)
                        if (!isThere) sendGattPacketSerialized(fileChunkJson)
                    } finally {
                        bulkTxPending.decrementAndGet()
                    }
                    continue
                }
                delay(8L)
            }
        }
    }

    private fun refreshGattConnectionTelemetry() {
        val serverList = connectedServerDevices.keys.sorted()
        val clientList = connectedGattClients.keys.sorted().map { addr ->
            val mtu = clientNegotiatedMtuMap[addr] ?: 23
            val ready = if (gattServicesReadyPeers[addr] == true) "READY" else "HANDSHAKE"
            "$addr (MTU:$mtu $ready)"
        }
        val symmetric = serverList.isNotEmpty() && connectedGattClients.isNotEmpty()
        ConnectionDoctor.updateBleState(
            connectedGattLinks = maxOf(serverList.size, connectedGattClients.size),
            connectedL2capLinks = if (l2capTransport.hasActiveChannel()) 1 else 0,
            activeHandshakes = handshakeGuard.activeCount(),
            blacklistedMacs = handshakeGuard.blacklistedCount()
        )
        _telemetry.update {
            it.copy(
                connectedServerDeviceAddresses = serverList,
                connectedGattClientAddresses = clientList,
                isTwoWayGattSymmetric = symmetric,
                activePeersCount = maxOf(serverList.size, connectedGattClients.size)
            )
        }
    }

    /**
     * Single persistent AdvertiseCallback instance at the class level so stopAdvertising(mainAdvCallback)
     * always releases the active Android BLE advertiser slot cleanly.
     */
    private val mainAdvCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertiserStarted = true
            ConnectionDoctor.updateBleState(
                enabled = true,
                permissionsOk = true,
                advertising = true,
                lastAdvFailureCode = 0,
                lastAdvFailureLabel = "OK"
            )
            ConnectionDoctor.record("BLE", "ADV_STARTED", "V2 UUID active")
            _telemetry.update {
                it.copy(
                    isAdvertising = true,
                    bleTxStatus = "BLE TX: ACTIVE (V2 Ephemeral)",
                    statusText = "BLE V2 Active (${it.txFramesCount} TX)"
                )
            }
        }

        override fun onStartFailure(errorCode: Int) {
            if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) {
                isAdvertiserStarted = true
                ConnectionDoctor.updateBleState(advertising = true, lastAdvFailureCode = errorCode, lastAdvFailureLabel = "ALREADY_STARTED (3)")
                _telemetry.update {
                    it.copy(
                        isAdvertising = true,
                        bleTxStatus = "BLE TX: ACTIVE (V2 Ephemeral)"
                    )
                }
                return
            }
            isAdvertiserStarted = false
            val errDesc = when (errorCode) {
                ADVERTISE_FAILED_DATA_TOO_LARGE -> "DATA TOO LARGE (1)"
                ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "TOO MANY ADVERTISERS (2)"
                ADVERTISE_FAILED_INTERNAL_ERROR -> "INTERNAL ERROR (4)"
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "UNSUPPORTED (5)"
                else -> "CODE $errorCode"
            }
            ConnectionDoctor.updateBleState(
                advertising = false,
                lastAdvFailureCode = errorCode,
                lastAdvFailureLabel = errDesc
            )
            ConnectionDoctor.record("BLE", "ADV_FAILED_$errorCode", errDesc)
            _telemetry.update {
                it.copy(
                    isAdvertising = false,
                    bleTxStatus = "BLE TX ERROR: $errDesc",
                    statusText = "Adv Error: $errDesc"
                )
            }
        }
    }

    /**
     * Updates the 12-byte 0xCAFE AdvertiseData beacon and 12-byte Callsign in 0xCAFF ScanResponse.
     */
    @SuppressLint("MissingPermission")
    suspend fun updateBleBroadcast(advBytes12: ByteArray, scanRespBytes12: ByteArray) {
        if (isIdentitySetupInProgress()) {
            advMutex.withLock {
                runCatching { bleAdvertiser?.stopAdvertising(mainAdvCallback) }
                isAdvertiserStarted = false
            }
            return
        }
        if (!isBleHardwareReady()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !checkBtPermission(android.Manifest.permission.BLUETOOTH_ADVERTISE)
        ) {
            return
        }
        val safeAdvBytes = if (advBytes12.size > 12) advBytes12.copyOf(12) else advBytes12
        val safeScanRespBytes = if (scanRespBytes12.size > 12) scanRespBytes12.copyOf(12) else scanRespBytes12

        advMutex.withLock {
            runCatching {
                bleAdvertiser = bluetoothAdapter?.bluetoothLeAdvertiser ?: return@runCatching
                runCatching {
                    bleAdvertiser?.stopAdvertising(mainAdvCallback)
                }
                delay(70L)

                val settings = AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                    .setConnectable(true)
                    .setTimeout(0)
                    .build()

                val ephemeralPayload = packMinimalEphemeralBeacon(getLocalBeaconKeyBytes())
                val compatTx = compatibilityModeAdvertiseLegacy()
                val sendLegacySlot = compatTx && safeAdvBytes.size >= 12 && compatAdvToggle.getAndSet(!compatAdvToggle.get())
                ConnectionDoctor.updateBleState(compatLegacyAdvertise = compatTx)

                val advData: AdvertiseData
                val scanRespData: AdvertiseData
                if (sendLegacySlot) {
                    // Legacy 2.1.x compatibility slot (19B adv + 16B scanResp <= 31B budget; location governed by locationShareMode)
                    advData = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .setIncludeTxPowerLevel(false)
                        .addManufacturerData(MANUFACTURER_ID_CAFE, safeAdvBytes)
                        .build()
                    scanRespData = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .setIncludeTxPowerLevel(false)
                        .apply {
                            if (safeScanRespBytes.isNotEmpty()) {
                                addManufacturerData(MANUFACTURER_ID_CAFF, safeScanRespBytes)
                            }
                        }
                        .build()
                } else {
                    // Primary V2 slot (21B adv + 27B scanResp <= 31B budget)
                    advData = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .setIncludeTxPowerLevel(false)
                        .addServiceUuid(MESH_SERVICE_PARCEL_UUID_V2)
                        .build()
                    scanRespData = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .setIncludeTxPowerLevel(false)
                        .addServiceData(MESH_SERVICE_PARCEL_UUID_V2, ephemeralPayload)
                        .build()
                }

                bleAdvertiser?.startAdvertising(settings, advData, scanRespData, mainAdvCallback)

                _telemetry.update { it.copy(txFramesCount = it.txFramesCount + 1) }

                // Secondary Long-Range PHY_LE_CODED Advertiser (Staggered 800ms after Primary 1M succeeds & Non-Blocking)
                codedPhyStaggerJob?.cancel()
                codedPhyStaggerJob = scope.launch(Dispatchers.IO) {
                    delay(800L)
                    if (isRunning && isAdvertiserStarted) {
                        startOptionalCodedPhyExtendedBroadcast(ephemeralPayload, ByteArray(0))
                    }
                }
            }
        }
    }

    /**
     * Briefly broadcasts a short chat burst inside the 12-byte 0xCAFF ScanResponse (`M:<text>`)
     * for 1,200ms as an instant connectionless backup alongside BLE GATT + UDP/TCP.
     */
    @SuppressLint("MissingPermission")
    fun broadcastShortChatInScanResponse(shortText: String) {
        if (shortText.isBlank() || !isBleHardwareReady()) return
        shortChatScanRespJob?.cancel()
        shortChatScanRespJob = scope.launch(Dispatchers.IO) {
            val (rawLat, rawLng) = getCurrentLocation()
            val (lat, lng) = applyLocationShareMode(rawLat, rawLng, getLocationShareMode())
            val hostBit = if (getHotspotRoleByte() != 0) 0x01 else 0x00
            val combinedRoleByte = hostBit or ((currentCallStateByte and 0x03) shl 1)
            val adv12 = pack12ByteCafeBeacon(
                nodeIdHex = localNodeId(),
                batteryPercent = getBatteryPercent(),
                hotspotRoleByte = combinedRoleByte,
                lat = lat,
                lon = lng
            )
            val taggedBytes = ("M:" + shortText.trim()).toByteArray(Charsets.UTF_8).let {
                if (it.size > 12) it.copyOf(12) else it
            }
            updateBleBroadcast(adv12, taggedBytes)
            delay(1_200L)
            val csBytes = localCallsign().take(12).toByteArray(Charsets.UTF_8)
            updateBleBroadcast(adv12, csBytes)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startOptionalCodedPhyExtendedBroadcast(advBytes12: ByteArray, scanRespBytes12: ByteArray) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val adapter = bluetoothAdapter ?: return
        val adv = bleAdvertiser ?: return
        runCatching {
            if (!adapter.isLeExtendedAdvertisingSupported || !adapter.isLeCodedPhySupported) return@runCatching
            (extendedAdvSetCallback as? AdvertisingSetCallback)?.let { prevCb ->
                runCatching { adv.stopAdvertisingSet(prevCb) }
            }
            val setParams = AdvertisingSetParameters.Builder()
                .setLegacyMode(false)
                .setConnectable(false)
                .setScannable(false)
                // True Bluetooth 5 Long Range (+12 dB / up to 4x range): primary AND secondary on PHY_LE_CODED
                // (while the primary legacy 1M advertising set remains active for older Bluetooth 4.x phones)
                .setPrimaryPhy(BluetoothDevice.PHY_LE_CODED)
                .setSecondaryPhy(BluetoothDevice.PHY_LE_CODED)
                .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
                .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
                .build()
            val extBuilder = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceUuid(MESH_SERVICE_PARCEL_UUID_V2)
                .addServiceData(MESH_SERVICE_PARCEL_UUID_V2, advBytes12)
            val setCb = object : AdvertisingSetCallback() {
                override fun onAdvertisingSetStarted(
                    advertisingSet: AdvertisingSet?,
                    txPower: Int,
                    status: Int
                ) {
                    if (status == ADVERTISE_FAILED_TOO_MANY_ADVERTISERS || status != ADVERTISE_SUCCESS) {
                        // Keep the primary 1M advertiser running untouched
                        extendedAdvSetCallback = null
                    }
                }
            }
            extendedAdvSetCallback = setCb
            adv.startAdvertisingSet(setParams, extBuilder.build(), null, null, null, setCb)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            result ?: return
            handleRawScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            results?.forEach { handleRawScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            _telemetry.update {
                it.copy(isScanning = false, statusText = "Scan failed ($errorCode)")
            }
        }
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        initGattServer()
        l2capTransport.startServer()
        startScannerRestartLoop()
        startPeriodicBeacon()
        startBondedDevicesProbe()
    }

    fun stop() {
        isRunning = false
        setCallWakeLockHeld(false)
        isAdvertiserStarted = false
        periodicBeaconJob?.cancel()
        scannerRestartLoopJob?.cancel()
        bondedDevicesJob?.cancel()
        codedPhyStaggerJob?.cancel()
        codedPhyStaggerJob = null
        shortChatScanRespJob?.cancel()
        shortChatScanRespJob = null
        callEndedResetJob?.cancel()
        callEndedResetJob = null

        stopOffGridScanner()
        stopAdvertising()
        l2capTransport.stop()

        try { gattServer?.close() } catch (_: Exception) {}
        gattServer = null
        for (gatt in connectedGattClients.values) {
            try { gatt.close() } catch (_: Exception) {}
        }
        connectedGattClients.clear()
        connectedGattPeers.clear()
        connectedServerDevices.clear()
        pendingGattConnects.clear()
        gattServicesReadyPeers.clear()
        gattReconnectFailures.clear()
        clientNegotiatedMtuMap.clear()
        gattRxBuffers.clear()
        clientDescriptorAckMap.clear()
        clientCharWriteAckMap.clear()
        refreshGattConnectionTelemetry()
    }

    private fun checkBtPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun isBleHardwareReady(): Boolean {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return false
        }
        val adapter = bluetoothAdapter ?: return false
        if (!adapter.isEnabled) return false
        try {
            if (adapter.state != BluetoothAdapter.STATE_ON) return false
        } catch (_: Exception) {
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!checkBtPermission(android.Manifest.permission.BLUETOOTH_CONNECT)) {
                return false
            }
        }
        return true
    }

    fun initIfReady() {
        if (isRunning && isBleHardwareReady()) {
            initGattServer()
            l2capTransport.startServer()
            startScannerRestartLoop()
            startBondedDevicesProbe()
        }
    }

    @SuppressLint("MissingPermission")
    fun forceTwoWayGattReDiscovery() {
        scope.launch(Dispatchers.IO) {
            pendingGattConnects.clear()
            if (isBleHardwareReady()) {
                stopOffGridScanner()
                delay(120L)
                startOffGridScanner()
            }

            val allKnownDevices = LinkedHashMap<String, BluetoothDevice>()
            for ((addr, dev) in connectedServerDevices) {
                allKnownDevices[addr] = dev
            }
            for ((addr, dev) in discoveredDevices) {
                allKnownDevices[addr] = dev
            }
            runCatching {
                bluetoothAdapter?.bondedDevices?.forEach { dev ->
                    if (dev.address != null) {
                        allKnownDevices[dev.address] = dev
                    }
                }
            }

            for ((addr, dev) in allKnownDevices) {
                val existingClient = connectedGattClients[addr]
                if (existingClient != null) {
                    if (gattServicesReadyPeers[addr] != true) {
                        runCatching {
                            existingClient.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                            val req = existingClient.requestMtu(517)
                            if (!req) existingClient.discoverServices()
                        }
                    }
                } else {
                    triggerGattReverseHandshake(dev, peerNodeIdByMac[addr])
                }
            }

            refreshGattConnectionTelemetry()
        }
    }

    @SuppressLint("MissingPermission")
    fun initGattServer() {
        if (gattServer != null || !isBleHardwareReady()) return

        runCatching {
            val serverCallback = object : BluetoothGattServerCallback() {
                override fun onConnectionStateChange(device: BluetoothDevice?, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED && device != null) {
                        connectedServerDevices[device.address] = device
                        discoveredDevices[device.address] = device
                        refreshGattConnectionTelemetry()
                        if (!connectedGattClients.containsKey(device.address)) {
                            triggerGattReverseHandshake(device, peerNodeIdByMac[device.address])
                        }
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED && device != null) {
                        connectedServerDevices.remove(device.address)
                        refreshGattConnectionTelemetry()
                    }
                }

                override fun onDescriptorWriteRequest(
                    device: BluetoothDevice?,
                    requestId: Int,
                    descriptor: BluetoothGattDescriptor?,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray?
                ) {
                    if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    if (device != null) {
                        connectedServerDevices[device.address] = device
                        discoveredDevices[device.address] = device
                        refreshGattConnectionTelemetry()
                        val peerIdHint = peerNodeIdByMac[device.address]
                        onGattPeerConnectedForKeyExchange?.invoke(peerIdHint)
                        notifyServerDeviceDtnIfPending(device, peerIdHint)
                        if (!connectedGattClients.containsKey(device.address)) {
                            triggerGattReverseHandshake(device, peerIdHint)
                        }
                    }
                }

                override fun onCharacteristicWriteRequest(
                    device: BluetoothDevice?,
                    requestId: Int,
                    characteristic: BluetoothGattCharacteristic?,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray?
                ) {
                    if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    if (device != null) {
                        connectedServerDevices[device.address] = device
                        discoveredDevices[device.address] = device
                        refreshGattConnectionTelemetry()
                    }
                    if ((characteristic?.uuid == MESH_CHAR_UUID_V2 || characteristic?.uuid == VOICE_CHAR_UUID) && value != null) {
                        handleIncomingGattPayload(value, device)
                        if (device != null && !connectedGattClients.containsKey(device.address)) {
                            triggerGattReverseHandshake(device, peerNodeIdByMac[device.address])
                        }
                    }
                }

                override fun onMtuChanged(device: BluetoothDevice?, mtu: Int) {
                    super.onMtuChanged(device, mtu)
                    if (device != null) {
                        clientNegotiatedMtuMap[device.address] = mtu
                    }
                }

                override fun onCharacteristicReadRequest(
                    device: BluetoothDevice?,
                    requestId: Int,
                    offset: Int,
                    characteristic: BluetoothGattCharacteristic?
                ) {
                    runCatching {
                        gattServer?.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_SUCCESS,
                            0,
                            ByteArray(0)
                        )
                    }
                    if (device != null) {
                        connectedServerDevices[device.address] = device
                        discoveredDevices[device.address] = device
                        refreshGattConnectionTelemetry()
                        if (!connectedGattClients.containsKey(device.address)) {
                            triggerGattReverseHandshake(device, peerNodeIdByMac[device.address])
                        }
                    }
                }
            }

            val server = bluetoothManager?.openGattServer(context, serverCallback) ?: return@runCatching
            gattServer = server
            // Custom 128-bit service UUID. Plain (non-bonded) permissions: payloads are already signed and
            // end-to-end encrypted by the app, and encrypted GATT permissions force a system pairing dialog.
            val service = BluetoothGattService(MESH_SERVICE_UUID_V2, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val meshCharV2 = BluetoothGattCharacteristic(
                MESH_CHAR_UUID_V2,
                BluetoothGattCharacteristic.PROPERTY_READ or
                    BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                    BluetoothGattCharacteristic.PROPERTY_INDICATE,
                BluetoothGattCharacteristic.PERMISSION_READ or
                    BluetoothGattCharacteristic.PERMISSION_WRITE
            )
            val cccdDescriptor = BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
            )
            meshCharV2.addDescriptor(cccdDescriptor)
            service.addCharacteristic(meshCharV2)

            server.addService(service)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startScannerRestartLoop() {
        scannerRestartLoopJob?.cancel()
        scannerRestartLoopJob = scope.launch(Dispatchers.IO) {
            while (isActive && isRunning) {
                val profile = getBatteryProfile()
                if (isBleHardwareReady()) {
                    startOffGridScanner()
                }
                if (profile.bleScanOffMs <= 0L) {
                    // Turbo mode: continuous scan with 25s Android stack refresh
                    delay(25_000L)
                    if (isActive && isRunning && isBleHardwareReady()) {
                        stopOffGridScanner()
                        delay(100L)
                    }
                } else {
                    // Balanced / Expedition duty cycle: scan for ON window, sleep radio for OFF window
                    delay(profile.bleScanOnMs)
                    if (isActive && isRunning && isBleHardwareReady()) {
                        stopOffGridScanner()
                    }
                    delay(profile.bleScanOffMs)
                }
            }
        }
    }

    val handshakeGuard: BleHandshakeGuard = BleHandshakeGuard()

    private val gattReconnectFailures = java.util.concurrent.ConcurrentHashMap<String, Int>()

    @Volatile
    private var lastMatchedBleScanMs: Long = 0L

    private var scanFallbackWatchdogJob: Job? = null

    @SuppressLint("MissingPermission")
    fun startOffGridScanner() {
        if (!isBleHardwareReady()) {
            ConnectionDoctor.updateBleState(enabled = false, scanning = false)
            ConnectionDoctor.record("BLE", "SCAN_SKIP_HW_NOT_READY", "Bluetooth adapter off or unavailable")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !checkBtPermission(android.Manifest.permission.BLUETOOTH_SCAN)) {
            ConnectionDoctor.updateBleState(permissionsOk = false, scanning = false)
            ConnectionDoctor.record("BLE", "SCAN_SKIP_NO_PERMISSION", "Missing BLUETOOTH_SCAN")
            return
        }

        val scanMode = when (getBatteryProfile()) {
            com.kostadinosk.pulsemesh.model.BatteryPowerProfile.EXPEDITION -> ScanSettings.SCAN_MODE_LOW_POWER
            com.kostadinosk.pulsemesh.model.BatteryPowerProfile.BALANCED -> ScanSettings.SCAN_MODE_BALANCED
            com.kostadinosk.pulsemesh.model.BatteryPowerProfile.TURBO -> ScanSettings.SCAN_MODE_LOW_LATENCY
        }

        runCatching {
            bleScanner = bluetoothAdapter?.bluetoothLeScanner
            bleScanner?.stopScan(scanCallback)
            scanFallbackWatchdogJob?.cancel()

            val standardSettings = ScanSettings.Builder()
                .setScanMode(scanMode)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                .build()

            val legacyRx = allowLegacyCafeBeaconParsing()
            val hardwareFilters = buildScanFilters(legacyEnabled = legacyRx)
            val filterNames = describeScanFilters(legacyEnabled = legacyRx)
            var scanStarted = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                bluetoothAdapter?.isLeExtendedAdvertisingSupported == true
            ) {
                try {
                    val extSettings = ScanSettings.Builder()
                        .setScanMode(scanMode)
                        .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                        .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                        .setLegacy(false)
                        .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                        .build()
                    bleScanner?.startScan(hardwareFilters, extSettings, scanCallback)
                    scanStarted = true
                } catch (t: Throwable) {
                    ConnectionDoctor.record("BLE", "SCAN_EXT_FAILED", t.javaClass.simpleName)
                    scanStarted = false
                }
            }

            if (!scanStarted) {
                runCatching {
                    bleScanner?.startScan(hardwareFilters, standardSettings, scanCallback)
                }.onFailure { err ->
                    ConnectionDoctor.record("BLE", "SCAN_FILTERED_FAILED", err.javaClass.simpleName)
                    bleScanner?.startScan(emptyList<ScanFilter>(), standardSettings, scanCallback)
                    ConnectionDoctor.updateBleState(unfilteredFallbackActive = true)
                }
            }

            val scanStartMs = System.currentTimeMillis()
            ConnectionDoctor.updateBleState(
                enabled = true,
                permissionsOk = true,
                scanning = true,
                activeScanFilters = filterNames,
                unfilteredFallbackActive = false,
                compatLegacyReceive = legacyRx
            )
            ConnectionDoctor.record("BLE", "SCAN_STARTED", filterNames.joinToString("+"))

            // Task 1: Software-filtered unfiltered fallback if no matching scan arrives in 15s while screen is on
            scanFallbackWatchdogJob = scope.launch(Dispatchers.IO) {
                delay(SCAN_FALLBACK_TIMEOUT_MS)
                if (!isRunning) return@launch
                if (lastMatchedBleScanMs >= scanStartMs) return@launch
                val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager }.getOrNull()
                if (pm != null && !pm.isInteractive) {
                    ConnectionDoctor.record("BLE", "SCAN_FALLBACK_DEFERRED_SCREEN_OFF", "Screen off at 15s")
                    return@launch
                }
                runCatching {
                    bleScanner?.stopScan(scanCallback)
                    bleScanner?.startScan(emptyList<ScanFilter>(), standardSettings, scanCallback)
                    ConnectionDoctor.updateBleState(
                        activeScanFilters = listOf("UNFILTERED_SW_FILTER"),
                        unfilteredFallbackActive = true
                    )
                    ConnectionDoctor.record("BLE", "SCAN_FALLBACK_UNFILTERED", "No HW filter match in 15s while screen on")
                }
            }

            _telemetry.update { it.copy(isScanning = true, statusText = "BLE Scanning (${getBatteryProfile().label} Profile)") }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopOffGridScanner() {
        scanFallbackWatchdogJob?.cancel()
        scanFallbackWatchdogJob = null
        runCatching {
            bleScanner?.stopScan(scanCallback)
            ConnectionDoctor.updateBleState(scanning = false, unfilteredFallbackActive = false)
            _telemetry.update { it.copy(isScanning = false) }
        }
    }

    @SuppressLint("MissingPermission")
    fun sendOverL2cap(packet: WireMeshPacket, useCompactBinary: Boolean = true): Boolean {
        if (!l2capTransport.hasActiveChannel()) return false
        return l2capTransport.sendCompactOrJson(packet, useCompactBinary = useCompactBinary)
    }

    /** As [sendOverL2cap], but false unless a channel to the phone the packet is for took it. */
    fun sendOverL2capToRecipient(packet: WireMeshPacket, useCompactBinary: Boolean = true): Boolean =
        sendOverL2cap(packet, useCompactBinary) && isOnL2cap(packet.dstNodeId)

    /** The text line that goes over GATT for [packet]. */
    internal fun gattWireLine(packet: WireMeshPacket, useCompactBinary: Boolean): String =
        if (useCompactBinary && CompactMeshProtocol.canCarry(packet)) {
            CompactMeshProtocol.encodeCompactLine(packet)
        } else {
            packetToJson(packet)
        }

    @SuppressLint("MissingPermission")
    fun sendOverGatt(packet: WireMeshPacket, useCompactBinary: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            if (!isEligibleForBleGattPipe(packet.type)) {
                startIdleCafeAdvertising(packet)
                return@launch
            }
            sendGattFrameChunked(gattWireLine(packet, useCompactBinary), packet.type)
        }
    }

    /**
     * Broadcasts a unified MeshPacket across BLE L2CAP CoC (auto-upgraded for bulk/voice payloads when active)
     * and bidirectional BLE GATT (`0000CAFF`). NEVER sends `HEARTBEAT` or `GPS_BEACON` over BLE GATT!
     */
    @SuppressLint("MissingPermission")
    fun broadcastPacketChunked(packet: WireMeshPacket, useCompactBinary: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            if (packet.type == "CALL_RING" ||
                packet.type == "CALL_ACCEPT" ||
                packet.type == "CALL_ACCEPT_ACK" ||
                packet.type == "CALL_END" ||
                packet.type == "CALL_DECLINE"
            ) {
                clearPendingBleVoiceQueue()
            }
            if (isEligibleForBleGattPipe(packet.type)) {
                val isBulkOrVoice = packet.payload.length > 260 ||
                    packet.payload.startsWith("[[PM_IMAGE]]:") ||
                    packet.payload.startsWith("[[PM_VOICE]]:") ||
                    packet.type == "VOICE_PTT" ||
                    packet.type == "CALL_AUDIO"
                if (isBulkOrVoice && l2capTransport.hasActiveChannel()) {
                    val sentViaL2cap = l2capTransport.sendCompactOrJson(packet, useCompactBinary = useCompactBinary)
                    // A long message, such as a file's offer, is for one phone that may not be on a channel.
                    val isVoice = packet.type == "VOICE_PTT" || packet.type == "CALL_AUDIO"
                    if (sentViaL2cap && (isVoice || isOnL2cap(packet.dstNodeId))) return@launch
                }
                sendGattFrameChunked(gattWireLine(packet, useCompactBinary), packet.type)
            } else {
                startIdleCafeAdvertising(packet)
            }
        }
    }

    /**
     * Queues a voice frame onto the 1-slot latest-frame `bleVoiceTxChannel` (`capacity = 1`, `DROP_OLDEST`)
     * for BLE GATT (`0000CAFF`) when Hotspot is not yet connected.
     * If `gattSendMutex.isLocked` is true when a new `VOICE` frame is ready, it replaces only the single
     * pending outgoing `VOICE` frame so voice stays real-time with zero queue lag!
     */
    private var lastVoiceRssiPollMs: Long = 0L

    fun getPeerRssiDbm(peerNodeId: String): Int {
        val norm = normalizeId(peerNodeId)
        return peerLastRssi[norm]
            ?: peerLastRssi[peerNodeId]
            ?: _telemetry.value.lastRssiDbm.takeIf { it != 0 }
            ?: -70
    }

    fun selectPreferredBlePhyForRssi(
        rssiDbm: Int,
        codedSupported: Boolean,
        phy2mSupported: Boolean
    ): Pair<Int, Int> {
        return when {
            rssiDbm < -82 && codedSupported ->
                BluetoothDevice.PHY_LE_CODED_MASK to BluetoothDevice.PHY_OPTION_S8
            rssiDbm > -72 && phy2mSupported ->
                BluetoothDevice.PHY_LE_2M_MASK to BluetoothDevice.PHY_OPTION_NO_PREFERRED
            else ->
                BluetoothDevice.PHY_LE_1M_MASK to BluetoothDevice.PHY_OPTION_NO_PREFERRED
        }
    }

    @SuppressLint("MissingPermission")
    fun sendVoiceFrameIfBleIdle(packet: WireMeshPacket) {
        SendProbe.note(SendProbe.Link.BLUETOOTH, packet)
        val leanPacket = packet.copy(
            lat = null,
            lng = null,
            altitude = null,
            accuracy = null,
            battery = null,
            timestamp = 0L
        )
        val compactLine = CompactMeshProtocol.encodeCompactLine(leanPacket)
        startGattTxChannelConsumer()
        voiceFramesQueued++
        bleVoiceTxChannel.trySend(compactLine)

        val now = System.currentTimeMillis()
        if (now - lastVoiceRssiPollMs >= 2500L) {
            lastVoiceRssiPollMs = now
            for ((_, gatt) in connectedGattClients) {
                runCatching { gatt.readRemoteRssi() }
            }
        }
    }

    @Volatile private var voiceFramesQueued = 0L
    @Volatile private var voiceFramesSentL2cap = 0L
    @Volatile private var voiceFramesSentGatt = 0L
    private var voiceStatsLoggedAtMs = 0L
    private var lastStatsQueued = 0L
    private var lastStatsDropped = 0L

    /**
     * Writes one Connection Doctor line every 5 s while voice frames are flowing:
     * frames queued, sent over L2CAP, sent over GATT, and dropped (replaced in the 1-slot queue
     * before they could be sent). This is the data needed to tune call quality on real phones.
     */
    private fun logVoiceStatsIfDue() {
        val now = System.currentTimeMillis()
        if (now - voiceStatsLoggedAtMs < 5_000L) return
        voiceStatsLoggedAtMs = now
        val queued = voiceFramesQueued
        val sent = voiceFramesSentL2cap + voiceFramesSentGatt
        val dropped = (queued - sent).coerceAtLeast(0L)
        CallQualityMeter.update(queued - lastStatsQueued, dropped - lastStatsDropped)
        lastStatsQueued = queued
        lastStatsDropped = dropped
        ConnectionDoctor.record(
            "BLE",
            "VOICE_STATS",
            "queued=$queued l2cap=$voiceFramesSentL2cap gatt=$voiceFramesSentGatt dropped=$dropped",
            now
        )
    }

    private var callWakeLock: android.os.PowerManager.WakeLock? = null

    /**
     * Holds a partial wake lock only while a call is ringing or active, so the CPU keeps servicing
     * BLE and audio callbacks with the screen off (aggressive OEM power managers otherwise stall
     * voice frames). Released on call end, on stop(), and by a 10 minute timeout as a safety net.
     */
    @Synchronized
    private fun setCallWakeLockHeld(held: Boolean) {
        runCatching {
            if (held) {
                val lock = callWakeLock ?: (context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)
                    ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "PulseMesh:BleCall")
                    ?.also { it.setReferenceCounted(false); callWakeLock = it }
                if (lock != null && !lock.isHeld) lock.acquire(10 * 60 * 1000L)
            } else {
                callWakeLock?.takeIf { it.isHeld }?.release()
            }
        }
    }

    /**
     * Updates the call state + hotspot host bit inside Byte 5 (`hotspotRoleByte`) of the 12-byte `0xCAFE` BLE beacon:
     * - Bit 0 (0x01): isHotspotHost (1 = hosting Wi-Fi Direct / Local Hotspot)
     * - Bits 1..2 (0x06): callStateByte (0..3)
     * - Bit 7 (0x80): isSos
     */
    @SuppressLint("MissingPermission")
    fun updateCallStateBeacon(callStateByte: Int, targetNodeId: String = "ALL") {
        callEndedResetJob?.cancel()
        currentCallStateByte = callStateByte and 0x03
        currentCallTargetNodeId = targetNodeId.ifBlank { "ALL" }
        setCallWakeLockHeld(
            currentCallStateByte == CALL_STATE_BYTE_RINGING_OUTGOING ||
                currentCallStateByte == CALL_STATE_BYTE_IN_CALL_ACTIVE
        )

        scope.launch(Dispatchers.IO) {
            val (rawLat, rawLng) = getCurrentLocation()
            val (lat, lng) = applyLocationShareMode(rawLat, rawLng, getLocationShareMode())
            val hostBit = if (getHotspotRoleByte() != 0) 0x01 else 0x00
            val combinedRoleByte = hostBit or ((currentCallStateByte and 0x03) shl 1)
            val adv12 = pack12ByteCafeBeacon(
                nodeIdHex = localNodeId(),
                batteryPercent = getBatteryPercent(),
                hotspotRoleByte = combinedRoleByte,
                lat = lat,
                lon = lng
            )
            val csBytes = localCallsign().take(12).toByteArray(Charsets.UTF_8)
            updateBleBroadcast(adv12, csBytes)
        }

        if (currentCallStateByte == CALL_STATE_BYTE_CALL_ENDED) {
            callEndedResetJob = scope.launch(Dispatchers.IO) {
                delay(2000L)
                if (currentCallStateByte == CALL_STATE_BYTE_CALL_ENDED) {
                    currentCallStateByte = CALL_STATE_BYTE_IDLE
                    currentCallTargetNodeId = "ALL"
                    val (curLat, curLng) = getCurrentLocation()
                    startIdleCafeAdvertising(
                        WireMeshPacket(
                            packetId = "idle_${System.currentTimeMillis()}",
                            srcNodeId = localNodeId(),
                            srcCallsign = localCallsign(),
                            dstNodeId = "ALL",
                            type = "HEARTBEAT",
                            payload = "Idle Beacon",
                            lat = curLat,
                            lng = curLng,
                            battery = getBatteryPercent()
                        )
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startIdleCafeAdvertising(@Suppress("UNUSED_PARAMETER") packet: WireMeshPacket) {
        // Task 2: Advertise ONLY the minimal 9-byte rotating ephemeral HMAC beacon under our custom
        // 128-bit UUID. Never broadcast GPS, battery, SOS, callsign, 16-bit node ID, or hotspot secrets.
        val ephPayload = packMinimalEphemeralBeacon(getLocalBeaconKeyBytes())
        scope.launch(Dispatchers.IO) {
            updateBleBroadcast(ephPayload, ByteArray(0))
        }
    }

    fun packetToJson(packet: WireMeshPacket): String {
        return JSONObject().apply {
            put("id", packet.packetId)
            put("type", packet.type)
            put("srcId", packet.srcNodeId)
            put("srcName", packet.srcCallsign.take(12))
            put("dstId", packet.dstNodeId)
            put("ttl", packet.ttl)
            put("hops", packet.hops)
            put("payload", packet.payload)
            packet.lat?.let { put("lat", it) }
            packet.lng?.let { put("lng", it) }
            packet.accuracy?.let { put("acc", it.toDouble()) }
            packet.battery?.let { put("bat", it) }
            if (packet.groupId.isNotBlank()) put("groupId", packet.groupId)
            if (packet.groupName.isNotBlank()) put("groupName", packet.groupName)
            if (packet.memberIdsCsv.isNotBlank()) put("memberIds", packet.memberIdsCsv)
            if (packet.senderPubKey.isNotBlank()) put("pk", packet.senderPubKey)
            if (packet.encryptedKeysJson.isNotBlank()) put("ekeys", packet.encryptedKeysJson)
            if (packet.srcUsername.isNotBlank()) put("su", packet.srcUsername)
            if (packet.dstUsername.isNotBlank()) put("du", packet.dstUsername)
            if (packet.isGateway) put("gw", true)
            if (packet.srcEphemeralId.isNotBlank()) put("ep", packet.srcEphemeralId)
            if (packet.headerSig.isNotBlank()) put("sig", packet.headerSig)
            if (packet.type != "VOICE" && l2capTransport.localPsm > 0) {
                put("l2psm", l2capTransport.localPsm)
            }
            put("ts", packet.timestamp)
        }.toString()
    }

    fun handleCafeBeaconBytes(
        mfgCafe: ByteArray,
        mfgCaff: ByteArray?,
        rssi: Int,
        device: BluetoothDevice? = null,
        blePhy: String = "BLE 1M"
    ) {
        if (mfgCafe.size < 12) return
        val decoded = unpackCafePayload(mfgCafe) ?: return
        if (decoded.nodeIdHex.isBlank() || decoded.nodeIdHex == "0x0000" || normalizeId(decoded.nodeIdHex) == normalizeId(localNodeId())) {
            return
        }

        val normPeerId = normalizeId(decoded.nodeIdHex)
        if (isPeerRetired(decoded.nodeIdHex)) {
            return
        }
        peerLastRssi[normPeerId] = rssi
        peerLastRssi[decoded.nodeIdHex] = rssi
        peerLastBlePhy[normPeerId] = blePhy
        peerLastBlePhy[decoded.nodeIdHex] = blePhy
        if (device != null && device.address != null) {
            recordMacForPeerNode(device.address, decoded.nodeIdHex)
            peerLastRssiByMac[device.address] = rssi
        }

        var shortChatFromScanResp: String? = null
        if (mfgCaff != null && mfgCaff.isNotEmpty()) {
            val scannedStr = String(mfgCaff, Charsets.UTF_8).trim()
            if (scannedStr.startsWith("M:") && scannedStr.length > 2) {
                shortChatFromScanResp = scannedStr.removePrefix("M:").trim()
            } else if (scannedStr.startsWith("S:") && scannedStr.length > 2) {
                val ssidPart = scannedStr.removePrefix("S:").trim()
                if (ssidPart.isNotBlank()) {
                    knownPeerHotspotSsids[decoded.nodeIdHex] = ssidPart
                }
            } else if (scannedStr.startsWith("H:") && scannedStr.length > 2) {
                // Task 2 security invariant: never auto-join from unauthenticated legacy cleartext BLE credentials
                ConnectionDoctor.record("BLE", "LEGACY_HOTSPOT_CLEARTEXT_IGNORED", ConnectionDoctor.truncateId(decoded.nodeIdHex))
            } else if (scannedStr.any { it.isLetterOrDigit() } && !isBlockedFakeCallsign(scannedStr)) {
                knownPeerCallsigns[decoded.nodeIdHex] = scannedStr
            }
        }

        _telemetry.update {
            it.copy(
                rxFramesCount = it.rxFramesCount + 1,
                lastRssiDbm = rssi
            )
        }

        val callsignStr = knownPeerCallsigns[decoded.nodeIdHex]
            ?: if (decoded.callsignPrefix.any { it.isLetterOrDigit() } && decoded.callsignPrefix != "PM") {
                decoded.callsignPrefix
            } else {
                "Node-${decoded.nodeIdHex}"
            }
        if (isBlockedFakeCallsign(callsignStr)) return

        peerIsHotspotHost[decoded.nodeIdHex] = decoded.isHotspotHost
        val now = System.currentTimeMillis()

        // Rule #1: IMMEDIATELY register/update peer inside activePeers BEFORE attempting connectGatt or any socket handshake!
        onImmediatePeerRegistered?.invoke(
            decoded.nodeIdHex,
            callsignStr,
            decoded.latitude,
            decoded.longitude,
            decoded.batteryPercent,
            rssi,
            decoded.isHotspotHost,
            blePhy
        )

        if (!shortChatFromScanResp.isNullOrBlank()) {
            val shortChatDedupId = "caff_chat_${decoded.nodeIdHex}_${shortChatFromScanResp.hashCode()}"
            val prevSeen = seenPacketIds.getTimestamp(shortChatDedupId, now) ?: 0L
            if (now - prevSeen > 5_000L) {
                seenPacketIds.put(shortChatDedupId, now)
                val shortChatPkt = WireMeshPacket(
                    packetId = shortChatDedupId,
                    srcNodeId = decoded.nodeIdHex,
                    srcCallsign = callsignStr,
                    dstNodeId = "ALL",
                    type = "CHAT",
                    payload = shortChatFromScanResp,
                    lat = decoded.latitude,
                    lng = decoded.longitude,
                    battery = decoded.batteryPercent,
                    timestamp = now,
                    sourceTransport = blePhy,
                    rssiDbm = rssi
                )
                _incomingPackets.tryEmit(shortChatPkt)
            }
        }

        // Task 2: Unauthenticated legacy 0xCAFE beacons NEVER trigger SOS alarms or auto-join.
        if (decoded.isSos) {
            ConnectionDoctor.record("BLE", "LEGACY_UNSIGNED_SOS_IGNORED", ConnectionDoctor.truncateId(decoded.nodeIdHex))
        }
        val packet = WireMeshPacket(
            packetId = "ble_${decoded.nodeIdHex}_$now",
            srcNodeId = decoded.nodeIdHex,
            srcCallsign = callsignStr,
            dstNodeId = "BROADCAST",
            type = if (decoded.latitude != null && decoded.longitude != null) "GPS_BEACON" else "HEARTBEAT",
            payload = "Legacy peer (unauthenticated)",
            lat = decoded.latitude,
            lng = decoded.longitude,
            battery = decoded.batteryPercent,
            timestamp = now,
            sourceTransport = "$blePhy (Legacy)",
            rssiDbm = rssi
        )
        _incomingPackets.tryEmit(packet)
        onPeerBleDiscovered?.invoke(decoded.nodeIdHex, callsignStr, rssi, decoded.isHotspotHost)

        // Check callStateByte inside the 12-byte 0xCAFE beacon
        val prevState = lastPeerCallStateByte[decoded.nodeIdHex] ?: CALL_STATE_BYTE_IDLE
        val lastEmit = lastPeerCallStateEmitMs[decoded.nodeIdHex] ?: 0L
        lastPeerCallStateByte[decoded.nodeIdHex] = decoded.callStateByte

        val isTransition = decoded.callStateByte != prevState
        val shouldEmitCafeSignal = when (decoded.callStateByte) {
            CALL_STATE_BYTE_RINGING_OUTGOING -> isTransition || (now - lastEmit >= 2200L)
            // Re-emit IN_CALL_ACTIVE every 1.4s so if the initial CALL_ACCEPT packet is missed,
            // the caller's BLE scanner still transitions RINGING_OUTGOING -> IN_CALL_ACTIVE reliably!
            CALL_STATE_BYTE_IN_CALL_ACTIVE -> isTransition || (now - lastEmit >= 1400L)
            CALL_STATE_BYTE_CALL_ENDED -> isTransition
            else -> false
        }

        if (shouldEmitCafeSignal) {
            val callSignalType = when (decoded.callStateByte) {
                CALL_STATE_BYTE_RINGING_OUTGOING -> "CALL_RING"
                CALL_STATE_BYTE_IN_CALL_ACTIVE -> "CALL_ACCEPT"
                CALL_STATE_BYTE_CALL_ENDED -> "CALL_END"
                else -> null
            }
            if (callSignalType != null) {
                lastPeerCallStateEmitMs[decoded.nodeIdHex] = now
                val callSignalPkt = WireMeshPacket(
                    packetId = "cafe_call_${decoded.nodeIdHex}_${decoded.callStateByte}_$now",
                    srcNodeId = decoded.nodeIdHex,
                    srcCallsign = callsignStr,
                    dstNodeId = "ALL",
                    type = callSignalType,
                    payload = callsignStr,
                    lat = decoded.latitude,
                    lng = decoded.longitude,
                    battery = decoded.batteryPercent,
                    timestamp = now,
                    sourceTransport = blePhy,
                    rssiDbm = rssi
                )
                if (!_incomingPackets.tryEmit(callSignalPkt)) {
                    scope.launch { _incomingPackets.emit(callSignalPkt) }
                }
            }
        }

        if (device != null) {
            discoveredDevices[device.address] = device
            if (!connectedGattClients.containsKey(device.address) && !connectedServerDevices.containsKey(device.address)) {
                triggerGattReverseHandshake(device, decoded.nodeIdHex)
            }
        }
    }

    fun handleEphemeralBeaconBytes(
        serviceData: ByteArray,
        rssi: Int,
        device: BluetoothDevice? = null,
        blePhy: String = "BLE 1M",
        nowMs: Long = System.currentTimeMillis()
    ): String? {
        lastMatchedBleScanMs = nowMs
        val resolvedPeerId = resolveEphemeralBeaconPeer(serviceData, getPairedPeerBeaconKeys(), nowMs)
        if (resolvedPeerId != null) {
            val normPeerId = normalizeId(resolvedPeerId)
            if (normPeerId.isBlank() || normPeerId == normalizeId(localNodeId()) || isPeerRetired(resolvedPeerId, nowMs)) {
                ConnectionDoctor.record("BLE", "BEACON_SKIP_SELF_OR_RETIRED", ConnectionDoctor.truncateId(normPeerId), nowMs)
                return null
            }
            peerLastRssi[normPeerId] = rssi
            peerLastRssi[resolvedPeerId] = rssi
            peerLastBlePhy[normPeerId] = blePhy
            peerLastBlePhy[resolvedPeerId] = blePhy
            if (device != null && device.address != null) {
                recordMacForPeerNode(device.address, resolvedPeerId)
                peerLastRssiByMac[device.address] = rssi
                discoveredDevices[device.address] = device
                triggerGattReverseHandshake(device, resolvedPeerId)
            }
            ConnectionDoctor.record("BLE", "V2_PAIRED_FAST_PATH", ConnectionDoctor.truncateId(resolvedPeerId), nowMs)
            return resolvedPeerId
        }

        // Task 1: Unresolved V2 beacon = unknown nearby device. Do NOT ignore!
        // Rate-limit & connect over GATT/L2CAP to perform the authenticated identity handshake.
        val mac = device?.address?.trim().orEmpty()
        if (mac.isEmpty()) {
            ConnectionDoctor.record("BLE", "V2_UNRESOLVED_NO_MAC", "No device MAC for handshake", nowMs)
            return null
        }
        peerLastRssiByMac[mac] = rssi
        discoveredDevices[mac] = device!!
        if (connectedGattClients.containsKey(mac) || connectedServerDevices.containsKey(mac)) {
            return null
        }
        when (val decision = handshakeGuard.tryAcquire(mac, nowMs)) {
            is BleHandshakeGuard.Decision.Allowed -> {
                ConnectionDoctor.updateBleState(
                    activeHandshakes = handshakeGuard.activeCount(),
                    blacklistedMacs = handshakeGuard.blacklistedCount(nowMs)
                )
                ConnectionDoctor.record("BLE", "V2_UNRESOLVED_HANDSHAKE_START", ConnectionDoctor.truncateId(mac), nowMs)
                triggerGattReverseHandshake(device, null)
            }
            is BleHandshakeGuard.Decision.Denied -> {
                ConnectionDoctor.updateBleState(
                    activeHandshakes = handshakeGuard.activeCount(),
                    blacklistedMacs = handshakeGuard.blacklistedCount(nowMs)
                )
                ConnectionDoctor.record("BLE", decision.reasonCode, ConnectionDoctor.truncateId(mac), nowMs)
            }
        }
        return null
    }

    private fun handleRawScanResult(result: ScanResult) {
        val nowMs = System.currentTimeMillis()
        val device = result.device
        val scanRecord = result.scanRecord ?: return
        val realRssi = result.rssi
        val blePhy = if (Build.VERSION.SDK_INT >= 26 && result.primaryPhy == BluetoothDevice.PHY_LE_CODED) {
            "BLE CODED"
        } else {
            "BLE 1M"
        }

        // Primary v2.2+ path: 128-bit MESH_SERVICE_PARCEL_UUID_V2 (service data OR service UUID in adv)
        val ephData = scanRecord.getServiceData(MESH_SERVICE_PARCEL_UUID_V2)
        val hasV2Uuid = scanRecord.serviceUuids?.contains(MESH_SERVICE_PARCEL_UUID_V2) == true
        if (ephData != null && ephData.size >= EPHEMERAL_BEACON_TOTAL_LEN) {
            val resolved = handleEphemeralBeaconBytes(ephData, realRssi, device, blePhy, nowMs)
            ConnectionDoctor.recordScanSample(
                matchedV2Uuid = true,
                matchedLegacy = false,
                unresolvedV2 = resolved == null,
                nowMs = nowMs
            )
            return
        }
        if (hasV2Uuid) {
            lastMatchedBleScanMs = nowMs
            ConnectionDoctor.recordScanSample(
                matchedV2Uuid = true,
                matchedLegacy = false,
                unresolvedV2 = true,
                nowMs = nowMs
            )
            // Adv matched V2 UUID before scan response arrived; initiate rate-limited unknown-peer handshake
            val mac = device?.address?.trim().orEmpty()
            if (mac.isNotEmpty() && !connectedGattClients.containsKey(mac) && !connectedServerDevices.containsKey(mac)) {
                discoveredDevices[mac] = device
                peerLastRssiByMac[mac] = realRssi
                when (val dec = handshakeGuard.tryAcquire(mac, nowMs)) {
                    is BleHandshakeGuard.Decision.Allowed -> {
                        ConnectionDoctor.record("BLE", "V2_UUID_ONLY_HANDSHAKE_START", ConnectionDoctor.truncateId(mac), nowMs)
                        triggerGattReverseHandshake(device, null)
                    }
                    is BleHandshakeGuard.Decision.Denied -> {
                        ConnectionDoctor.record("BLE", dec.reasonCode, ConnectionDoctor.truncateId(mac), nowMs)
                    }
                }
            }
            return
        }

        // Legacy 0xCAFE / 0xCAFF beacon path (Task 2: receive enabled by default for mixed-version compatibility)
        val mfgCafe = scanRecord.getManufacturerSpecificData(MANUFACTURER_ID_CAFE)
        if (mfgCafe != null) {
            if (!allowLegacyCafeBeaconParsing()) {
                ConnectionDoctor.recordScanSample(matchedV2Uuid = false, matchedLegacy = true, unresolvedV2 = false, nowMs = nowMs)
                ConnectionDoctor.record("BLE", "LEGACY_CAFE_IGNORED_DISABLED", "Legacy RX disabled", nowMs)
                return
            }
            lastMatchedBleScanMs = nowMs
            ConnectionDoctor.recordScanSample(matchedV2Uuid = false, matchedLegacy = true, unresolvedV2 = false, nowMs = nowMs)
            val mfgCaff = scanRecord.getManufacturerSpecificData(MANUFACTURER_ID_CAFF)
            handleCafeBeaconBytes(mfgCafe, mfgCaff, realRssi, device, blePhy)
            return
        }

        ConnectionDoctor.recordScanSample(matchedV2Uuid = false, matchedLegacy = false, unresolvedV2 = false, nowMs = nowMs)
    }

    @SuppressLint("MissingPermission")
    private fun notifyServerDeviceDtnIfPending(device: BluetoothDevice, peerNodeIdHint: String?) {
        scope.launch(Dispatchers.IO) {
            val peerId = peerNodeIdHint ?: peerNodeIdByMac[device.address] ?: ""
            if (peerId.isBlank()) return@launch
            val dtnJsons = getPendingDtnJsonForPeer?.invoke(peerId).orEmpty()
            for (dtnJson in dtnJsons) {
                sendGattPacketChunked(dtnJson)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun triggerGattReverseHandshake(device: BluetoothDevice, peerNodeIdHint: String? = null) {
        val addr = device.address ?: return
        if (connectedGattClients.containsKey(addr) || !pendingGattConnects.add(addr)) return

        scope.launch(Dispatchers.IO) {
            scope.launch(Dispatchers.IO) {
                delay(5000L)
                pendingGattConnects.remove(addr)
            }

            val peerIdHex = peerNodeIdHint ?: peerNodeIdByMac[addr] ?: ""
            val staggerDelayMs = if (peerIdHex.isNotBlank()) {
                computeGattRoleStaggerDelayMs(localNodeId(), peerIdHex)
            } else {
                150L
            }

            delay(staggerDelayMs)
            // If myNodeId < peerNodeId (1500ms wait), only call connectGatt if that peer has not already connected to our BluetoothGattServer!
            if (staggerDelayMs >= 1500L && (connectedServerDevices.containsKey(addr) || connectedGattClients.containsKey(addr))) {
                pendingGattConnects.remove(addr)
                return@launch
            }
            if (connectedGattClients.containsKey(addr)) {
                pendingGattConnects.remove(addr)
                return@launch
            }

            // N-Node BLE GATT Client Pool Ceiling (Android BT hardware cap ~7 simultaneous outgoing links):
            // Prioritize discovered peers NOT already in connectedServerDevices; rotate stalest if full.
            if (connectedGattClients.size >= MAX_OUTGOING_GATT_CLIENTS) {
                val evictCandidate = connectedGattClients.keys
                    .sortedBy { gattClientLastActivityMs[it] ?: 0L }
                    .firstOrNull { connectedServerDevices.containsKey(it) }
                    ?: connectedGattClients.keys.minByOrNull { gattClientLastActivityMs[it] ?: 0L }

                if (evictCandidate != null && connectedServerDevices.containsKey(addr)) {
                    pendingGattConnects.remove(addr)
                    return@launch
                } else if (evictCandidate != null) {
                    runCatching { connectedGattClients.remove(evictCandidate)?.close() }
                    connectedGattPeers.remove(evictCandidate)
                    gattServicesReadyPeers.remove(evictCandidate)
                    clientNegotiatedMtuMap.remove(evictCandidate)
                    gattClientLastActivityMs.remove(evictCandidate)
                }
            }

            runCatching {
                val gattCallback = object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
                        pendingGattConnects.remove(addr)
                        if (newState == BluetoothProfile.STATE_CONNECTED && gatt != null) {
                            connectedGattPeers[addr] = gatt
                            connectedGattClients[addr] = gatt
                            gattClientLastActivityMs[addr] = System.currentTimeMillis()
                            clientNegotiatedMtuMap.putIfAbsent(addr, 23)
                            refreshGattConnectionTelemetry()
                            val initialRssi = peerLastRssiByMac[addr] ?: -75
                            runCatching {
                                gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    val (phyMask, phyOpt) = selectPreferredBlePhyForRssi(
                                        rssiDbm = initialRssi,
                                        codedSupported = bluetoothAdapter?.isLeCodedPhySupported == true,
                                        phy2mSupported = bluetoothAdapter?.isLe2MPhySupported == true
                                    )
                                    gatt.setPreferredPhy(phyMask, phyMask, phyOpt)
                                }
                            }
                            scope.launch(Dispatchers.IO) {
                                delay(200L)
                                runCatching {
                                    gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        val (phyMask, phyOpt) = selectPreferredBlePhyForRssi(
                                            rssiDbm = peerLastRssiByMac[addr] ?: initialRssi,
                                            codedSupported = bluetoothAdapter?.isLeCodedPhySupported == true,
                                            phy2mSupported = bluetoothAdapter?.isLe2MPhySupported == true
                                        )
                                        gatt.setPreferredPhy(phyMask, phyMask, phyOpt)
                                    }
                                    val mtuRequested = gatt.requestMtu(517)
                                    if (!mtuRequested) {
                                        gatt.discoverServices()
                                    }
                                }
                            }
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            // Free the handshake slot: a failed connect (e.g. status 133) must not
                            // keep counting against the concurrency cap.
                            handshakeGuard.releaseInFlight(addr)
                            val wasReady = gattServicesReadyPeers[addr] == true
                            connectedGattPeers.remove(addr)
                            connectedGattClients.remove(addr)
                            gattServicesReadyPeers.remove(addr)
                            clientNegotiatedMtuMap.remove(addr)
                            clientDescriptorAckMap.remove(addr)?.complete(false)
                            clientCharWriteAckMap.remove(addr)?.complete(false)
                            refreshGattConnectionTelemetry()
                            runCatching { gatt?.close() }
                            // Exponential reconnect backoff (2s, 4s ... 60s) so an out-of-range or
                            // refusing peer does not burn battery with a reconnect every 2 seconds.
                            val failures = if (wasReady) 0 else gattReconnectFailures.merge(addr, 1, Int::plus) ?: 1
                            if (failures > MAX_GATT_RECONNECT_FAILURES) {
                                // Give up on this address; a fresh scan sighting will start a new attempt.
                                gattReconnectFailures.remove(addr)
                                return
                            }
                            val retryDelayMs = (2_000L shl failures).coerceAtMost(60_000L)
                            scope.launch(Dispatchers.IO) {
                                delay(retryDelayMs)
                                if (isRunning && !connectedGattClients.containsKey(addr) && !pendingGattConnects.contains(addr)) {
                                    triggerGattReverseHandshake(device, peerNodeIdByMac[addr])
                                }
                            }
                        }
                    }

                    override fun onMtuChanged(gatt: BluetoothGatt?, mtu: Int, status: Int) {
                        val negotiatedMtu = if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23
                        clientNegotiatedMtuMap[addr] = negotiatedMtu
                        refreshGattConnectionTelemetry()
                        runCatching { gatt?.discoverServices() }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
                        if (status == BluetoothGatt.GATT_SUCCESS && gatt != null) {
                            runCatching {
                                gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                            }
                            val serviceV2 = gatt.getService(MESH_SERVICE_UUID_V2)
                            val charV2 = serviceV2?.getCharacteristic(MESH_CHAR_UUID_V2)
                            val serviceLegacy = if (charV2 == null) gatt.getService(MESH_SERVICE_UUID) else null
                            val charTarget = charV2 ?: serviceLegacy?.getCharacteristic(VOICE_CHAR_UUID)
                            if (charTarget != null) {
                                scope.launch(Dispatchers.IO) {
                                    suspend fun enableCccd(ch: BluetoothGattCharacteristic) {
                                        gatt.setCharacteristicNotification(ch, true)
                                        val cccd = ch.getDescriptor(CCCD_UUID) ?: return
                                        val descAck = CompletableDeferred<Boolean>()
                                        clientDescriptorAckMap[addr] = descAck
                                        val wrote = runCatching {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                gatt.writeDescriptor(
                                                    cccd,
                                                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                                ) == BluetoothStatusCodes.SUCCESS
                                            } else {
                                                @Suppress("DEPRECATION")
                                                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                                @Suppress("DEPRECATION")
                                                gatt.writeDescriptor(cccd)
                                            }
                                        }.getOrDefault(false)
                                        if (wrote) {
                                            withTimeoutOrNull(500L) { descAck.await() }
                                        } else {
                                            delay(200L)
                                        }
                                        clientDescriptorAckMap.remove(addr)
                                    }

                                    enableCccd(charTarget)
                                    gattServicesReadyPeers[addr] = true
                                    handshakeGuard.recordSuccess(addr)
                                    gattReconnectFailures.remove(addr)
                                    refreshGattConnectionTelemetry()
                                    val peerIdHint = peerNodeIdByMac[addr]
                                    ConnectionDoctor.record(
                                        "BLE",
                                        if (charV2 != null) "GATT_V2_READY" else "GATT_LEGACY_READY",
                                        ConnectionDoctor.truncateId(peerIdHint ?: addr)
                                    )
                                    onGattPeerConnectedForKeyExchange?.invoke(peerIdHint)
                                    notifyServerDeviceDtnIfPending(device, peerIdHint)
                                }
                            } else {
                                handshakeGuard.releaseInFlight(addr)
                                ConnectionDoctor.record("BLE", "GATT_NO_PULSEMESH_SERVICE", ConnectionDoctor.truncateId(addr))
                            }
                        }
                    }

                    override fun onDescriptorWrite(
                        gatt: BluetoothGatt?,
                        descriptor: BluetoothGattDescriptor?,
                        status: Int
                    ) {
                        val devAddr = gatt?.device?.address ?: addr
                        if (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION || status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION) {
                            // Never call createBond(): it raises a system Bluetooth pairing dialog. The app secures
                            // payloads itself, so just record the refusal and let the retry/backoff handle it.
                            ConnectionDoctor.record("BLE", "GATT_DESC_BOND_REQUIRED", ConnectionDoctor.truncateId(devAddr))
                        }
                        clientDescriptorAckMap.remove(devAddr)?.complete(status == BluetoothGatt.GATT_SUCCESS)
                    }

                    override fun onCharacteristicWrite(
                        gatt: BluetoothGatt?,
                        characteristic: BluetoothGattCharacteristic?,
                        status: Int
                    ) {
                        val devAddr = gatt?.device?.address ?: addr
                        if (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION || status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION) {
                            // Never call createBond(): it raises a system Bluetooth pairing dialog. The app secures
                            // payloads itself, so just record the refusal and let the retry/backoff handle it.
                            ConnectionDoctor.record("BLE", "GATT_WRITE_BOND_REQUIRED", ConnectionDoctor.truncateId(devAddr))
                        }
                        clientCharWriteAckMap.remove(devAddr)?.complete(status == BluetoothGatt.GATT_SUCCESS)
                    }

                    @Suppress("DEPRECATION")
                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic
                    ) {
                        val payload = characteristic.value ?: return
                        handleIncomingGattPayload(payload, gatt.device)
                    }

                    override fun onCharacteristicChanged(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray
                    ) {
                        handleIncomingGattPayload(value, gatt.device)
                    }

                    override fun onReadRemoteRssi(gatt: BluetoothGatt?, rssi: Int, status: Int) {
                        if (status == BluetoothGatt.GATT_SUCCESS && gatt != null) {
                            val devAddr = gatt.device?.address ?: addr
                            peerLastRssiByMac[devAddr] = rssi
                            val normPeer = peerNodeIdByMac[devAddr]
                            if (!normPeer.isNullOrBlank()) {
                                peerLastRssi[normPeer] = rssi
                                peerLastRssi["0x$normPeer"] = rssi
                                val cs = knownPeerCallsigns["0x$normPeer"] ?: ""
                                onImmediatePeerRegistered?.invoke(
                                    "0x$normPeer",
                                    cs,
                                    null,
                                    null,
                                    null,
                                    rssi,
                                    peerIsHotspotHost["0x$normPeer"] == true,
                                    "BLE GATT"
                                )
                            }
                            // Adaptive BLE PHY gearshift: Coded S=8 (< -82 dBm, +12 dB link budget), 1M (-82..-72 dBm), 2M (> -72 dBm)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                runCatching {
                                    val (phyMask, phyOpt) = selectPreferredBlePhyForRssi(
                                        rssiDbm = rssi,
                                        codedSupported = bluetoothAdapter?.isLeCodedPhySupported == true,
                                        phy2mSupported = bluetoothAdapter?.isLe2MPhySupported == true
                                    )
                                    gatt.setPreferredPhy(phyMask, phyMask, phyOpt)
                                }
                            }
                            _telemetry.update { it.copy(lastRssiDbm = rssi) }
                        }
                    }
                }

                device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            }.onFailure {
                pendingGattConnects.remove(addr)
            }
        }
    }

    /**
     * Strictly Serialized, Callback-Synchronized BLE GATT Chunk Sender:
     * - Protects all BLE GATT writes with `gattSendMutex` so two packets NEVER interleave their chunks.
     * - Frames every JSON packet cleanly as `"\n" + jsonString.trim() + "\n"`.
     * - For `BluetoothGatt` client writes, awaits `CompletableDeferred<Boolean>` from `onCharacteristicWrite`
     *   (with a `100ms` timeout) so chunk `N+1` is only written AFTER Android confirms chunk `N` finished transmitting!
     */
    @SuppressLint("MissingPermission")
    private suspend fun sendGattPacketSerialized(jsonString: String) {
        val cleanJson = jsonString.trim()
        if (cleanJson.isEmpty()) return
        gattLineTapForTest?.invoke(cleanJson)
        val fullBytes = ("\n" + cleanJson + "\n").toByteArray(Charsets.UTF_8)
        if (fullBytes.isEmpty()) return

        val compactDecodedType = if (CompactMeshProtocol.isCompactLine(cleanJson)) {
            CompactMeshProtocol.decodeLineAuto(cleanJson, "BLE GATT")?.type.orEmpty()
        } else {
            ""
        }
        val isVoiceFrame = compactDecodedType == "VOICE" ||
            compactDecodedType == "VOICE_STREAM" ||
            compactDecodedType == "VOICE_PTT" ||
            compactDecodedType == "CALL_AUDIO" ||
            cleanJson.contains("\"type\":\"VOICE\"") ||
            cleanJson.contains("\"type\":\"VOICE_STREAM\"") ||
            cleanJson.contains("\"type\":\"VOICE_PTT\"") ||
            cleanJson.contains("\"t\":\"VOICE\"")

        val serverNotifyPaceMs = if (isVoiceFrame) 10L else 24L
        val primaryWriteType = if (isVoiceFrame) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val fallbackWriteType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val chunkAckTimeoutMs = if (isVoiceFrame) 65L else 120L

        gattSendMutex.withLock {
            val clientAckedAddresses = HashSet<String>()
            for ((addr, gatt) in connectedGattClients) {
                val charCAFF = runCatching {
                    gatt.getService(MESH_SERVICE_UUID_V2)?.getCharacteristic(MESH_CHAR_UUID_V2)
                        ?: gatt.getService(MESH_SERVICE_UUID)?.getCharacteristic(VOICE_CHAR_UUID)
                }.getOrNull() ?: continue
                val negotiatedMtu = clientNegotiatedMtuMap[addr] ?: 23
                val maxChunkSize = if (negotiatedMtu < 64) 20 else (negotiatedMtu - 3).coerceIn(20, 509)

                var offset = 0
                var allChunksAckedForClient = true
                while (offset < fullBytes.size) {
                    val end = minOf(offset + maxChunkSize, fullBytes.size)
                    val slice = fullBytes.copyOfRange(offset, end)
                    val writeAck = CompletableDeferred<Boolean>()
                    clientCharWriteAckMap[addr] = writeAck

                    val wrote = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val res = gatt.writeCharacteristic(
                                charCAFF,
                                slice,
                                primaryWriteType
                            )
                            if (res != BluetoothStatusCodes.SUCCESS) {
                                gatt.writeCharacteristic(
                                    charCAFF,
                                    slice,
                                    fallbackWriteType
                                ) == BluetoothStatusCodes.SUCCESS
                            } else {
                                true
                            }
                        } else {
                            @Suppress("DEPRECATION")
                            charCAFF.value = slice
                            @Suppress("DEPRECATION")
                            charCAFF.writeType = primaryWriteType
                            @Suppress("DEPRECATION")
                            val ok = gatt.writeCharacteristic(charCAFF)
                            if (!ok) {
                                @Suppress("DEPRECATION")
                                charCAFF.writeType = fallbackWriteType
                                @Suppress("DEPRECATION")
                                gatt.writeCharacteristic(charCAFF)
                            } else {
                                true
                            }
                        }
                    }.getOrDefault(false)

                    if (wrote) {
                        _telemetry.update { it.copy(gattAckedChunksCount = it.gattAckedChunksCount + 1) }
                        // Always await onCharacteristicWrite so BluetoothGatt clears mDeviceBusy before chunk N+1
                        val ackOk = withTimeoutOrNull(chunkAckTimeoutMs) { writeAck.await() } == true
                        clientCharWriteAckMap.remove(addr)
                        if (!ackOk && !isVoiceFrame) {
                            allChunksAckedForClient = false
                        }
                    } else {
                        allChunksAckedForClient = false
                        clientCharWriteAckMap.remove(addr)
                        delay(18L)
                    }
                    offset = end
                }
                if (allChunksAckedForClient) {
                    clientAckedAddresses.add(addr)
                }
            }

            val srv = gattServer
            val srvCharCAFF = srv?.getService(MESH_SERVICE_UUID_V2)?.getCharacteristic(MESH_CHAR_UUID_V2)
                ?: srv?.getService(MESH_SERVICE_UUID)?.getCharacteristic(VOICE_CHAR_UUID)
            if (srv != null && srvCharCAFF != null) {
                val serverTargets = connectedServerDevices.values
                    .filter { isVoiceFrame || !clientAckedAddresses.contains(it.address) }
                    .distinctBy { it.address }
                for (device in serverTargets) {
                    val addr = device.address ?: continue
                    val negotiatedMtu = clientNegotiatedMtuMap[addr] ?: 23
                    val maxChunkSize = if (negotiatedMtu < 64) 20 else (negotiatedMtu - 3).coerceIn(20, 509)
                    var offset = 0
                    while (offset < fullBytes.size) {
                        val end = minOf(offset + maxChunkSize, fullBytes.size)
                        val slice = fullBytes.copyOfRange(offset, end)

                        val notified = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                srv.notifyCharacteristicChanged(device, srvCharCAFF, false, slice) == BluetoothStatusCodes.SUCCESS
                            } else {
                                @Suppress("DEPRECATION")
                                srvCharCAFF.value = slice
                                @Suppress("DEPRECATION")
                                srv.notifyCharacteristicChanged(device, srvCharCAFF, false)
                            }
                        }.getOrDefault(false)

                        if (notified) {
                            _telemetry.update { it.copy(gattAckedChunksCount = it.gattAckedChunksCount + 1) }
                        }
                        delay(serverNotifyPaceMs)
                        offset = end
                    }
                }
            }
        }
    }

    /**
     * Reassembles newline-delimited (`\n` + JSON + `\n`) packets arriving over BLE GATT `0000CAFF`.
     * Extracts lines between `\n`, trims, and ONLY parses lines that start with `{` and end with `}` inside `runCatching`.
     */
    fun handleIncomingGattPayload(payload: ByteArray, device: BluetoothDevice?) {
        if (payload.isEmpty()) return

        val devAddr = device?.address
        if (device != null && !devAddr.isNullOrBlank()) {
            connectedServerDevices[devAddr] = device
            discoveredDevices[devAddr] = device
            refreshGattConnectionTelemetry()
        }

        val key = devAddr ?: "default"
        val pending = gattRxBuffers.getOrPut(key) { java.io.ByteArrayOutputStream() }
        synchronized(pending) {
            // Decode whole lines only: a chunk may end inside a multi-byte character, and decoding it
            // alone would change the signed text.
            val end = payload.lastIndexOf('\n'.code.toByte()) + 1
            if (end == 0) {
                // No line finished. A peer that never sends a newline must not grow the buffer for ever.
                if (pending.size() + payload.size > MAX_GATT_PARTIAL_LINE_BYTES) pending.reset() else pending.write(payload)
                return
            }
            pending.write(payload, 0, end)
            val sb = StringBuilder(String(pending.toByteArray(), Charsets.UTF_8))
            pending.reset()
            pending.write(payload, end, payload.size - end)
            if (pending.size() > MAX_GATT_PARTIAL_LINE_BYTES) pending.reset()
            var newlineIdx = sb.indexOf("\n")
            while (newlineIdx >= 0) {
                val rawLine = sb.substring(0, newlineIdx).trim()
                sb.delete(0, newlineIdx + 1)
                val decodedCompact = if (CompactMeshProtocol.isCompactLine(rawLine)) {
                    CompactMeshProtocol.decodeLineAuto(rawLine, "BLE GATT")
                } else null
                val line = when {
                    decodedCompact != null -> CompactMeshProtocol.toCanonicalJson(decodedCompact)
                    rawLine.startsWith("{") -> rawLine
                    else -> {
                        val braceIdx = rawLine.indexOf('{')
                        if (braceIdx >= 0) rawLine.substring(braceIdx) else ""
                    }
                }
                if (line.startsWith("{") && line.endsWith("}")) {
                    runCatching {
                        val obj = JSONObject(line)
                        val srcId = obj.optString("srcId").ifBlank { obj.optString("src") }
                        val srcName = obj.optString("srcName").ifBlank { obj.optString("cs", "Node-$srcId") }
                        val normSrc = normalizeId(srcId)
                        if (isBlockedFakeCallsign(srcName)) {
                            newlineIdx = sb.indexOf("\n")
                            continue
                        }
                        val realRssi = peerLastRssi[normSrc]
                            ?: peerLastRssi[srcId]
                            ?: device?.address?.let { peerLastRssiByMac[it] }
                            ?: _telemetry.value.lastRssiDbm.takeIf { it != 0 }
                        if (srcId.isNotBlank() && normSrc != normalizeId(localNodeId())) {
                            if (device?.address != null) {
                                recordMacForPeerNode(device.address, srcId)
                            }
                            // An SOS position counts only once its signature is checked (see SosLocation).
                            val isSos = SosLocation.isSosType(obj.optString("type").ifBlank { obj.optString("t") })
                            if (!isPeerRetired(srcId)) {
                                onImmediatePeerRegistered?.invoke(
                                    srcId,
                                    srcName,
                                    if (!isSos && obj.has("lat") && !obj.isNull("lat")) obj.getDouble("lat") else null,
                                    if (!isSos && obj.has("lng") && !obj.isNull("lng")) obj.getDouble("lng") else null,
                                    if (obj.has("bat") && !obj.isNull("bat")) obj.getInt("bat") else null,
                                    realRssi ?: -55,
                                    false,
                                    if (decodedCompact != null) "BLE GATT (PMB2)" else "BLE GATT"
                                )
                            }
                            val remotePsm = obj.optInt("l2psm", 0)
                            if (remotePsm > 0 && device != null) {
                                l2capTransport.connectToPeerIfNeeded(device, remotePsm)
                            }
                        }
                        onRawJsonPacketReceived?.invoke(line)
                        parseAndEmitOffGridJson(line, realRssi, if (decodedCompact != null) "BLE GATT (PMB2)" else "BLE GATT")
                    }
                }
                newlineIdx = sb.indexOf("\n")
            }
        }
    }

    internal fun handleIncomingL2capLine(rawLine: String, device: BluetoothDevice?) {
        runCatching {
            val decodedCompact = if (CompactMeshProtocol.isCompactLine(rawLine.trim())) {
                CompactMeshProtocol.decodeLineAuto(rawLine.trim(), "BLE L2CAP")
            } else null
            val line = if (decodedCompact != null) {
                CompactMeshProtocol.toCanonicalJson(decodedCompact)
            } else {
                rawLine.trim()
            }
            val obj = JSONObject(line)
            val srcId = obj.optString("srcId").ifBlank { obj.optString("src") }
            val srcName = obj.optString("srcName").ifBlank { obj.optString("cs", "Node-$srcId") }
            val normSrc = normalizeId(srcId)
            if (isBlockedFakeCallsign(srcName)) return
            val realRssi = peerLastRssi[normSrc]
                ?: peerLastRssi[srcId]
                ?: device?.address?.let { peerLastRssiByMac[it] }
                ?: _telemetry.value.lastRssiDbm.takeIf { it != 0 }
            val label = if (decodedCompact != null) "BLE L2CAP (PMB2)" else "BLE L2CAP"
            if (srcId.isNotBlank() && normSrc != normalizeId(localNodeId())) {
                if (device?.address != null) {
                    recordMacForPeerNode(device.address, srcId)
                }
                // An SOS position counts only once its signature is checked (see SosLocation).
                val isSos = SosLocation.isSosType(obj.optString("type").ifBlank { obj.optString("t") })
                if (!isPeerRetired(srcId)) {
                    onImmediatePeerRegistered?.invoke(
                        srcId,
                        srcName,
                        if (!isSos && obj.has("lat") && !obj.isNull("lat")) obj.getDouble("lat") else null,
                        if (!isSos && obj.has("lng") && !obj.isNull("lng")) obj.getDouble("lng") else null,
                        if (obj.has("bat") && !obj.isNull("bat")) obj.getInt("bat") else null,
                        realRssi ?: -55,
                        false,
                        label
                    )
                }
            }
            onRawJsonPacketReceived?.invoke(line)
            parseAndEmitOffGridJson(line, realRssi, label)
        }
    }

    @SuppressLint("MissingPermission")
    fun sendGattFrameChunked(wireFrame: String, pktType: String) {
        val trimmed = wireFrame.trim()
        if (trimmed.isEmpty() || !isEligibleForBleGattPipe(pktType)) return
        if (pktType == "CALL_RING" ||
            pktType == "CALL_ACCEPT" ||
            pktType == "CALL_ACCEPT_ACK" ||
            pktType == "CALL_END" ||
            pktType == "CALL_DECLINE" ||
            pktType == "CHAT" ||
            pktType == "E2EE_DM" ||
            pktType == "GROUP_CHAT"
        ) {
            clearPendingBleVoiceQueue()
        }
        startGattTxChannelConsumer()
        if (pktType == "VOICE" || pktType == "VOICE_STREAM" || pktType == "VOICE_PTT") {
            bleVoiceTxChannel.trySend(trimmed)
        } else if (pktType == "FILE_CHUNK") {
            if (bulkTxPending.get() < 64) {
                bulkTxPending.incrementAndGet()
                bulkTxChannel.trySend(trimmed)
            }
        } else {
            gattTxChannel.trySend(trimmed)
        }
    }

    /**
     * Enqueues user-triggered packets (`CHAT`, `E2EE_DM`, `KEY_ANNOUNCE`, `CHAT_ACK`, `CALL_*`, `WAYPOINT`, `HOTSPOT_*`, `VOICE`)
     * onto BLE GATT (`0000CAFF`). Strictly rejects `HEARTBEAT` and `GPS_BEACON` so BLE GATT is never congested!
     */
    @SuppressLint("MissingPermission")
    fun sendGattPacketChunked(jsonString: String) {
        val trimmed = jsonString.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return
        val pktType = runCatching {
            val obj = JSONObject(trimmed)
            obj.optString("type").ifBlank { obj.optString("t", "") }
        }.getOrDefault("")
        sendGattFrameChunked(trimmed, pktType)
    }

    private fun parseAndEmitOffGridJson(rawJson: String, rssi: Int?, sourceTransport: String = "BLE GATT") {
        runCatching {
            val root = JSONObject(rawJson)
            val packetId = root.optString("id").ifBlank { "pkt_${System.currentTimeMillis()}" }
            val srcNodeId = root.optString("srcId").ifBlank { root.optString("src") }
            val type = root.optString("type").ifBlank { root.optString("t", "HEARTBEAT") }
            if (srcNodeId.isBlank() || PeerKeyPolicy.isOwnPacket(srcNodeId, localNodeId(), type)) return

            val payloadStr = root.optString("payload").ifBlank { root.optString("p", "") }
            val dstNodeId = root.optString("dstId").ifBlank { root.optString("dst", "ALL") }

            val isCallControl = type == "CALL_RING" ||
                type == "CALL_ACCEPT" ||
                type == "CALL_ACCEPT_ACK" ||
                type == "CALL_END" ||
                type == "CALL_DECLINE" ||
                type == "CHAT_ACK" ||
                type == "HOTSPOT_AUTO_JOIN" ||
                type == "KEY_ANNOUNCE" ||
                type == "VOICE" ||
                type == "VOICE_STREAM" ||
                type == "VOICE_PTT"
            if (type != "HEARTBEAT" && type != "GPS_BEACON" && !isCallControl) {
                val copyKey = packetCopyKey(root, packetId, type, srcNodeId)
                if (!seenPacketIds.markIfNew(copyKey)) {
                    RelayHeardTracker.note(copyKey, root.optInt("hops", 0))
                    return
                }
            }

            val cs = root.optString("srcName").ifBlank { root.optString("cs", "Node-$srcNodeId") }
            if (isBlockedFakeCallsign(cs)) return
            if (cs.isNotBlank()) {
                knownPeerCallsigns[srcNodeId] = cs
            }

            val effectiveRssi = rssi ?: peerLastRssi[normalizeId(srcNodeId)] ?: peerLastRssi[srcNodeId]
            val packet = WireMeshPacket(
                packetId = packetId,
                srcNodeId = srcNodeId,
                srcCallsign = cs,
                dstNodeId = dstNodeId,
                type = type,
                payload = payloadStr,
                ttl = root.optInt("ttl", 7),
                hops = root.optInt("hops", 0),
                lat = if (root.has("lat") && !root.isNull("lat")) root.getDouble("lat") else null,
                lng = if (root.has("lng") && !root.isNull("lng")) root.getDouble("lng") else null,
                accuracy = if (root.has("acc") && !root.isNull("acc")) root.getDouble("acc").toFloat() else null,
                battery = if (root.has("bat") && !root.isNull("bat")) root.getInt("bat") else null,
                timestamp = root.optLong("ts", root.optLong("timestamp", System.currentTimeMillis())),
                sourceTransport = sourceTransport,
                rssiDbm = effectiveRssi,
                groupId = root.optString("groupId", ""),
                groupName = root.optString("groupName", ""),
                memberIdsCsv = root.optString("memberIds", ""),
                senderPubKey = root.optString("pk", "").ifBlank { root.optString("senderPubKey", "") },
                encryptedKeysJson = root.optString("ekeys", "").ifBlank { root.optString("encryptedKeys", "") },
                srcUsername = root.optString("su", ""),
                dstUsername = root.optString("du", ""),
                isGateway = root.optBoolean("gw", false),
                srcEphemeralId = root.optString("ep", ""),
                headerSig = root.optString("sig", "")
            )
            if (effectiveRssi != null) {
                _telemetry.update { it.copy(rxFramesCount = it.rxFramesCount + 1, lastRssiDbm = effectiveRssi) }
            } else {
                _telemetry.update { it.copy(rxFramesCount = it.rxFramesCount + 1) }
            }
            if (!_incomingPackets.tryEmit(packet)) {
                scope.launch { _incomingPackets.emit(packet) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBondedDevicesProbe() {
        bondedDevicesJob?.cancel()
        bondedDevicesJob = scope.launch(Dispatchers.IO) {
            delay(1500)
            while (isActive && isRunning) {
                if (isBleHardwareReady()) {
                    runCatching {
                        val bonded = bluetoothAdapter?.bondedDevices
                        bonded?.forEach { dev ->
                            discoveredDevices[dev.address] = dev
                            if (!connectedGattPeers.containsKey(dev.address)) {
                                triggerGattReverseHandshake(dev, peerNodeIdByMac[dev.address])
                            }
                        }
                    }
                }
                delay(5000)
            }
        }
    }

    private fun startPeriodicBeacon() {
        periodicBeaconJob?.cancel()
        periodicBeaconJob = scope.launch(Dispatchers.IO) {
            delay(300)
            while (isActive && isRunning) {
                if (isBleHardwareReady()) {
                    val (lat, lng) = getCurrentLocation()
                    val beaconPkt = WireMeshPacket(
                        packetId = "ble_hb_${localNodeId()}_${System.currentTimeMillis()}",
                        srcNodeId = localNodeId(),
                        srcCallsign = localCallsign(),
                        dstNodeId = currentCallTargetNodeId,
                        type = if (lat != null && lng != null) "GPS_BEACON" else "HEARTBEAT",
                        payload = "BLE 12B 0xCAFE Beacon",
                        lat = lat,
                        lng = lng,
                        accuracy = getLocationAccuracy(),
                        battery = getBatteryPercent(),
                        timestamp = System.currentTimeMillis()
                    )
                    startIdleCafeAdvertising(beaconPkt)
                }
                delay(2_800L)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertising() {
        runCatching {
            if (isBleHardwareReady()) {
                bleAdvertiser?.stopAdvertising(mainAdvCallback)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    (extendedAdvSetCallback as? AdvertisingSetCallback)?.let { cb ->
                        bleAdvertiser?.stopAdvertisingSet(cb)
                    }
                }
            }
        }
        extendedAdvSetCallback = null
        isAdvertiserStarted = false
        _telemetry.update { it.copy(isAdvertising = false, bleTxStatus = "BLE TX: STOPPED") }
    }
}
