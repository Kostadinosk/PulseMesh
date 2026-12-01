// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.LoraPrivateFragmentCodec
import com.kostadinosk.pulsemesh.service.LoraProtocol
import com.kostadinosk.pulsemesh.service.MeshCoreWireCodec
import com.kostadinosk.pulsemesh.service.MeshtasticWireCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class Task7LoraCodecAndFuzzTest {

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    @Test
    fun goldenVectors_meshtasticToRadioAndFromRadioProtobuf() {
        // Golden vector 1: ToRadio(packet=MeshPacket(to=0xFFFFFFFF, decoded=Data(portnum=1, payload="Hi"), id=0x00001001, hop_limit=3))
        val textProto = MeshtasticWireCodec.encodeTextToRadioProtobuf(
            text = "Hi",
            destinationNode = 0xFFFFFFFFL,
            packetId = 0x00001001,
            hopLimit = 3,
            portNum = MeshtasticWireCodec.PORTNUM_TEXT_MESSAGE_APP
        )
        assertEquals(
            "0a1415ffffffff220608011202486935011000004803",
            textProto.toHex()
        )

        // Golden vector 2: Serial frame wrapper (0x94 0xC3 + BE16 length 0x0016 + protobuf)
        val serialFrame = MeshtasticWireCodec.wrapSerialFrame(textProto)
        assertEquals(
            "94c300160a1415ffffffff220608011202486935011000004803",
            serialFrame.toHex()
        )

        // Golden vector 3: ToRadio PRIVATE_APP (portnum=256 = varint 0x80 0x02) with binary E2EE payload
        val privBytes = byteArrayOf(0x50, 0x4D, 0x00, 0x01, 0x00, 0x01, 0xDE.toByte(), 0xAD.toByte())
        val privProto = MeshtasticWireCodec.encodePrivatePayloadToRadioProtobuf(
            payload = privBytes,
            destinationNode = 0x11223344L,
            packetId = 0x00002002,
            hopLimit = 4
        )
        assertEquals(
            "0a1b1544332211220d0880021208504d00010001dead35022000004804",
            privProto.toHex()
        )

        // Golden vector 4: FromRadio PRIVATE_APP round-trip preserving raw binary payload + RSSI/SNR
        val fromRadio = MeshtasticWireCodec.encodeFromRadioPrivateProtobuf(
            fromNode = 0xAABBCCDDL,
            payload = privBytes,
            rssiDbm = -95,
            snrDb = 6.5f
        )
        val decoded = MeshtasticWireCodec.decodeFromRadioProtobuf(fromRadio)
        assertNotNull(decoded)
        assertEquals(LoraProtocol.MESHTASTIC, decoded!!.protocol)
        assertEquals("0xAABBCCDD", decoded.senderNodeHex)
        assertEquals(MeshtasticWireCodec.PORTNUM_PRIVATE_APP, decoded.portNum)
        assertArrayEquals(privBytes, decoded.rawPayload)
        assertEquals(-95, decoded.rssiDbm)
        assertEquals(6.5f, decoded.snrDb!!, 0.001f)
    }

    @Test
    fun privateAppFragmentation_splitsOver200BytesAndReassemblesOutOfOrder() {
        val e2eePayload = ByteArray(520) { i -> ((i * 37 + 11) and 0xFF).toByte() }
        val frags = LoraPrivateFragmentCodec.fragment(e2eePayload, msgId = 0x4242)

        assertEquals(3, frags.size)
        for (frag in frags) {
            assertTrue("Each LoRa fragment must be <= 200 bytes", frag.size <= 200)
            // Wrap in FromRadio PRIVATE_APP serial stream and verify decode preserves binary bytes
            val serial = MeshtasticWireCodec.wrapSerialFrame(
                MeshtasticWireCodec.encodeFromRadioPrivateProtobuf(0x01020304L, frag)
            )
            val (msgs, rem) = MeshtasticWireCodec.decodeFromRadioSerialStream(serial)
            assertEquals(1, msgs.size)
            assertEquals(0, rem.size)
            assertEquals(MeshtasticWireCodec.PORTNUM_PRIVATE_APP, msgs[0].portNum)
            assertArrayEquals(frag, msgs[0].rawPayload)
        }

        // Reassemble out-of-order: frag 2, frag 0, frag 1
        val reassembler = LoraPrivateFragmentCodec.Reassembler()
        assertNull(reassembler.offer("0x01020304", frags[2]))
        assertNull(reassembler.offer("0x01020304", frags[0]))
        val assembled = reassembler.offer("0x01020304", frags[1])
        assertNotNull(assembled)
        assertArrayEquals(e2eePayload, assembled)
    }

    @Test
    fun loraEligibility_allowsTextSosLocationOnly_rejectsFilesAndVoice() {
        assertTrue(MeshtasticWireCodec.isEligibleForLora("CHAT"))
        assertTrue(MeshtasticWireCodec.isEligibleForLora("E2EE_DM"))
        assertTrue(MeshtasticWireCodec.isEligibleForLora("GROUP_CHAT"))
        assertTrue(MeshtasticWireCodec.isEligibleForLora("SOS"))
        assertTrue(MeshtasticWireCodec.isEligibleForLora("LOC"))
        assertTrue(MeshtasticWireCodec.isEligibleForLora("LOCATION"))
        assertTrue(MeshtasticWireCodec.isEligibleForLora("GPS_BEACON"))

        assertFalse(MeshtasticWireCodec.isEligibleForLora("FILE"))
        assertFalse(MeshtasticWireCodec.isEligibleForLora("FILE_CHUNK"))
        assertFalse(MeshtasticWireCodec.isEligibleForLora("VOICE_PTT"))
        assertFalse(MeshtasticWireCodec.isEligibleForLora("WEBRTC_OFFER"))
        assertFalse(MeshtasticWireCodec.isEligibleForLora("AUDIO_CLIP"))
        assertFalse(MeshtasticWireCodec.isEligibleForLora(""))
    }

    @Test
    fun fuzzMeshtasticAndMeshCoreCodecs_neverThrowOnMalformedInputs() {
        val rng = Random(0x50554C53L)
        val reassembler = LoraPrivateFragmentCodec.Reassembler()

        // 1. Targeted pathological edge cases
        val edgeCases = listOf(
            ByteArray(0),
            byteArrayOf(0x94.toByte(), 0xC3.toByte()),
            byteArrayOf(0x94.toByte(), 0xC3.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00),
            byteArrayOf(0x94.toByte(), 0xC3.toByte(), 0x00, 0x00, 0x01),
            ByteArray(64) { 0xFF.toByte() }, // infinite varint continuation bits
            byteArrayOf(0x12, 0x7F, 0x01, 0x02), // length-delimited overflow
            byteArrayOf(0x0B, 0x0C, 0x0E, 0x0F), // invalid wire types 3/4/6/7
            byteArrayOf(0x3E, 0xFF.toByte(), 0xFF.toByte(), 0x08) // MeshCore huge len
        )
        for (buf in edgeCases) {
            MeshtasticWireCodec.decodeFromRadioProtobuf(buf)
            MeshtasticWireCodec.decodeFromRadioSerialStream(buf)
            MeshCoreWireCodec.decodeFramePayload(buf)
            MeshCoreWireCodec.decodeRadioSerialStream(buf)
            LoraPrivateFragmentCodec.parseFragment(buf)
            reassembler.offer("fuzz", buf)
        }

        // 2. 2,000 randomized fuzz buffers including valid-prefixed bit-flipped frames
        val validFromRadio = MeshtasticWireCodec.wrapSerialFrame(
            MeshtasticWireCodec.encodeFromRadioProtobuf(0x12345678L, "fuzz-seed", -101, 3.2f)
        )
        for (i in 0 until 2_000) {
            val len = rng.nextInt(300)
            val buf = ByteArray(len)
            rng.nextBytes(buf)
            if (i % 4 == 0 && len >= 4) {
                buf[0] = 0x94.toByte()
                buf[1] = 0xC3.toByte()
            } else if (i % 4 == 1 && len >= 3) {
                buf[0] = 0x3E
            } else if (i % 4 == 2) {
                val mutated = validFromRadio.copyOf()
                mutated[rng.nextInt(mutated.size)] = rng.nextInt(256).toByte()
                MeshtasticWireCodec.decodeFromRadioSerialStream(mutated)
                MeshtasticWireCodec.decodeFromRadioProtobuf(mutated.copyOfRange(4, mutated.size))
                continue
            }
            MeshtasticWireCodec.decodeFromRadioProtobuf(buf)
            MeshtasticWireCodec.decodeFromRadioSerialStream(buf)
            MeshCoreWireCodec.decodeFramePayload(buf)
            MeshCoreWireCodec.decodeRadioSerialStream(buf)
            LoraPrivateFragmentCodec.parseFragment(buf)
            reassembler.offer("fuzz-$i", buf)
        }
    }
}
