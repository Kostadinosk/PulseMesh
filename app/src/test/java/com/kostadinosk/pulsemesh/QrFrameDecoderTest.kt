// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.kostadinosk.pulsemesh.util.QrFrameDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrFrameDecoderTest {
    private val payload = "pulsemesh://peer?id=0xA1B2&name=Alice&key=" + "K".repeat(120)

    /** Renders the code into a luma plane with optional row padding, like a real camera. */
    private fun frame(text: String, size: Int, stride: Int, invert: Boolean = false): ByteArray {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 4))
        val out = ByteArray(stride * size) { 0x7F }
        for (y in 0 until size) for (x in 0 until size) {
            val dark = m.get(x, y) != invert
            out[y * stride + x] = if (dark) 0 else 0xFF.toByte()
        }
        return out
    }

    @Test fun decodesTightFrame() {
        assertEquals(payload, QrFrameDecoder().decode(frame(payload, 480, 480), 480, 480, 480))
    }

    @Test fun decodesFrameWithPaddedRows() {
        assertEquals(payload, QrFrameDecoder().decode(frame(payload, 480, 512), 480, 480, 512))
    }

    @Test fun decodesInvertedCode() {
        assertEquals(payload, QrFrameDecoder().decode(frame(payload, 480, 480, invert = true), 480, 480, 480))
    }

    @Test fun rejectsBadInputAndBlankFrames() {
        val d = QrFrameDecoder()
        assertNull(d.decode(ByteArray(10), 480, 480, 480))
        assertNull(d.decode(ByteArray(480 * 480) { 0x80.toByte() }, 480, 480, 480))
        assertNull(d.decode(ByteArray(480 * 480), 480, 480, 100))
    }

    @Test fun decoderIsReusableAcrossFrames() {
        val d = QrFrameDecoder()
        assertNull(d.decode(ByteArray(300 * 300) { 0x80.toByte() }, 300, 300))
        assertEquals(payload, d.decode(frame(payload, 480, 480), 480, 480, 480))
    }
}
